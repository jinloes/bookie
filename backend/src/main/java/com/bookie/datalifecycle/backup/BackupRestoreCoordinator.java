package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.backup.BackupService.RestoreResult;
import com.bookie.datalifecycle.migration.MigrationIntegrityException;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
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
import org.springframework.http.HttpStatus;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.server.ResponseStatusException;

/** Restores an encrypted backup: check it, block writes, take a safety backup, then import. */
@Slf4j
class BackupRestoreCoordinator {

  private final OneDrivePort oneDrive;
  private final PortableBackupImporter importer;
  private final BackupEncryption encryption;
  private final WriteFreeze writeFreeze;
  private final BackgroundWorkControl backgroundWork;
  private final BackupStorageOperations storage;
  private final long maxRestoreBytes;
  private final Duration drainTimeout;

  @Builder
  BackupRestoreCoordinator(
      OneDrivePort oneDrive,
      PortableBackupImporter importer,
      BackupEncryption encryption,
      WriteFreeze writeFreeze,
      BackgroundWorkControl backgroundWork,
      BackupStorageOperations storage,
      long maxRestoreBytes,
      Duration drainTimeout) {
    this.oneDrive = oneDrive;
    this.importer = importer;
    this.encryption = encryption;
    this.writeFreeze = writeFreeze;
    this.backgroundWork = backgroundWork;
    this.storage = storage;
    this.maxRestoreBytes = maxRestoreBytes;
    this.drainTimeout = drainTimeout;
  }

  RestoreResult restore(String fileId) throws IOException {
    OneDriveItem item = oneDrive.getItem(fileId).orElse(null);
    if (item == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Backup not found");
    }
    if (!storage.isInBackupFolder(item)) {
      throw new IllegalArgumentException("fileId is not a backup: " + fileId);
    }
    if (!BackupStorageOperations.isPortable(item)) {
      throw new IllegalArgumentException(
          "This .sql backup came from Bookie's old local database and can no longer be restored."
              + " Choose a .bookiebak backup.");
    }
    if (item.size() > maxRestoreBytes) {
      throw new IllegalArgumentException(
          "Backup is larger than the %d-byte limit: %d".formatted(maxRestoreBytes, item.size()));
    }
    Path work = Files.createTempDirectory("bookie-restore-");
    try {
      replaceData(item, read(item, work));
    } finally {
      FileSystemUtils.deleteRecursively(work);
    }
    return new RestoreResult("Backup restored and checked");
  }

  private PortableBackupArchive.Contents read(OneDriveItem item, Path work) throws IOException {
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
    try {
      return importer.readRestorable(archive);
    } catch (MigrationIntegrityException e) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "This backup is damaged, so nothing was restored", e);
    }
  }

  private void replaceData(OneDriveItem item, PortableBackupArchive.Contents contents)
      throws IOException {
    if (!writeFreeze.freeze()) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "A restore is already running");
    }
    try {
      if (!backgroundWork.drainUntilIdle(drainTimeout)) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "Bookie is still importing items, so nothing was restored. Try again in a few minutes.");
      }
      BackupFile safety = storage.portableBackup("bookie-safety-");
      log.warn("Restore of {} starting; safety backup {}", item.name(), safety.name());
      importer.importArchive(contents);
      log.info("Restore of {} committed", item.name());
    } catch (SQLException | MigrationIntegrityException e) {
      log.error("Restore of {} failed and was rolled back", item.name(), e);
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR, "The restore failed, and your data was not changed", e);
    } finally {
      writeFreeze.lift();
    }
  }
}
