package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.stereotype.Component;

/**
 * Backs up the database before Flyway upgrades it. OneDrive needs the Outlook token, which is read
 * through JPA and so is unavailable this early; the encrypted archive waits in the data directory
 * until {@link BackupService} uploads it.
 */
@Slf4j
@Component
class PreMigrationBackup implements FlywayMigrationStrategy {

  static final String FOLDER = "pre-migration";

  private static final DateTimeFormatter FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

  private final PortableBackupExporter exporter;
  private final PortableBackupArchive archiveFormat;
  private final BackupEncryption encryption;
  private final Path folder;
  private final Clock clock;

  PreMigrationBackup(
      PortableBackupExporter exporter,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption,
      @Value("${bookie.data-dir}") Path dataDirectory,
      Clock clock) {
    this.exporter = exporter;
    this.archiveFormat = archiveFormat;
    this.encryption = encryption;
    this.folder = dataDirectory.resolve(FOLDER);
    this.clock = clock;
  }

  @Override
  public void migrate(Flyway flyway) {
    MigrationInfoService info = flyway.info();
    MigrationInfo[] pending = info.pending();
    if (info.current() != null && pending.length > 0) {
      backUp(String.valueOf(pending[pending.length - 1].getVersion()));
    }
    flyway.migrate();
  }

  /** Encrypted archives that have not been uploaded yet. */
  List<Path> waiting() throws IOException {
    if (!Files.isDirectory(folder)) {
      return List.of();
    }
    try (Stream<Path> files = Files.list(folder)) {
      return files
          .filter(Files::isRegularFile)
          .filter(file -> file.toString().endsWith(BackupEncryption.FILE_EXTENSION))
          .sorted()
          .toList();
    }
  }

  // An upgrade without a backup is refused only when backups are set up; before that there is no
  // key the user could restore with.
  private void backUp(String targetVersion) {
    try {
      if (!encryption.isKeyConfirmed()) {
        log.warn(
            "Upgrading the database to version {} without a backup: confirm the backup key on the"
                + " Backup page to get one automatically",
            targetVersion);
        return;
      }
      Files.createDirectories(folder);
      Path plain = Files.createTempFile("bookie-pre-migration-", ".zip");
      Path partial = Files.createTempFile(folder, "upgrade-", ".partial");
      try {
        exporter.export(plain);
        archiveFormat.read(plain);
        encryption.encrypt(plain, partial);
        Path target =
            folder.resolve(
                "bookie-before-v%s-%s%s"
                    .formatted(
                        targetVersion,
                        LocalDateTime.now(clock).format(FORMATTER),
                        BackupEncryption.FILE_EXTENSION));
        Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
        log.info("Backed up the database before upgrading it to version {}", targetVersion);
      } finally {
        Files.deleteIfExists(plain);
        Files.deleteIfExists(partial);
      }
    } catch (IOException | SQLException | RuntimeException e) {
      throw new IllegalStateException(
          "Could not back up the database before upgrading it to version "
              + targetVersion
              + ", so it was not upgraded",
          e);
    }
  }
}
