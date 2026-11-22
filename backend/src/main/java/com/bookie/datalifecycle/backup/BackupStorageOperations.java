package com.bookie.datalifecycle.backup;

import com.bookie.datalifecycle.backup.BackupService.BackupCategory;
import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.backup.BackupService.PreMigrationResult;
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
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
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
import javax.sql.DataSource;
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
  private final DataSource dataSource;
  private final OneDrivePort oneDrive;
  private final PortableBackupExporter exporter;
  private final PortableBackupArchive archiveFormat;
  private final BackupEncryption encryption;

  @Builder
  BackupStorageOperations(
      Clock clock,
      DataSource dataSource,
      OneDrivePort oneDrive,
      PortableBackupExporter exporter,
      PortableBackupArchive archiveFormat,
      BackupEncryption encryption) {
    this.clock = clock;
    this.dataSource = dataSource;
    this.oneDrive = oneDrive;
    this.exporter = exporter;
    this.archiveFormat = archiveFormat;
    this.encryption = encryption;
  }

  List<BackupFile> listBackups() {
    Map<String, BackupFile> filesById = new LinkedHashMap<>();
    appendBackups(filesById, oneDrive.listChildren(BackupService.BACKUP_FOLDER), null);
    appendBackups(
        filesById,
        oneDrive.listChildren(
            BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER),
        BackupCategory.PRE_MIGRATION);
    appendBackups(
        filesById,
        oneDrive.listChildren(BackupService.BACKUP_FOLDER + "/" + BackupService.ROLLBACK_FOLDER),
        BackupCategory.ROLLBACK);
    appendBackups(filesById, listLegacyRootBackups(BackupService.BACKUP_FOLDER), null);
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

  BackupFile portableBackup(String folder, String prefix) throws IOException {
    if (!encryption.isKeyConfirmed()) {
      throw keyNotConfirmed();
    }
    Path work = Files.createTempDirectory("bookie-portable-");
    try {
      Path archive = work.resolve("backup.zip");
      exportVerified(archive);
      return uploadEncrypted(
          archive,
          folder + "/" + prefix + timestamp() + BackupEncryption.FILE_EXTENSION,
          categoryOf(folder));
    } finally {
      FileSystemUtils.deleteRecursively(work);
    }
  }

  PreMigrationResult writePreMigrationBackups(Path dataDirectory) throws IOException {
    String stamp = timestamp();
    Path localDirectory = dataDirectory.resolve(BackupService.PRE_MIGRATION_FOLDER).resolve(stamp);
    Files.createDirectories(localDirectory);
    Path archive = localDirectory.resolve("bookie-" + stamp + ".zip");
    exportVerified(archive);
    Path script = localDirectory.resolve("bookie-" + stamp + ".sql");
    writeScriptTo(script);
    executeWithSafePath("BACKUP TO", localDirectory.resolve("bookie-h2-" + stamp + ".zip"));
    String folder = BackupService.BACKUP_FOLDER + "/" + BackupService.PRE_MIGRATION_FOLDER;
    List<BackupFile> uploaded =
        List.of(
            uploadEncrypted(
                archive,
                folder + "/" + archive.getFileName() + BackupEncryption.FILE_EXTENSION,
                BackupCategory.PRE_MIGRATION),
            uploadEncrypted(
                script,
                folder + "/" + script.getFileName() + BackupEncryption.FILE_EXTENSION,
                BackupCategory.PRE_MIGRATION));
    log.warn("Pre-migration backup completed; writes stay frozen: {}", localDirectory);
    return new PreMigrationResult(uploaded, localDirectory.toString());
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

  static boolean isPortable(OneDriveItem item) {
    return Strings.CS.endsWith(item.name(), BackupEncryption.FILE_EXTENSION);
  }

  static ResponseStatusException keyNotConfirmed() {
    return new ResponseStatusException(
        HttpStatus.CONFLICT,
        "Save the backup key in your password manager and confirm it on the Backup page first");
  }

  private void appendBackups(
      Map<String, BackupFile> destination,
      List<OneDriveItem> items,
      BackupCategory explicitCategory) {
    for (OneDriveItem item : items) {
      if (item.folder()) {
        continue;
      }
      BackupFile file =
          explicitCategory == null
              ? BackupFile.from(item)
              : BackupFile.from(item, explicitCategory);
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

  private static BackupCategory categoryOf(String folder) {
    if (folder.endsWith("/" + BackupService.ROLLBACK_FOLDER)) {
      return BackupCategory.ROLLBACK;
    }
    return BackupCategory.PORTABLE;
  }

  private static Instant modifiedAt(OneDriveItem item) {
    try {
      return OffsetDateTime.parse(item.lastModified()).toInstant();
    } catch (DateTimeParseException | NullPointerException e) {
      return Instant.EPOCH;
    }
  }

  private void exportVerified(Path archive) throws IOException {
    try {
      exporter.export(archive);
    } catch (SQLException e) {
      throw new IOException("Portable export failed", e);
    }
    archiveFormat.read(archive);
  }

  private BackupFile uploadEncrypted(Path plain, String remotePath, BackupCategory category)
      throws IOException {
    Path encrypted = Files.createTempFile("bookie-upload-", BackupEncryption.FILE_EXTENSION);
    try {
      encryption.encrypt(plain, encrypted);
      String expected = sha256(Files.newInputStream(encrypted));
      OneDriveItem uploaded;
      try (InputStream in = Files.newInputStream(encrypted)) {
        uploaded = oneDrive.upload(remotePath, in);
      }
      verifyReadBack(uploaded, expected, remotePath);
      return BackupFile.from(uploaded, category);
    } finally {
      Files.deleteIfExists(encrypted);
    }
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

  /** Dumps the current database to {@code path} via H2's {@code SCRIPT TO} command. */
  private void writeScriptTo(Path path) {
    executeWithSafePath("SCRIPT TO", path);
  }

  /**
   * Splices {@code path} into {@code SCRIPT TO '...'} or {@code BACKUP TO '...'} as an SQL string
   * literal. H2 has no parameterised form for these commands, so single quotes are doubled, which
   * keeps Windows drive letters, spaces and apostrophes intact.
   */
  private void executeWithSafePath(String command, Path path) {
    String literal = path.toAbsolutePath().toString().replace("\\", "/").replace("'", "''");
    try (Connection conn = dataSource.getConnection();
        Statement stmt = conn.createStatement()) {
      stmt.execute(command + " '" + literal + "'");
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to write database backup to " + path, e);
    }
  }
}
