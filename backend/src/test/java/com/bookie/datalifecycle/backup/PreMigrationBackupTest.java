package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.migration.MigrationIntegrityException;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PreMigrationBackupTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-10-03T02:00:00Z"), ZoneOffset.UTC);

  @TempDir Path dataDirectory;

  @Mock private PortableBackupExporter exporter;
  @Mock private PortableBackupArchive archiveFormat;
  @Mock private BackupEncryption encryption;
  @Mock private Flyway flyway;
  @Mock private MigrationInfoService info;
  @Mock private MigrationInfo current;
  @Mock private MigrationInfo next;
  @Mock private MigrationInfo last;

  private PreMigrationBackup backup;

  @BeforeEach
  void anUpgradeIsPending() throws Exception {
    backup =
        new PreMigrationBackup(
            exporter, archiveFormat, encryption, dataDirectory.resolve("new"), CLOCK);
    lenient().when(flyway.info()).thenReturn(info);
    lenient().when(info.current()).thenReturn(current);
    lenient().when(info.pending()).thenReturn(new MigrationInfo[] {next, last});
    lenient().when(last.getVersion()).thenReturn(MigrationVersion.fromVersion("28"));
    lenient().when(encryption.isKeyConfirmed()).thenReturn(true);
    lenient()
        .doAnswer(invocation -> {
          String plain = Files.readString(invocation.<Path>getArgument(0));
          Files.writeString(invocation.<Path>getArgument(1), "ENC:" + plain);
          return null;
        })
        .when(encryption)
        .encrypt(any(), any());
    lenient()
        .doAnswer(invocation -> {
          Files.writeString(invocation.<Path>getArgument(0), "archive");
          return null;
        })
        .when(exporter)
        .export(any());
  }

  @Nested
  class Migrate {

    @Test
    void keepsAnEncryptedBackupBeforeUpgrading() throws Exception {
      backup.migrate(flyway);

      assertThat(backup.waiting()).hasSize(1);
      Path file = backup.waiting().getFirst();
      assertThat(file).hasFileName("bookie-before-v28-2026-10-03_02-00-00.bookiebak");
      assertThat(file).hasContent("ENC:archive");
      InOrder order = inOrder(exporter, archiveFormat, encryption, flyway);
      order.verify(exporter).export(any());
      order.verify(archiveFormat).read(any());
      order.verify(encryption).encrypt(any(), any());
      order.verify(flyway).migrate();
    }

    @Test
    void skipsTheBackupWhenNothingIsPending() {
      when(info.pending()).thenReturn(new MigrationInfo[0]);

      backup.migrate(flyway);

      verify(flyway).migrate();
      verifyNoInteractions(exporter, encryption);
    }

    @Test
    void skipsTheBackupOfAnEmptyDatabase() {
      when(info.current()).thenReturn(null);

      backup.migrate(flyway);

      verify(flyway).migrate();
      verifyNoInteractions(exporter, encryption);
    }

    @Test
    void upgradesWithoutABackupUntilTheKeyIsConfirmed() throws Exception {
      when(encryption.isKeyConfirmed()).thenReturn(false);

      backup.migrate(flyway);

      verify(flyway).migrate();
      verifyNoInteractions(exporter);
      assertThat(backup.waiting()).isEmpty();
    }

    @Test
    void refusesToUpgradeWhenTheExportFails() throws Exception {
      doThrow(new SQLException("snapshot")).when(exporter).export(any());

      assertRefused(SQLException.class);
    }

    @Test
    void refusesToUpgradeWhenTheArchiveDoesNotVerify() throws Exception {
      when(archiveFormat.read(any())).thenThrow(new MigrationIntegrityException("hash"));

      assertRefused(MigrationIntegrityException.class);
    }

    @Test
    void refusesToUpgradeWhenEncryptionFails() throws Exception {
      doThrow(new IOException("disk full")).when(encryption).encrypt(any(), any());

      assertRefused(IOException.class);
    }

    private void assertRefused(Class<? extends Exception> cause) {
      assertThatThrownBy(() -> backup.migrate(flyway))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "Could not back up the database before upgrading it to version 28, so it was not"
                  + " upgraded")
          .hasCauseInstanceOf(cause);
      verify(flyway, never()).migrate();
      assertThat(dataDirectory.resolve("new").resolve(PreMigrationBackup.FOLDER))
          .isEmptyDirectory();
    }
  }

  @Nested
  class Waiting {

    @Test
    void listsOnlyFinishedArchivesOldestFirst() throws Exception {
      Path folder =
          Files.createDirectories(dataDirectory.resolve("new").resolve(PreMigrationBackup.FOLDER));
      Path later = Files.writeString(folder.resolve("bookie-before-v28.bookiebak"), "b");
      Path earlier = Files.writeString(folder.resolve("bookie-before-v27.bookiebak"), "a");
      Files.writeString(folder.resolve("upgrade-1.partial"), "c");
      Files.createDirectory(folder.resolve("2026-01-01.bookiebak"));

      assertThat(backup.waiting()).containsExactly(earlier, later);
    }
  }
}
