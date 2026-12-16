package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.datalifecycle.restore.RestoreJournal;
import com.bookie.datalifecycle.restore.RestoreState;
import com.bookie.datalifecycle.restore.ShadowRestoreService;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.util.BackgroundWorkControl;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Service
public class BackupService {

  static final String BACKUP_FOLDER = "bookie/backups";
  static final String PRE_MIGRATION_FOLDER = "pre-migration";
  static final String ROLLBACK_FOLDER = "rollback";
  static final int RETAINED_DAILY_BACKUPS = 30;
  static final Duration STALE_AFTER = Duration.ofHours(24);
  static final String SQL_SERVER = "sqlserver";

  private final Clock clock;
  private final OneDrivePort oneDrive;
  private final OutlookAuthorization outlookAuthorization;
  private final BackupEncryption encryption;
  private final WriteFreeze writeFreeze;
  private final String vendor;
  private final Path dataDirectory;
  private final BackupStorageOperations storage;
  private final BackupRestoreCoordinator restoreCoordinator;

  /** In-process record of the newest verified portable backup; startup always takes one. */
  private volatile Instant lastDailyBackupAttempt;

  @Builder
  public BackupService(
      Clock clock,
      DataSource dataSource,
      OneDrivePort oneDrive,
      OutlookAuthorization outlookAuthorization,
      ShadowRestoreService shadowRestoreService,
      PortableBackupExporter exporter,
      PortableBackupImporter importer,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption,
      WriteFreeze writeFreeze,
      BackgroundWorkControl backgroundWork,
      @Value("${bookie.db.vendor:h2}") String vendor,
      @Value("${bookie.data-dir}") Path dataDirectory,
      @Value("${bookie.backup.drain-timeout:PT5M}") Duration drainTimeout) {
    this.clock = clock;
    this.oneDrive = oneDrive;
    this.outlookAuthorization = outlookAuthorization;
    this.encryption = encryption;
    this.writeFreeze = writeFreeze;
    this.vendor = vendor;
    this.dataDirectory = dataDirectory;
    this.storage =
        BackupStorageOperations.builder()
            .clock(clock)
            .dataSource(dataSource)
            .oneDrive(oneDrive)
            .exporter(exporter)
            .archiveFormat(archiveFormat)
            .encryption(encryption)
            .build();
    this.restoreCoordinator =
        BackupRestoreCoordinator.builder()
            .oneDrive(oneDrive)
            .shadowRestoreService(shadowRestoreService)
            .importer(importer)
            .archiveFormat(archiveFormat)
            .encryption(encryption)
            .writeFreeze(writeFreeze)
            .backgroundWork(backgroundWork)
            .storage(this.storage)
            .sqlServer(SQL_SERVER.equals(vendor))
            .drainTimeout(drainTimeout)
            .build();
  }

  /** Takes an encrypted portable backup at startup when the backup key and Outlook are ready. */
  @EventListener(ApplicationReadyEvent.class)
  public void startupBackup() {
    dailyPortableBackup("Startup");
  }

  /**
   * Takes an encrypted portable backup once this process's last daily-backup attempt is over a day
   * old. The check touches neither OneDrive nor the database, and keying it on attempts rather than
   * successes means a skipped or failing backup wakes a paused database at most once a day instead
   * of every hour.
   */
  @Scheduled(cron = "0 0 * * * *")
  public void hourlyCheck() {
    Instant last = lastDailyBackupAttempt;
    if (last == null || last.isBefore(clock.instant().minus(STALE_AFTER))) {
      dailyPortableBackup("Hourly");
    }
  }

  /** Creates an on-demand encrypted portable backup ({@code .bookiebak}) and prunes old dailies. */
  public BackupFile backup() throws IOException {
    BackupFile file = storage.portableBackup(BACKUP_FOLDER, "bookie-");
    pruneDailyBackups();
    return file;
  }

  /** Lists app-folder backups plus legacy root backups, pre-migration, and rollback folders. */
  public List<BackupFile> listBackups() {
    return storage.listBackups();
  }

  public void delete(String fileId) {
    oneDrive.delete(fileId);
  }

  public BackupStatus status() throws IOException {
    return new BackupStatus(vendor, writeFreeze.isFrozen(), encryption.isKeyConfirmed());
  }

  /**
   * Freezes writes, drains intake work, then writes a verified portable archive and {@code .sql}
   * script (both encrypted) to OneDrive and plaintext copies plus an H2 file backup locally. H2
   * mode only. The freeze stays on until a portable restore commits or the user lifts it.
   */
  public PreMigrationResult preMigrationBackup() throws IOException {
    if (isSqlServer()) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Pre-migration backups are only taken from the local H2 database");
    }
    requireBackupPreconditions();
    writeFreeze.freeze();
    restoreCoordinator.drainOrFail();
    return storage.writePreMigrationBackups(dataDirectory);
  }

  /**
   * Freezes writes, drains intake work, and writes a verified encrypted portable archive to the
   * rollback folder. SQL Server mode only.
   */
  public BackupFile rollbackBackup() throws IOException {
    if (!isSqlServer()) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Rollback backups are only taken from the SQL Server database");
    }
    requireBackupPreconditions();
    writeFreeze.freeze();
    restoreCoordinator.drainOrFail();
    BackupFile file =
        storage.portableBackup(BACKUP_FOLDER + "/" + ROLLBACK_FOLDER, "bookie-rollback-");
    log.warn("Rollback backup completed; writes stay frozen: {}", file.name());
    return file;
  }

  public void liftFreeze() {
    writeFreeze.lift();
  }

  /** Returns the backup key once, until the user confirms saving it. */
  public String revealBackupKey() throws IOException {
    try {
      return encryption.revealKey();
    } catch (IllegalStateException e) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
    }
  }

  public void confirmBackupKey() throws IOException {
    encryption.confirmKey();
  }

  /**
   * Restores a OneDrive backup. Encrypted portable archives replace all data in place after a
   * safety backup; legacy {@code .sql} scripts are staged in a shadow H2 database (H2 mode only).
   */
  public RestoreResult restore(String fileId) throws IOException {
    return restore(fileId, false);
  }

  public RestoreResult restore(String fileId, boolean allowUnsignedLegacySql) throws IOException {
    return restoreCoordinator.restore(fileId, allowUnsignedLegacySql);
  }

  public RestoreResult restoreStatus() throws IOException {
    return restoreCoordinator.restoreStatus();
  }

  /** Deletes encrypted root backups beyond the newest {@link #RETAINED_DAILY_BACKUPS}. */
  void pruneDailyBackups() {
    storage.pruneDailyBackups();
  }

  private void dailyPortableBackup(String trigger) {
    try {
      if (!encryption.isKeyConfirmed()) {
        log.warn("{} portable backup skipped: confirm the backup key on the Backup page", trigger);
        return;
      }
      // Checking the Outlook connection reads the token cache from the database.
      lastDailyBackupAttempt = clock.instant();
      if (!outlookAuthorization.isConnected()) {
        return;
      }
      BackupFile file = storage.portableBackup(BACKUP_FOLDER, "bookie-");
      pruneDailyBackups();
      log.info("{} portable backup completed: {}", trigger, file.name());
    } catch (Exception e) {
      Optional<String> reconnectReason = reconnectRequiredReason(e);
      if (reconnectReason.isPresent()) {
        log.warn("{} portable backup skipped: {}", trigger, reconnectReason.get());
        return;
      }
      log.error("{} portable backup failed", trigger, e);
    }
  }

  private static Optional<String> reconnectRequiredReason(Throwable error) {
    if (error instanceof ResponseStatusException rse
        && HttpStatus.UNAUTHORIZED.equals(rse.getStatusCode())) {
      return Optional.of(
          StringUtils.defaultIfBlank(rse.getReason(), "Outlook reconnection required"));
    }
    if (error instanceof IntegrationException ie
        && IntegrationFailureKind.RECONNECT_REQUIRED == ie.getKind()) {
      return Optional.of(
          StringUtils.defaultIfBlank(ie.getMessage(), "Outlook reconnection required"));
    }
    return Optional.empty();
  }

  private void requireBackupPreconditions() throws IOException {
    if (!encryption.isKeyConfirmed()) {
      throw BackupStorageOperations.keyNotConfirmed();
    }
    if (!outlookAuthorization.isConnected()) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Connect Outlook so backups can be uploaded to OneDrive");
    }
  }

  private boolean isSqlServer() {
    return SQL_SERVER.equals(vendor);
  }

  /** Where a backup came from, so the Backup page can label it. */
  public enum BackupCategory {
    PORTABLE,
    LEGACY,
    PRE_MIGRATION,
    ROLLBACK
  }

  public record BackupFile(
      String id, String name, long size, String lastModified, BackupCategory category) {

    static BackupFile from(OneDriveItem item) {
      return from(
          item,
          BackupStorageOperations.isPortable(item)
              ? BackupCategory.PORTABLE
              : BackupCategory.LEGACY);
    }

    static BackupFile from(OneDriveItem item, BackupCategory category) {
      return new BackupFile(
          item.id() != null ? item.id() : "",
          item.name() != null ? item.name() : "",
          item.size(),
          item.lastModified() != null ? item.lastModified() : "",
          category);
    }
  }

  public record BackupStatus(String vendor, boolean frozen, boolean keyConfirmed) {}

  public record PreMigrationResult(List<BackupFile> uploaded, String localDirectory) {}

  public record BackupKey(String key) {}

  public record RestoreResult(
      String restoreId,
      RestoreState state,
      boolean restored,
      boolean validated,
      boolean restartRequired,
      String message) {

    static RestoreResult from(RestoreJournal journal) {
      RestoreState state = journal.state();
      boolean validated =
          state == RestoreState.VALIDATED
              || state == RestoreState.LIVE_RETAINED
              || state == RestoreState.SHADOW_ACTIVATED
              || state == RestoreState.POST_START_VALIDATED;
      return new RestoreResult(
          journal.restoreId(),
          state,
          state == RestoreState.POST_START_VALIDATED,
          validated,
          state == RestoreState.VALIDATED
              || state == RestoreState.LIVE_RETAINED
              || state == RestoreState.ROLLBACK_REQUIRED,
          journal.message());
    }

    static RestoreResult idle() {
      return new RestoreResult(
          null, RestoreState.IDLE, false, false, false, "No restore is staged");
    }

    static RestoreResult portableRestored() {
      return new RestoreResult(
          null,
          RestoreState.POST_START_VALIDATED,
          true,
          true,
          false,
          "Portable backup restored and verified; no restart is needed");
    }
  }
}
