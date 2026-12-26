package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.backup.BackupService.BackupCategory;
import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.springframework.http.HttpStatus;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
class BackupStorageOperations {

  private static final DateTimeFormatter FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
  private static final Pattern LEGACY_ROOTLESS_BACKUP_PATH =
      Pattern.compile("^/drives/[^/]+/items/bookie/backups(?:/(?:pre-migration|rollback))?$");
  private static final Set<String> ALLOWED_APP_BACKUP_FOLDERS =
      Set.of(
          "backups",
          "backups/" + BackupService.PRE_MIGRATION_FOLDER,
          "backups/" + BackupService.ROLLBACK_FOLDER,
          BackupService.BACKUP_FOLDER,
          BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER,
          BackupService.BACKUP_FOLDER + "/" + BackupService.ROLLBACK_FOLDER);

  private final Clock clock;
  private final OneDrivePort oneDrive;
  private final PortableBackupExporter exporter;
  private final PortableBackupArchive archiveFormat;
  private final BackupEncryption encryption;

  @Builder
  BackupStorageOperations(
      Clock clock,
      OneDrivePort oneDrive,
      PortableBackupExporter exporter,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption) {
    this.clock = clock;
    this.oneDrive = oneDrive;
    this.exporter = exporter;
    this.archiveFormat = archiveFormat;
    this.encryption = encryption;
  }

  List<BackupFile> listBackups() {
    Map<String, BackupFile> filesById = new LinkedHashMap<>();
    appendBackups(
        filesById, oneDrive.listChildren(BackupService.BACKUP_FOLDER), BackupCategory.PORTABLE);
    appendBackups(
        filesById,
        oneDrive.listChildren(
            BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER),
        BackupCategory.PRE_MIGRATION);
    appendBackups(
        filesById,
        oneDrive.listChildren(BackupService.BACKUP_FOLDER + "/" + BackupService.ROLLBACK_FOLDER),
        BackupCategory.ROLLBACK);
    appendBackups(
        filesById, listLegacyRootBackups(BackupService.BACKUP_FOLDER), BackupCategory.PORTABLE);
    appendBackups(
        filesById,
        listLegacyRootBackups(
            BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER),
        BackupCategory.PRE_MIGRATION);
    appendBackups(
        filesById,
        listLegacyRootBackups(BackupService.BACKUP_FOLDER + "/" + BackupService.ROLLBACK_FOLDER),
        BackupCategory.ROLLBACK);
    return new ArrayList<>(filesById.values());
  }

  /** Exports, checks, encrypts and uploads the whole database to the main backup folder. */
  BackupFile portableBackup(String prefix) throws IOException {
    if (!encryption.isKeyConfirmed()) {
      throw keyNotConfirmed();
    }
    Path work = Files.createTempDirectory("bookie-portable-");
    try {
      Path archive = work.resolve("backup.zip");
      try {
        exporter.export(archive);
      } catch (SQLException e) {
        throw new IOException("Portable export failed", e);
      }
      archiveFormat.read(archive);
      Path encrypted = work.resolve("backup" + BackupEncryption.FILE_EXTENSION);
      encryption.encrypt(archive, encrypted);
      return upload(
          encrypted,
          BackupService.BACKUP_FOLDER
              + "/"
              + prefix
              + timestamp()
              + BackupEncryption.FILE_EXTENSION,
          BackupCategory.PORTABLE);
    } finally {
      FileSystemUtils.deleteRecursively(work);
    }
  }

  /** Uploads an archive that was encrypted before a database upgrade. */
  void uploadPreMigrationBackup(Path encrypted) throws IOException {
    upload(
        encrypted,
        BackupService.BACKUP_FOLDER
            + "/"
            + BackupService.PRE_MIGRATION_FOLDER
            + "/"
            + encrypted.getFileName(),
        BackupCategory.PRE_MIGRATION);
  }

  /**
   * Deletes encrypted root backups beyond the newest {@link BackupService#RETAINED_DAILY_BACKUPS}.
   */
  void pruneDailyBackups() {
    oneDrive.listChildren(BackupService.BACKUP_FOLDER).stream()
        .filter(item -> !item.folder() && isPortable(item))
        .sorted(Comparator.comparing(BackupStorageOperations::modifiedAt).reversed())
        .skip(BackupService.RETAINED_DAILY_BACKUPS)
        .forEach(item -> {
          log.info("Pruning old portable backup {}", item.name());
          oneDrive.delete(item.id());
        });
  }

  /**
   * Confirms a drive item's parent path is the app-folder backups directory (or its pre-migration
   * or rollback subfolder) or the legacy {@code root:/bookie/backups} tree. Arbitrary {@code
   * /backups} folders elsewhere on the user's OneDrive are rejected.
   */
  boolean isInBackupFolder(OneDriveItem item) {
    if (item.parentPath() == null) {
      return false;
    }
    String parentPath = item.parentPath().replace('\\', '/');
    while (parentPath.endsWith("/")) {
      parentPath = parentPath.substring(0, parentPath.length() - 1);
    }
    String lowerParent = parentPath.toLowerCase(Locale.ROOT);
    boolean legacyMatch =
        LEGACY_ROOTLESS_BACKUP_PATH.matcher(lowerParent).matches()
            || List.of(
                    BackupService.BACKUP_FOLDER,
                    BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER,
                    BackupService.BACKUP_FOLDER + "/" + BackupService.ROLLBACK_FOLDER)
                .stream()
                .anyMatch(folder -> lowerParent.endsWith(":/" + folder));
    if (legacyMatch) {
      return true;
    }
    return oneDrive
        .appFolderRelativeParentPath(item)
        .map(rel -> rel.toLowerCase(Locale.ROOT))
        .filter(ALLOWED_APP_BACKUP_FOLDERS::contains)
        .isPresent();
  }

  /** Whether Bookie can restore {@code item}; encrypted copies of old scripts are not archives. */
  static boolean isPortable(OneDriveItem item) {
    return Strings.CS.endsWith(item.name(), BackupEncryption.FILE_EXTENSION)
        && !Strings.CS.endsWith(item.name(), ".sql" + BackupEncryption.FILE_EXTENSION);
  }

  static ResponseStatusException keyNotConfirmed() {
    return new ResponseStatusException(
        HttpStatus.CONFLICT,
        "Save the backup key in your password manager and confirm it on the Backup page first");
  }

  private void appendBackups(
      Map<String, BackupFile> destination, List<OneDriveItem> items, BackupCategory category) {
    for (OneDriveItem item : items) {
      if (item.folder()) {
        continue;
      }
      BackupFile file = BackupFile.from(item, category);
      String key = file.id().isEmpty() ? file.name() : file.id();
      destination.putIfAbsent(key, file);
    }
  }

  private List<OneDriveItem> listLegacyRootBackups(String folder) {
    try {
      return oneDrive.listRootChildren(folder);
    } catch (IntegrationException e) {
      if (e.getKind() == IntegrationFailureKind.NOT_FOUND
          || (e.getKind() == IntegrationFailureKind.RECONNECT_REQUIRED
              && Integer.valueOf(403).equals(e.getStatusCode()))) {
        return List.of();
      }
      throw e;
    }
  }

  private static Instant modifiedAt(OneDriveItem item) {
    try {
      return OffsetDateTime.parse(item.lastModified()).toInstant();
    } catch (DateTimeParseException | NullPointerException e) {
      return Instant.EPOCH;
    }
  }

  private BackupFile upload(Path encrypted, String remotePath, BackupCategory category)
      throws IOException {
    String expected = sha256(Files.newInputStream(encrypted));
    OneDriveItem uploaded;
    try (InputStream in = Files.newInputStream(encrypted)) {
      uploaded = oneDrive.upload(remotePath, in);
    }
    verifyReadBack(uploaded, expected, remotePath);
    return BackupFile.from(uploaded, category);
  }

  private void verifyReadBack(OneDriveItem uploaded, String expected, String remotePath)
      throws IOException {
    String actual = null;
    try (InputStream in = oneDrive.download(uploaded.id())) {
      if (in != null) {
        actual = sha256(in);
      }
    }
    if (!expected.equals(actual)) {
      try {
        oneDrive.delete(uploaded.id());
      } catch (RuntimeException e) {
        log.warn("Could not delete unverified upload {}", remotePath, e);
      }
      throw new IOException("Uploaded backup failed read-back verification: " + remotePath);
    }
  }

  static String sha256(InputStream source) throws IOException {
    MessageDigest digest;
    try {
      digest = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable", e);
    }
    try (DigestInputStream in = new DigestInputStream(source, digest)) {
      in.transferTo(OutputStream.nullOutputStream());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private String timestamp() {
    return LocalDateTime.now(clock).format(FORMATTER);
  }
}
