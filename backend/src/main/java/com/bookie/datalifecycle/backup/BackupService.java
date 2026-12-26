package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.util.BackgroundWorkControl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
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
  static final String LAST_BACKUP_FILE = "last-backup";
  static final int RETAINED_DAILY_BACKUPS = 30;
  static final Duration STALE_AFTER = Duration.ofHours(24);

  private final Clock clock;
  private final OneDrivePort oneDrive;
  private final OutlookAuthorization outlookAuthorization;
  private final BackupEncryption encryption;
  private final PreMigrationBackup preMigrationBackup;
  private final Path lastBackupFile;
  private final BackupStorageOperations storage;
  private final BackupRestoreCoordinator restoreCoordinator;

  /** When this machine last tried a scheduled backup, or finished one in an earlier session. */
  private volatile Instant lastBackupAttempt;

  @Builder
  public BackupService(
      Clock clock,
      OneDrivePort oneDrive,
      OutlookAuthorization outlookAuthorization,
      PortableBackupExporter exporter,
      PortableBackupImporter importer,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption,
      PreMigrationBackup preMigrationBackup,
      WriteFreeze writeFreeze,
      BackgroundWorkControl backgroundWork,
      @Value("${bookie.data-dir}") Path dataDirectory,
      @Value("${bookie.restore.max-bytes:524288000}") long maxRestoreBytes,
      @Value("${bookie.backup.drain-timeout:PT5M}") Duration drainTimeout) {
    this.clock = clock;
    this.oneDrive = oneDrive;
    this.outlookAuthorization = outlookAuthorization;
    this.encryption = encryption;
    this.preMigrationBackup = preMigrationBackup;
    this.lastBackupFile = dataDirectory.resolve(LAST_BACKUP_FILE);
    this.storage =
        BackupStorageOperations.builder()
            .clock(clock)
            .oneDrive(oneDrive)
            .exporter(exporter)
            .archiveFormat(archiveFormat)
            .encryption(encryption)
            .build();
    this.restoreCoordinator =
        BackupRestoreCoordinator.builder()
            .oneDrive(oneDrive)
            .importer(importer)
            .encryption(encryption)
            .writeFreeze(writeFreeze)
            .backgroundWork(backgroundWork)
            .storage(this.storage)
            .maxRestoreBytes(maxRestoreBytes)
            .drainTimeout(drainTimeout)
            .build();
  }

  /**
   * Uploads any backup made before a database upgrade, then takes the daily backup if this machine
   * has not finished one in the last day.
   */
  @EventListener(ApplicationReadyEvent.class)
  public void startupBackup() {
    uploadPreMigrationBackups();
    lastBackupAttempt = readLastBackup().orElse(null);
    backUpIfStale("Startup");
  }

  /**
   * Takes the daily backup once the last attempt is over a day old. The check touches neither
   * OneDrive nor the database, and counting attempts rather than successes means a failing backup
   * wakes a paused database at most once a day instead of every hour.
   */
  @Scheduled(cron = "0 0 * * * *")
  public void hourlyCheck() {
    backUpIfStale("Hourly");
  }

  /** Creates an on-demand encrypted portable backup ({@code .bookiebak}) and prunes old dailies. */
  public BackupFile backup() throws IOException {
    BackupFile file = storage.portableBackup("bookie-");
    storage.pruneDailyBackups();
    recordBackup();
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
    return new BackupStatus(encryption.isKeyConfirmed());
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

  /** Replaces all data with a OneDrive backup after taking a safety backup. */
  public RestoreResult restore(String fileId) throws IOException {
    return restoreCoordinator.restore(fileId);
  }

  private void backUpIfStale(String trigger) {
    Instant last = lastBackupAttempt;
    Instant now = clock.instant();
    if (last != null && !last.isAfter(now) && !last.isBefore(now.minus(STALE_AFTER))) {
      return;
    }
    try {
      if (!encryption.isKeyConfirmed()) {
        log.warn("{} portable backup skipped: confirm the backup key on the Backup page", trigger);
        return;
      }
      // Checking the Outlook connection reads the token cache from the database.
      lastBackupAttempt = now;
      if (!outlookAuthorization.isConnected()) {
        return;
      }
      BackupFile file = backup();
      log.info("{} portable backup completed: {}", trigger, file.name());
    } catch (Exception e) {
      logFailure(trigger + " portable backup", e);
    }
  }

  private void uploadPreMigrationBackups() {
    try {
      List<Path> waiting = preMigrationBackup.waiting();
      if (waiting.isEmpty() || !outlookAuthorization.isConnected()) {
        return;
      }
      for (Path file : waiting) {
        storage.uploadPreMigrationBackup(file);
        Files.delete(file);
        log.info("Uploaded the backup made before a database upgrade: {}", file.getFileName());
      }
    } catch (Exception e) {
      logFailure("Upload of the backup made before a database upgrade", e);
    }
  }

  private Optional<Instant> readLastBackup() {
    try {
      return Files.exists(lastBackupFile)
          ? Optional.of(Instant.parse(Files.readString(lastBackupFile).strip()))
          : Optional.empty();
    } catch (IOException | DateTimeParseException e) {
      log.warn("Could not read when the last backup was made", e);
      return Optional.empty();
    }
  }

  private void recordBackup() {
    Instant now = clock.instant();
    lastBackupAttempt = now;
    try {
      Files.writeString(lastBackupFile, now.toString());
    } catch (IOException e) {
      // The backup itself succeeded; the next start only makes another one sooner than needed.
      log.warn("Could not record when the last backup was made", e);
    }
  }

  private static void logFailure(String action, Exception failure) {
    Optional<String> reconnectReason = reconnectRequiredReason(failure);
    if (reconnectReason.isPresent()) {
      log.warn("{} skipped: {}", action, reconnectReason.get());
      return;
    }
    log.error("{} failed", action, failure);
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

  /** Where a backup came from, so the Backup page can label it. */
  public enum BackupCategory {
    PORTABLE,
    /** An unencrypted script of the retired local database, which can only be deleted. */
    LEGACY,
    PRE_MIGRATION,
    ROLLBACK
  }

  public record BackupFile(
      String id, String name, long size, String lastModified, BackupCategory category) {

    static BackupFile from(OneDriveItem item, BackupCategory category) {
      return new BackupFile(
          item.id() != null ? item.id() : "",
          item.name() != null ? item.name() : "",
          item.size(),
          item.lastModified() != null ? item.lastModified() : "",
          BackupStorageOperations.isPortable(item) ? category : BackupCategory.LEGACY);
    }
  }

  public record BackupStatus(boolean keyConfirmed) {}

  public record BackupKey(String key) {}

  public record RestoreResult(String message) {}
}
