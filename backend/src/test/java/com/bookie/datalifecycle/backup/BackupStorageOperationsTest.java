package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class BackupStorageOperationsTest {

  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-09-22T19:00:00Z"), ZoneOffset.UTC);

  @TempDir Path tempDir;

  @Mock private DataSource mockDataSource;
  @Mock private OneDrivePort oneDrive;
  @Mock private PortableBackupExporter exporter;
  @Mock private PortableBackupArchive archiveFormat;
  @Mock private BackupEncryption encryption;

  private BackupStorageOperations storage;

  @BeforeEach
  void setUp() {
    storage = buildStorage(mockDataSource);
  }

  private BackupStorageOperations buildStorage(DataSource dataSource) {
    return BackupStorageOperations.builder()
        .clock(FIXED_CLOCK)
        .dataSource(dataSource)
        .oneDrive(oneDrive)
        .exporter(exporter)
        .archiveFormat(archiveFormat)
        .encryption(encryption)
        .build();
  }

  private void stubExportAndEncrypt() throws Exception {
    doAnswer(
            inv -> {
              Files.writeString(inv.getArgument(0), "archive-bytes");
              return null;
            })
        .when(exporter)
        .export(any());
    doAnswer(
            inv -> {
              byte[] plain = Files.readAllBytes(inv.getArgument(0));
              Files.write(inv.getArgument(1), plain);
              return null;
            })
        .when(encryption)
        .encrypt(any(), any());
  }

  private void stubWorkingEncryption() throws Exception {
    when(encryption.isKeyConfirmed()).thenReturn(true);
    stubExportAndEncrypt();
  }

  @Nested
  class ListBackups {

    @Test
    void mergesAppFolderAndLegacyBackupsWhileIgnoringNotFoundAnd403RootErrors() {
      when(oneDrive.listChildren("bookie/backups"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("sub").name("sub").folder(true).build(),
                  OneDriveItem.builder().id("p1").name("daily.bookiebak").size(10).build(),
                  OneDriveItem.builder().id("").name("nameless-id.sql").size(5).build()));
      when(oneDrive.listChildren("bookie/backups/pre-migration"))
          .thenReturn(List.of(OneDriveItem.builder().id("pm1").name("pre.zip.bookiebak").build()));
      when(oneDrive.listChildren("bookie/backups/rollback")).thenReturn(List.of());

      when(oneDrive.listRootChildren("bookie/backups"))
          .thenThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.NOT_FOUND)
                  .message("missing")
                  .build());
      when(oneDrive.listRootChildren("bookie/backups/pre-migration"))
          .thenThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .statusCode(403)
                  .message("forbidden")
                  .build());
      when(oneDrive.listRootChildren("bookie/backups/rollback"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("p1").name("duplicate.bookiebak").build(),
                  OneDriveItem.builder().id("rb1").name("rb.bookiebak").build()));

      List<BackupFile> result = storage.listBackups();

      assertThat(result)
          .extracting(BackupFile::id, BackupFile::name, BackupFile::category)
          .containsExactly(
              tuple("p1", "daily.bookiebak", BackupCategory.PORTABLE),
              tuple("", "nameless-id.sql", BackupCategory.LEGACY),
              tuple("pm1", "pre.zip.bookiebak", BackupCategory.PRE_MIGRATION),
              tuple("rb1", "rb.bookiebak", BackupCategory.ROLLBACK));
    }

    @Test
    void propagatesNon403ReconnectAndTransientRootListingFailures() {
      when(oneDrive.listChildren(any())).thenReturn(List.of());
      doThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .statusCode(401)
                  .message("unauthorized")
                  .build())
          .when(oneDrive)
          .listRootChildren("bookie/backups");

      assertThatThrownBy(() -> storage.listBackups()).isInstanceOf(IntegrationException.class);

      doThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.TRANSIENT)
                  .message("timeout")
                  .build())
          .when(oneDrive)
          .listRootChildren("bookie/backups");

      assertThatThrownBy(() -> storage.listBackups()).isInstanceOf(IntegrationException.class);
    }
  }

  @Nested
  class PortableBackup {

    @Test
    void rejectsWhenKeyNotConfirmed() throws IOException {
      when(encryption.isKeyConfirmed()).thenReturn(false);

      assertThatThrownBy(() -> storage.portableBackup("bookie/backups", "bookie-"))
          .isInstanceOf(ResponseStatusException.class)
          .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
          .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void wrapsExportSqlExceptionInIoException() throws Exception {
      when(encryption.isKeyConfirmed()).thenReturn(true);
      doThrow(new SQLException("export boom")).when(exporter).export(any());

      assertThatThrownBy(() -> storage.portableBackup("bookie/backups", "bookie-"))
          .isInstanceOf(IOException.class)
          .hasMessage("Portable export failed");
    }

    @Test
    void uploadsVerifiedPortableAndRollbackBackupsAndDeletesMismatchedReadBack() throws Exception {
      stubWorkingEncryption();
      when(oneDrive.upload(eq("bookie/backups/rollback/rb-2026-09-22_19-00-00.bookiebak"), any()))
          .thenReturn(
              OneDriveItem.builder()
                  .id("up-1")
                  .name("rb-2026-09-22_19-00-00.bookiebak")
                  .size(13)
                  .build());
      when(oneDrive.download("up-1"))
          .thenAnswer(
              inv -> new ByteArrayInputStream("archive-bytes".getBytes(StandardCharsets.UTF_8)));

      BackupFile rollback = storage.portableBackup("bookie/backups/rollback", "rb-");
      assertThat(rollback.category()).isEqualTo(BackupCategory.ROLLBACK);
      verify(archiveFormat).read(any());

      when(oneDrive.upload(eq("bookie/backups/bookie-2026-09-22_19-00-00.bookiebak"), any()))
          .thenReturn(OneDriveItem.builder().id("up-bad").name("bad.bookiebak").build());
      when(oneDrive.download("up-bad")).thenReturn(null);
      doThrow(new RuntimeException("delete failed")).when(oneDrive).delete("up-bad");

      assertThatThrownBy(() -> storage.portableBackup("bookie/backups", "bookie-"))
          .isInstanceOf(IOException.class)
          .hasMessageContaining("failed read-back verification");
    }
  }

  @Nested
  class WritePreMigrationBackups {

    @Test
    void writesLocalH2CopiesAndUploadsEncryptedCopies() throws Exception {
      JdbcDataSource h2 = new JdbcDataSource();
      h2.setURL("jdbc:h2:file:" + tempDir.resolve("h2db").toAbsolutePath());
      h2.setUser("sa");
      try (Connection conn = h2.getConnection();
          Statement stmt = conn.createStatement()) {
        stmt.execute("CREATE TABLE sample (val VARCHAR(10))");
        stmt.execute("INSERT INTO sample VALUES ('ok')");
      }

      BackupStorageOperations h2Storage = buildStorage(h2);
      stubExportAndEncrypt();
      when(oneDrive.upload(any(), any()))
          .thenAnswer(inv -> {
            String path = inv.getArgument(0);
            byte[] uploadedBytes = ((InputStream) inv.getArgument(1)).readAllBytes();
            String id = path.endsWith(".zip.bookiebak") ? "id-zip" : "id-sql";
            when(oneDrive.download(id)).thenReturn(new ByteArrayInputStream(uploadedBytes));
            return OneDriveItem.builder()
                .id(id)
                .name(path.substring(path.lastIndexOf('/') + 1))
                .build();
          });

      PreMigrationResult result = h2Storage.writePreMigrationBackups(tempDir);

      assertThat(result.uploaded())
          .extracting(BackupFile::category)
          .containsOnly(BackupCategory.PRE_MIGRATION);
      assertThat(Path.of(result.localDirectory()).resolve("bookie-2026-09-22_19-00-00.sql"))
          .exists();
    }

    @Test
    void wrapsJdbcFailureInIllegalStateException() throws Exception {
      doAnswer(
              inv -> {
                Files.writeString(inv.getArgument(0), "archive-bytes");
                return null;
              })
          .when(exporter)
          .export(any());
      when(mockDataSource.getConnection()).thenThrow(new SQLException("db closed"));

      assertThatThrownBy(() -> storage.writePreMigrationBackups(tempDir))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("Failed to write database backup");
    }
  }

  @Nested
  class PruneAndFolderChecks {

    @Test
    void prunesPortableBackupsBeyondThirtyNewest() {
      List<OneDriveItem> items =
          new java.util.ArrayList<>(
              IntStream.range(0, 31)
                  .mapToObj(i ->
                      OneDriveItem.builder()
                          .id("id-" + i)
                          .name("b-" + i + ".bookiebak")
                          .lastModified("2026-08-%02dT00:00:00Z".formatted(i + 1))
                          .build())
                  .toList());
      items.add(OneDriveItem.builder().id("dir").name("dir").folder(true).build());
      items.add(OneDriveItem.builder().id("sql").name("old.sql").build());
      items.add(
          OneDriveItem.builder().id("bad-ts").name("bad.bookiebak").lastModified("x").build());
      when(oneDrive.listChildren("bookie/backups")).thenReturn(items);

      storage.pruneDailyBackups();

      verify(oneDrive).delete("id-0");
      verify(oneDrive).delete("bad-ts");
    }

    @Test
    void validatesLegacyAndAppFolderParentPaths() {
      assertThat(storage.isInBackupFolder(OneDriveItem.builder().id("1").parentPath(null).build()))
          .isFalse();
      assertThat(
              storage.isInBackupFolder(
                  OneDriveItem.builder()
                      .id("2")
                      .parentPath("\\drives\\d1\\items\\bookie\\backups\\rollback//")
                      .build()))
          .isTrue();
      assertThat(
              storage.isInBackupFolder(
                  OneDriveItem.builder()
                      .id("3")
                      .parentPath("/drive/root:/Bookie/Backups/Pre-Migration/")
                      .build()))
          .isTrue();

      OneDriveItem appValid =
          OneDriveItem.builder().id("4").parentPath("/drive/special/approot:/backups").build();
      when(oneDrive.appFolderRelativeParentPath(appValid)).thenReturn(Optional.of("Backups"));
      assertThat(storage.isInBackupFolder(appValid)).isTrue();

      OneDriveItem appInvalid =
          OneDriveItem.builder().id("5").parentPath("/drive/special/approot:/other").build();
      when(oneDrive.appFolderRelativeParentPath(appInvalid)).thenReturn(Optional.of("other"));
      assertThat(storage.isInBackupFolder(appInvalid)).isFalse();
    }
  }
}
