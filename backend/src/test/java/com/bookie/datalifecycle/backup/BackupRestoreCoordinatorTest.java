package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.backup.BackupService.BackupCategory;
import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.backup.BackupService.RestoreResult;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.datalifecycle.restore.RestoreJournal;
import com.bookie.datalifecycle.restore.RestoreState;
import com.bookie.datalifecycle.restore.ShadowRestoreService;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.util.BackgroundWorkControl;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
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
class BackupRestoreCoordinatorTest {

  private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);

  @TempDir Path dataDirectory;

  @Mock private OneDrivePort oneDrive;
  @Mock private ShadowRestoreService shadowRestoreService;
  @Mock private PortableBackupImporter importer;
  @Mock private PortableBackupArchive archiveFormat;
  @Mock private BackupEncryption encryption;
  @Mock private BackgroundWorkControl backgroundWork;
  @Mock private BackupStorageOperations storage;

  private WriteFreeze writeFreeze;

  @BeforeEach
  void setUp() {
    writeFreeze = new WriteFreeze(dataDirectory);
  }

  private BackupRestoreCoordinator coordinator(boolean sqlServer) {
    return BackupRestoreCoordinator.builder()
        .oneDrive(oneDrive)
        .shadowRestoreService(shadowRestoreService)
        .importer(importer)
        .archiveFormat(archiveFormat)
        .encryption(encryption)
        .writeFreeze(writeFreeze)
        .backgroundWork(backgroundWork)
        .storage(storage)
        .sqlServer(sqlServer)
        .drainTimeout(DRAIN_TIMEOUT)
        .build();
  }

  private OneDriveItem stubValidItem(String id, String name, long size) {
    OneDriveItem item = OneDriveItem.builder().id(id).name(name).size(size).build();
    when(oneDrive.getItem(id)).thenReturn(Optional.of(item));
    when(storage.isInBackupFolder(item)).thenReturn(true);
    when(shadowRestoreService.maxRestoreBytes()).thenReturn(1024L);
    return item;
  }

  @Nested
  class ValidationAndLegacyRestore {

    @Test
    void rejectsMissingOutsideFolderOversizedAndEncryptedSqlItems() {
      BackupRestoreCoordinator h2 = coordinator(false);
      when(oneDrive.getItem("missing")).thenReturn(Optional.empty());
      assertThatThrownBy(() -> h2.restore("missing", false)).isInstanceOf(IOException.class);

      OneDriveItem outside = OneDriveItem.builder().id("out").name("a.sql").build();
      when(oneDrive.getItem("out")).thenReturn(Optional.of(outside));
      when(storage.isInBackupFolder(outside)).thenReturn(false);
      assertThatThrownBy(() -> h2.restore("out", false))
          .isInstanceOf(IllegalArgumentException.class);

      OneDriveItem huge = OneDriveItem.builder().id("big").name("a.sql").size(2048L).build();
      when(oneDrive.getItem("big")).thenReturn(Optional.of(huge));
      when(storage.isInBackupFolder(huge)).thenReturn(true);
      when(shadowRestoreService.maxRestoreBytes()).thenReturn(1024L);
      assertThatThrownBy(() -> h2.restore("big", false)).isInstanceOf(IOException.class);

      stubValidItem("enc-sql", "dump.sql.bookiebak", 50L);
      assertThatThrownBy(() -> h2.restore("enc-sql", false))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("manual recovery");
    }

    @Test
    void enforcesSqlServerConfirmationDownloadAndStagingForLegacySql() throws Exception {
      stubValidItem("sql-1", "legacy.sql", 20L);

      assertThatThrownBy(() -> coordinator(true).restore("sql-1", true))
          .isInstanceOf(IllegalArgumentException.class);

      assertThatThrownBy(() -> coordinator(false).restore("sql-1", false))
          .isInstanceOf(ResponseStatusException.class)
          .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
          .isEqualTo(HttpStatus.CONFLICT);

      when(oneDrive.download("sql-1")).thenReturn(null);
      assertThatThrownBy(() -> coordinator(false).restore("sql-1", true))
          .isInstanceOf(IOException.class);

      when(oneDrive.download("sql-1"))
          .thenReturn(new ByteArrayInputStream("SELECT 1;".getBytes(StandardCharsets.UTF_8)));
      when(shadowRestoreService.stage(eq("sql-1"), eq("legacy.sql"), eq(20L), any()))
          .thenReturn(sampleJournal(RestoreState.VALIDATED));

      RestoreResult result = coordinator(false).restore("sql-1", true);
      assertThat(result.state()).isEqualTo(RestoreState.VALIDATED);
      assertThat(result.validated()).isTrue();
      assertThat(result.restartRequired()).isTrue();
    }
  }

  @Nested
  class PortableRestore {

    @Test
    void handlesMissingDownloadUnconfirmedKeyAndTemporaryOrPreExistingFreeze() throws Exception {
      stubValidItem("port-1", "backup.bookiebak", 30L);
      BackupRestoreCoordinator coord = coordinator(true);

      when(oneDrive.download("port-1")).thenReturn(null);
      assertThatThrownBy(() -> coord.restore("port-1", false)).isInstanceOf(IOException.class);

      doAnswer(
              inv -> {
                Files.writeString(inv.getArgument(1), "zip");
                return null;
              })
          .when(encryption)
          .decrypt(any(), any());
      when(oneDrive.download("port-1"))
          .thenAnswer(inv -> new ByteArrayInputStream("enc".getBytes(StandardCharsets.UTF_8)));
      when(encryption.isKeyConfirmed()).thenReturn(false);

      assertThatThrownBy(() -> coord.restore("port-1", false))
          .isInstanceOf(ResponseStatusException.class);

      when(encryption.isKeyConfirmed()).thenReturn(true);
      when(backgroundWork.drainUntilIdle(DRAIN_TIMEOUT)).thenReturn(false);
      assertThatThrownBy(() -> coord.restore("port-1", false))
          .isInstanceOf(ResponseStatusException.class);
      assertThat(writeFreeze.isFrozen()).isFalse();

      when(backgroundWork.drainUntilIdle(DRAIN_TIMEOUT)).thenReturn(true);
      when(storage.portableBackup("bookie/backups", "bookie-safety-"))
          .thenReturn(new BackupFile("s1", "safety.bookiebak", 10L, "", BackupCategory.PORTABLE));
      doThrow(new SQLException("boom")).when(importer).importArchive(any());
      assertThatThrownBy(() -> coord.restore("port-1", false)).isInstanceOf(IOException.class);
      assertThat(writeFreeze.isFrozen()).isFalse();

      writeFreeze.freeze();
      assertThatThrownBy(() -> coord.restore("port-1", false)).isInstanceOf(IOException.class);
      assertThat(writeFreeze.isFrozen()).isTrue();

      org.mockito.Mockito.doReturn(null).when(importer).importArchive(any());
      RestoreResult restored = coord.restore("port-1", false);
      assertThat(restored.restored()).isTrue();
      assertThat(writeFreeze.isFrozen()).isFalse();
      verify(archiveFormat, org.mockito.Mockito.atLeastOnce()).read(any());
    }
  }

  @Nested
  class Status {

    @Test
    void returnsMappedJournalOrIdleWhenEmpty() throws IOException {
      BackupRestoreCoordinator coord = coordinator(false);
      when(shadowRestoreService.currentJournal()).thenReturn(Optional.empty());
      assertThat(coord.restoreStatus().state()).isEqualTo(RestoreState.IDLE);

      when(shadowRestoreService.currentJournal())
          .thenReturn(Optional.of(sampleJournal(RestoreState.POST_START_VALIDATED)));
      assertThat(coord.restoreStatus().restored()).isTrue();
    }
  }

  private static RestoreJournal sampleJournal(RestoreState state) {
    return new RestoreJournal(
        RestoreJournal.CURRENT_VERSION,
        "r-1",
        state,
        "f-1",
        "legacy.sql",
        20L,
        "h1",
        "data",
        "data/live",
        "data/shadow",
        "data/rb",
        "data/fail",
        "data/manifest.json",
        "data/audit.json",
        "lh",
        "sh",
        "mh",
        "2026-09-22T19:00:00Z",
        "2026-09-22T19:00:00Z",
        "ok",
        "jh");
  }
}
