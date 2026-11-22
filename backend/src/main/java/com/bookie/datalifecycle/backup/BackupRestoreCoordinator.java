package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.backup.BackupService.RestoreResult;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.datalifecycle.restore.RestoreJournal;
import com.bookie.datalifecycle.restore.ShadowRestoreService;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.util.BackgroundWorkControl;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.springframework.http.HttpStatus;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
class BackupRestoreCoordinator {

  private final OneDrivePort oneDrive;
  private final ShadowRestoreService shadowRestoreService;
  private final PortableBackupImporter importer;
  private final PortableBackupArchive archiveFormat;
  private final BackupEncryption encryption;
  private final WriteFreeze writeFreeze;
  private final BackgroundWorkControl backgroundWork;
  private final BackupStorageOperations storage;
  private final boolean sqlServer;
  private final Duration drainTimeout;

  @Builder
  BackupRestoreCoordinator(
      OneDrivePort oneDrive,
      ShadowRestoreService shadowRestoreService,
      PortableBackupImporter importer,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption,
      WriteFreeze writeFreeze,
      BackgroundWorkControl backgroundWork,
      BackupStorageOperations storage,
      boolean sqlServer,
      Duration drainTimeout) {
    this.oneDrive = oneDrive;
    this.shadowRestoreService = shadowRestoreService;
    this.importer = importer;
    this.archiveFormat = archiveFormat;
    this.encryption = encryption;
    this.writeFreeze = writeFreeze;
    this.backgroundWork = backgroundWork;
    this.storage = storage;
    this.sqlServer = sqlServer;
    this.drainTimeout = drainTimeout;
  }

  RestoreResult restore(String fileId, boolean allowUnsignedLegacySql) throws IOException {
    OneDriveItem item = oneDrive.getItem(fileId).orElse(null);
    if (item == null) {
      throw new IOException("Backup not found: " + fileId);
    }
    if (!storage.isInBackupFolder(item)) {
      throw new IllegalArgumentException("fileId is not a backup: " + fileId);
    }
    if (item.size() > shadowRestoreService.maxRestoreBytes()) {
      throw new IOException(
          "Backup exceeds %d-byte safety cap: %d"
              .formatted(shadowRestoreService.maxRestoreBytes(), item.size()));
    }
    if (Strings.CS.endsWith(item.name(), ".sql" + BackupEncryption.FILE_EXTENSION)) {
      throw new IllegalArgumentException(
          "Encrypted .sql copies are kept for manual recovery. Restore the matching portable"
              + " archive instead.");
    }
    if (BackupStorageOperations.isPortable(item)) {
      return restorePortable(item);
    }
    if (sqlServer) {
      throw new IllegalArgumentException(
          "Legacy .sql backups can only be restored into the local H2 database. Restore a"
              + " portable (.bookiebak) backup instead.");
    }
    if (!allowUnsignedLegacySql) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Legacy .sql backups are unencrypted and unsigned. Confirm trusting this legacy SQL"
              + " backup to continue.");
    }
    InputStream downloaded = oneDrive.download(fileId);
    if (downloaded == null) {
      throw new IOException("Could not download backup file: " + fileId);
    }
    log.warn(
        "Shadow restore staging initiated: fileId={} name={} declaredBytes={}",
        fileId,
        item.name(),
        item.size());
    RestoreJournal journal;
    try (InputStream stream = downloaded) {
      journal = shadowRestoreService.stage(fileId, item.name(), item.size(), stream);
    }
    log.info("Shadow restore validated: restoreId={} fileId={}", journal.restoreId(), fileId);
    return RestoreResult.from(journal);
  }

  RestoreResult restoreStatus() throws IOException {
    return shadowRestoreService
        .currentJournal()
        .map(RestoreResult::from)
        .orElseGet(RestoreResult::idle);
  }

  void drainOrFail() {
    if (!backgroundWork.drainUntilIdle(drainTimeout)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Background intake work did not finish within %s; writes stay frozen. Try again."
              .formatted(drainTimeout));
    }
  }

  private RestoreResult restorePortable(OneDriveItem item) throws IOException {
    Path work = Files.createTempDirectory("bookie-restore-");
    try {
      Path encrypted = work.resolve("restore" + BackupEncryption.FILE_EXTENSION);
      try (InputStream in = oneDrive.download(item.id())) {
        if (in == null) {
          throw new IOException("Could not download backup file: " + item.id());
        }
        Files.copy(in, encrypted);
      }
      Path archive = work.resolve("restore.zip");
      // Decrypting first reports a missing or wrong key as such, rather than as unconfirmed.
      encryption.decrypt(encrypted, archive);
      if (!encryption.isKeyConfirmed()) {
        throw BackupStorageOperations.keyNotConfirmed();
      }
      archiveFormat.read(archive);
      boolean wasFrozen = writeFreeze.isFrozen();
      if (!wasFrozen) {
        writeFreeze.freeze();
      }
      boolean committed = false;
      try {
        drainOrFail();
        BackupFile safety = storage.portableBackup(BackupService.BACKUP_FOLDER, "bookie-safety-");
        log.warn("Portable restore of {} starting; safety backup {}", item.name(), safety.name());
        importer.importArchive(archive);
        committed = true;
      } catch (SQLException e) {
        throw new IOException("Portable restore failed; the database is unchanged", e);
      } finally {
        if (committed || !wasFrozen) {
          writeFreeze.lift();
        }
      }
      log.info("Portable restore of {} committed", item.name());
      return RestoreResult.portableRestored();
    } finally {
      FileSystemUtils.deleteRecursively(work);
    }
  }
}
