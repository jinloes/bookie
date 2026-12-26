package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.backup.BackupService.BackupCategory;
import com.bookie.datalifecycle.backup.BackupService.BackupFile;
import com.bookie.datalifecycle.backup.BackupService.RestoreResult;
import com.bookie.datalifecycle.migration.MigrationIntegrityException;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.util.BackgroundWorkControl;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class BackupServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-22T19:00:00Z");
  private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(7);
  private static final long MAX_RESTORE_BYTES = 1024;

  @TempDir Path dataDirectory;

  @Mock private OutlookAuthorization outlook;
  @Mock private PortableBackupExporter exporter;
  @Mock private PortableBackupImporter importer;
  @Mock private PortableBackupArchive archiveFormat;
  @Mock private BackupEncryption encryption;
  @Mock private PreMigrationBackup preMigrationBackup;
  @Mock private BackgroundWorkControl backgroundWork;

  private final MutableClock clock = new MutableClock(NOW);
  private final FakeOneDrive oneDrive = new FakeOneDrive();
  private final WriteFreeze writeFreeze = new WriteFreeze();

  private BackupService service() {
    return service(dataDirectory);
  }

  private BackupService service(Path directory) {
    return BackupService.builder()
        .clock(clock)
        .oneDrive(oneDrive)
        .outlookAuthorization(outlook)
        .exporter(exporter)
        .importer(importer)
        .archiveFormat(archiveFormat)
        .encryption(encryption)
        .preMigrationBackup(preMigrationBackup)
        .writeFreeze(writeFreeze)
        .backgroundWork(backgroundWork)
        .dataDirectory(directory)
        .maxRestoreBytes(MAX_RESTORE_BYTES)
        .drainTimeout(DRAIN_TIMEOUT)
        .build();
  }

  private void keyConfirmed() throws IOException {
    when(encryption.isKeyConfirmed()).thenReturn(true);
  }

  private void connected() {
    when(outlook.isConnected()).thenReturn(true);
  }

  /** The fake cipher prefixes the plaintext so tests can tell encrypted bytes apart. */
  private void encryptionPrefixes() throws IOException {
    doAnswer(
            invocation -> {
              Path source = invocation.getArgument(0);
              Path target = invocation.getArgument(1);
              byte[] plain = Files.readAllBytes(source);
              byte[] sealed = new byte[plain.length + 4];
              System.arraycopy("ENC:".getBytes(StandardCharsets.UTF_8), 0, sealed, 0, 4);
              System.arraycopy(plain, 0, sealed, 4, plain.length);
              Files.write(target, sealed);
              return null;
            })
        .when(encryption)
        .encrypt(any(), any());
  }

  private void exporterWrites(String content) throws Exception {
    doAnswer(
            invocation -> {
              Files.writeString(invocation.getArgument(0), content);
              return null;
            })
        .when(exporter)
        .export(any());
  }

  private void portableBackupsWork() throws Exception {
    keyConfirmed();
    encryptionPrefixes();
    exporterWrites("archive");
  }

  private void drains(boolean idle) {
    when(backgroundWork.drainUntilIdle(DRAIN_TIMEOUT)).thenReturn(idle);
  }

  private static ResponseStatusException conflict(Throwable thrown) {
    return assertStatus(thrown, HttpStatus.CONFLICT);
  }

  private static ResponseStatusException assertStatus(Throwable thrown, HttpStatus status) {
    assertThat(thrown).isInstanceOf(ResponseStatusException.class);
    ResponseStatusException exception = (ResponseStatusException) thrown;
    assertThat(exception.getStatusCode()).isEqualTo(status);
    return exception;
  }

  @Nested
  class Backup {

    @Test
    void writesAVerifiedEncryptedPortableArchive() throws Exception {
      portableBackupsWork();

      BackupFile file = service().backup();

      assertThat(file.name()).isEqualTo("bookie-2026-09-22_19-00-00.bookiebak");
      assertThat(file.category()).isEqualTo(BackupCategory.PORTABLE);
      assertThat(oneDrive.content(file.id())).isEqualTo("ENC:archive");
      verify(archiveFormat).read(any());
    }

    @Test
    void refusesWithoutAConfirmedKey() {
      Throwable thrown = catchThrowable(service()::backup);

      assertThat(conflict(thrown).getReason()).contains("confirm it on the Backup page");
      verifyNoInteractions(exporter);
    }

    @Test
    void reportsAFailedExport() throws Exception {
      keyConfirmed();
      when(exporter.export(any())).thenThrow(new SQLException("snapshot"));

      assertThatThrownBy(service()::backup)
          .isInstanceOf(IOException.class)
          .hasMessage("Portable export failed");
      assertThat(oneDrive.items).isEmpty();
    }

    @Test
    void deletesAnUploadWhoseReadBackDiffers() throws Exception {
      portableBackupsWork();
      oneDrive.corruptDownloads = true;

      assertThatThrownBy(service()::backup)
          .isInstanceOf(IOException.class)
          .hasMessageStartingWith("Uploaded backup failed read-back verification");
      assertThat(oneDrive.items).isEmpty();
    }

    @Test
    void treatsAMissingReadBackAsAMismatchEvenIfTheDeleteFails() throws Exception {
      portableBackupsWork();
      oneDrive.nullDownloads = true;
      oneDrive.failDeletes = true;

      assertThatThrownBy(service()::backup)
          .isInstanceOf(IOException.class)
          .hasMessageStartingWith("Uploaded backup failed read-back verification");
    }
  }

  @Nested
  class Retention {

    @Test
    void keepsTheNewestThirtyPortableBackupsAndNeverPrunesOtherFiles() throws Exception {
      portableBackupsWork();
      IntStream.range(0, 30)
          .forEach(day ->
              oneDrive.put(
                  "bookie/backups",
                  "bookie-day-%02d.bookiebak".formatted(day),
                  "2026-08-%02dT00:00:00Z".formatted(day + 1)));
      oneDrive.put("bookie/backups", "bookie-unparseable.bookiebak", "not-a-date");
      oneDrive.put("bookie/backups", "bookie-undated.bookiebak", null);
      oneDrive.put("bookie/backups", "bookie-legacy.sql", "2020-01-01T00:00:00Z");
      oneDrive.putFolder("bookie/backups", "pre-migration");
      oneDrive.put("bookie/backups/pre-migration", "old.bookiebak", "2020-01-01T00:00:00Z");
      oneDrive.put("bookie/backups/rollback", "older.bookiebak", "2020-01-01T00:00:00Z");

      service().backup();

      assertThat(oneDrive.names())
          .doesNotContain(
              "bookie-day-00.bookiebak", "bookie-unparseable.bookiebak", "bookie-undated.bookiebak")
          .contains(
              "bookie-day-01.bookiebak",
              "bookie-2026-09-22_19-00-00.bookiebak",
              "bookie-legacy.sql",
              "pre-migration",
              "old.bookiebak",
              "older.bookiebak");
      assertThat(oneDrive.names().stream().filter(name -> name.startsWith("bookie-day-")))
          .hasSize(29);
    }
  }

  @Nested
  class StartupBackup {

    @Test
    void takesABackupWhenNoneWasRecorded() throws Exception {
      portableBackupsWork();
      connected();

      service().startupBackup();

      assertThat(oneDrive.names()).containsExactly("bookie-2026-09-22_19-00-00.bookiebak");
    }

    @Test
    void skipsUntilTheKeyIsConfirmed() throws Exception {
      service().startupBackup();

      verifyNoInteractions(outlook, exporter);
    }

    @Test
    void skipsWhenOutlookIsNotConnected() throws Exception {
      keyConfirmed();

      service().startupBackup();

      verifyNoInteractions(exporter);
    }

    @Test
    void swallowsFailures() throws Exception {
      keyConfirmed();
      connected();
      when(exporter.export(any())).thenThrow(new SQLException("asleep"));

      service().startupBackup();

      assertThat(oneDrive.items).isEmpty();
    }
  }

  @Nested
  class RecordedBackup {

    @Test
    void anotherStartWithinADayOfABackupWakesNeitherOutlookNorTheDatabase() throws Exception {
      portableBackupsWork();
      connected();
      service().startupBackup();
      clock.advance(Duration.ofHours(23));

      service().startupBackup();

      verify(outlook, times(1)).isConnected();
      verify(exporter, times(1)).export(any());
    }

    @Test
    void anotherStartMoreThanADayAfterABackupTakesANewOne() throws Exception {
      portableBackupsWork();
      connected();
      service().startupBackup();
      clock.advance(Duration.ofHours(24).plusSeconds(1));

      service().startupBackup();

      assertThat(oneDrive.items).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not a time", "2027-01-01T00:00:00Z"})
    void anUnreadableOrFutureTimeDoesNotPostponeTheBackup(String recorded) throws Exception {
      portableBackupsWork();
      connected();
      Files.writeString(dataDirectory.resolve(BackupService.LAST_BACKUP_FILE), recorded);

      service().startupBackup();

      assertThat(oneDrive.items).hasSize(1);
    }

    @Test
    void aBackupThatCannotBeRecordedStillSucceeds() throws Exception {
      portableBackupsWork();

      assertThat(service(dataDirectory.resolve("missing")).backup().name()).startsWith("bookie-");
    }

    @Test
    void anOnDemandBackupPostponesTheHourlyOne() throws Exception {
      portableBackupsWork();
      BackupService service = service();
      service.backup();

      service.hourlyCheck();

      verify(exporter, times(1)).export(any());
    }
  }

  @Nested
  class BackupsMadeBeforeAnUpgrade {

    private Path waiting;

    @BeforeEach
    void aBackupIsWaiting() throws Exception {
      waiting = Files.writeString(dataDirectory.resolve("bookie-before-v27.bookiebak"), "ENC:old");
      when(preMigrationBackup.waiting()).thenReturn(List.of(waiting));
    }

    @Test
    void areUploadedAndThenDeletedLocally() {
      connected();

      service().startupBackup();

      assertThat(service().listBackups())
          .extracting(BackupFile::name, BackupFile::category)
          .containsExactly(tuple("bookie-before-v27.bookiebak", BackupCategory.PRE_MIGRATION));
      assertThat(waiting).doesNotExist();
    }

    @Test
    void stayWhileOutlookIsNotConnected() {
      service().startupBackup();

      assertThat(waiting).exists();
      assertThat(oneDrive.items).isEmpty();
    }

    @Test
    void stayWhenTheUploadCannotBeVerified() {
      connected();
      oneDrive.corruptDownloads = true;

      service().startupBackup();

      assertThat(waiting).exists();
      assertThat(oneDrive.items).isEmpty();
    }
  }

  @Nested
  class HourlyCheck {

    @Test
    void backsUpWithoutDrainingWhenNoBackupWasTakenYet() throws Exception {
      portableBackupsWork();
      connected();

      service().hourlyCheck();

      verifyNoInteractions(backgroundWork);
      assertThat(oneDrive.items).hasSize(1);
    }

    @Test
    void doesNotRecheckOutlookWithinADayOfASkippedBackup() throws Exception {
      keyConfirmed();
      BackupService service = service();
      service.startupBackup();
      clock.advance(Duration.ofHours(23));

      service.hourlyCheck();

      verify(outlook, times(1)).isConnected();
      verifyNoInteractions(exporter);
    }

    @Test
    void doesNotRetryAFailedExportWithinADay() throws Exception {
      keyConfirmed();
      connected();
      when(exporter.export(any())).thenThrow(new SQLException("snapshot"));
      BackupService service = service();
      service.startupBackup();
      clock.advance(Duration.ofHours(1));

      service.hourlyCheck();

      verify(exporter, times(1)).export(any());
    }

    @Test
    void retriesAFailedExportOnceTheAttemptIsOverADayOld() throws Exception {
      keyConfirmed();
      connected();
      when(exporter.export(any())).thenThrow(new SQLException("snapshot"));
      BackupService service = service();
      service.startupBackup();
      clock.advance(Duration.ofHours(24).plusSeconds(1));

      service.hourlyCheck();

      verify(exporter, times(2)).export(any());
    }

    @Test
    void backsUpAtTheNextCheckOnceTheKeyIsConfirmed() throws Exception {
      when(encryption.isKeyConfirmed()).thenReturn(false, true);
      encryptionPrefixes();
      exporterWrites("archive");
      connected();
      BackupService service = service();
      service.startupBackup();
      clock.advance(Duration.ofHours(1));

      service.hourlyCheck();

      assertThat(oneDrive.items).hasSize(1);
    }

    @Test
    void checksStalenessWithoutTouchingTheDatabaseOrOneDrive() throws Exception {
      portableBackupsWork();
      connected();
      BackupService service = service();
      service.startupBackup();
      oneDrive.calls = 0;
      clock.advance(Duration.ofHours(23));

      service.hourlyCheck();

      assertThat(oneDrive.calls).isZero();
      verify(exporter).export(any());
    }

    @Test
    void backsUpAgainOnceTheNewestBackupIsOverADayOld() throws Exception {
      portableBackupsWork();
      connected();
      BackupService service = service();
      service.startupBackup();
      clock.advance(Duration.ofHours(24).plusSeconds(1));

      service.hourlyCheck();

      assertThat(oneDrive.names())
          .containsExactlyInAnyOrder(
              "bookie-2026-09-22_19-00-00.bookiebak", "bookie-2026-09-23_19-00-01.bookiebak");
    }
  }

  @Nested
  class Listing {

    @Test
    void listsRootPreMigrationAndRollbackFilesWithTheirCategories() {
      oneDrive.put("bookie/backups", "bookie-a.bookiebak", "2026-09-01T00:00:00Z");
      oneDrive.put("bookie/backups", "bookie-b.sql", "2026-09-01T00:00:00Z");
      oneDrive.putFolder("bookie/backups", "rollback");
      oneDrive.putFolder("bookie/backups/pre-migration", "nested");
      oneDrive.putFolder("bookie/backups/rollback", "nested");
      oneDrive.put("bookie/backups/pre-migration", "bookie-c.zip.bookiebak", null);
      oneDrive.put("bookie/backups/rollback", "bookie-rollback-d.bookiebak", null);

      List<BackupFile> files = service().listBackups();

      assertThat(files)
          .extracting(BackupFile::name, BackupFile::category)
          .containsExactly(
              tuple("bookie-a.bookiebak", BackupCategory.PORTABLE),
              tuple("bookie-b.sql", BackupCategory.LEGACY),
              tuple("bookie-c.zip.bookiebak", BackupCategory.PRE_MIGRATION),
              tuple("bookie-rollback-d.bookiebak", BackupCategory.ROLLBACK));
      assertThat(files.get(2).lastModified()).isEmpty();
    }

    @Test
    void defaultsMissingFieldsToEmptyText() {
      BackupFile file =
          BackupFile.from(OneDriveItem.builder().size(3).build(), BackupCategory.PORTABLE);

      assertThat(file).isEqualTo(new BackupFile("", "", 3, "", BackupCategory.LEGACY));
    }

    @Test
    void deleteForwardsToOneDrive() {
      oneDrive.put("bookie/backups", "bookie-a.bookiebak", null);
      String id = oneDrive.items.keySet().iterator().next();

      service().delete(id);

      assertThat(oneDrive.items).isEmpty();
    }
  }

  @Nested
  class KeyAndStatus {

    @Test
    void reportsWhetherTheKeyIsConfirmed() throws Exception {
      keyConfirmed();

      assertThat(service().status()).isEqualTo(new BackupService.BackupStatus(true));
    }

    @Test
    void revealsTheKeyUntilItIsConfirmed() throws Exception {
      when(encryption.revealKey()).thenReturn("secret-key");

      assertThat(service().revealBackupKey()).isEqualTo("secret-key");
    }

    @Test
    void answersConflictOnceTheKeyWasConfirmed() throws Exception {
      when(encryption.revealKey()).thenThrow(new IllegalStateException("already confirmed"));

      Throwable thrown = catchThrowable(service()::revealBackupKey);

      assertThat(conflict(thrown).getReason()).isEqualTo("already confirmed");
    }

    @Test
    void confirmsTheKey() throws Exception {
      service().confirmBackupKey();

      verify(encryption).confirmKey();
    }
  }

  @Nested
  class Restore {

    private final PortableBackupArchive.Contents contents =
        new PortableBackupArchive.Contents(null, Map.of());

    private String put(String folder, String name, long size) {
      return oneDrive.put(folder, name, null, size, "ENC:archive");
    }

    private String putBackup() {
      return put("bookie/backups", "bookie-x.bookiebak", 10);
    }

    private void decryptionStrips() throws IOException {
      doAnswer(
              invocation -> {
                byte[] sealed = Files.readAllBytes(invocation.<Path>getArgument(0));
                Files.write(
                    invocation.<Path>getArgument(1), Arrays.copyOfRange(sealed, 4, sealed.length));
                return null;
              })
          .when(encryption)
          .decrypt(any(), any());
    }

    private void restorable() throws Exception {
      decryptionStrips();
      keyConfirmed();
      when(importer.readRestorable(any())).thenReturn(contents);
    }

    private void assertNothingChanged() {
      assertThat(writeFreeze.isFrozen()).isFalse();
      verifyNoInteractions(exporter);
    }

    @Test
    void takesASafetyBackupAndReplacesTheDataWhileWritesAreBlocked() throws Exception {
      String id = putBackup();
      portableBackupsWork();
      decryptionStrips();
      drains(true);
      List<Path> archives = new ArrayList<>();
      when(importer.readRestorable(any()))
          .thenAnswer(invocation -> {
            Path archive = invocation.getArgument(0);
            assertThat(archive).hasContent("archive");
            archives.add(archive);
            return contents;
          });
      when(importer.importArchive(contents))
          .thenAnswer(invocation -> {
            assertThat(writeFreeze.isFrozen()).isTrue();
            assertThat(oneDrive.names()).contains("bookie-safety-2026-09-22_19-00-00.bookiebak");
            return null;
          });

      RestoreResult result = service().restore(id);

      assertThat(result.message()).isEqualTo("Backup restored and checked");
      verify(importer).importArchive(contents);
      assertThat(archives.getFirst().getParent()).doesNotExist();
      assertThat(writeFreeze.isFrozen()).isFalse();
    }

    @Test
    void answersNotFoundWhenTheBackupIsMissing() {
      Throwable thrown = catchThrowable(() -> service().restore("missing"));

      assertStatus(thrown, HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "/drive/root:/Documents",
          "/drive/root:/bookie/backups/archive",
          "/drive/root:/Scans/backups",
          "/drive/root:/Photos/items/bookie/backups",
          "/drive/root:/Apps/Bookie/receipts/backups"
        })
    void rejectsItemsOutsideTheBackupFolders(String parentPath) {
      oneDrive.putAt("file-1", "x.bookiebak", parentPath);

      assertThatThrownBy(() -> service().restore("file-1"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("not a backup");
      verifyNoInteractions(importer, encryption);
    }

    @Test
    void rejectsItemsWithoutAParentPath() {
      oneDrive.putAt("file-1", "x.bookiebak", null);

      assertThatThrownBy(() -> service().restore("file-1"))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "/drive/root:/Bookie/Backups",
          "/drives/drive-1/items/bookie/backups",
          "/drive/root:/Apps/Bookie/backups",
          "/drive/root:/Apps/Bookie/backups/pre-migration"
        })
    void acceptsCaseVariantLegacyAndAppFolderBackupPaths(String parentPath) throws Exception {
      oneDrive.putAt("file-ok", "x.bookiebak", parentPath);
      portableBackupsWork();
      restorable();
      drains(true);

      service().restore("file-ok");

      verify(importer).importArchive(contents);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bookie-a.sql", "bookie-a.sql.bookiebak"})
    void explainsThatScriptsOfTheOldLocalDatabaseCannotBeRestored(String name) {
      String id = put("bookie/backups/pre-migration", name, 10);

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("can no longer be restored");
      verifyNoInteractions(importer, encryption);
    }

    @Test
    void rejectsFilesOverTheSizeLimitBeforeDownloading() {
      String id = put("bookie/backups", "bookie-a.bookiebak", MAX_RESTORE_BYTES + 1);

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("larger than the 1024-byte limit");
      verifyNoInteractions(encryption);
    }

    @Test
    void reportsAMissingDownload() {
      String id = putBackup();
      oneDrive.nullDownloads = true;

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IOException.class)
          .hasMessageContaining("Could not download");
      assertNothingChanged();
    }

    @Test
    void reportsAMissingKeyBeforeAnUnconfirmedOne() throws Exception {
      String id = putBackup();
      doThrow(new IllegalStateException("backup key missing/mismatched: no key in Keychain"))
          .when(encryption)
          .decrypt(any(), any());

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageStartingWith("backup key missing/mismatched");
      assertNothingChanged();
    }

    @Test
    void requiresAConfirmedKeyForTheSafetyBackup() {
      String id = putBackup();

      Throwable thrown = catchThrowable(() -> service().restore(id));

      assertThat(conflict(thrown).getReason()).contains("backup key");
      assertNothingChanged();
    }

    @Test
    void passesOnWhyAnArchiveOfAnotherVersionCannotBeRestored() throws Exception {
      String id = putBackup();
      decryptionStrips();
      keyConfirmed();
      when(importer.readRestorable(any())).thenThrow(new IllegalArgumentException("Update Bookie"));

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Update Bookie");
      assertNothingChanged();
    }

    @Test
    void rejectsADamagedArchiveBeforeChangingAnything() throws Exception {
      String id = putBackup();
      decryptionStrips();
      keyConfirmed();
      when(importer.readRestorable(any())).thenThrow(new MigrationIntegrityException("hash"));

      Throwable thrown = catchThrowable(() -> service().restore(id));

      assertThat(assertStatus(thrown, HttpStatus.BAD_REQUEST).getReason()).contains("damaged");
      assertNothingChanged();
    }

    @Test
    void refusesASecondRestoreWithoutUnblockingTheFirst() throws Exception {
      String id = putBackup();
      restorable();
      writeFreeze.freeze();

      Throwable thrown = catchThrowable(() -> service().restore(id));

      assertThat(conflict(thrown).getReason()).isEqualTo("A restore is already running");
      assertThat(writeFreeze.isFrozen()).isTrue();
      verifyNoInteractions(exporter);
    }

    @Test
    void changesNothingWhileImportsAreStillRunning() throws Exception {
      String id = putBackup();
      restorable();
      drains(false);

      Throwable thrown = catchThrowable(() -> service().restore(id));

      assertThat(conflict(thrown).getReason()).contains("still importing");
      assertNothingChanged();
    }

    @Test
    void changesNothingWithoutASafetyBackup() throws Exception {
      String id = putBackup();
      restorable();
      drains(true);
      when(exporter.export(any())).thenThrow(new SQLException("snapshot"));

      assertThatThrownBy(() -> service().restore(id))
          .isInstanceOf(IOException.class)
          .hasMessage("Portable export failed");
      verify(importer, never()).importArchive(any());
      assertThat(writeFreeze.isFrozen()).isFalse();
    }

    @ParameterizedTest
    @MethodSource("com.bookie.datalifecycle.backup.BackupServiceTest#importFailures")
    void reportsThatAFailedImportChangedNothing(Exception failure) throws Exception {
      String id = putBackup();
      portableBackupsWork();
      restorable();
      drains(true);
      when(importer.importArchive(any())).thenThrow(failure);

      Throwable thrown = catchThrowable(() -> service().restore(id));

      assertThat(assertStatus(thrown, HttpStatus.INTERNAL_SERVER_ERROR).getReason())
          .contains("your data was not changed");
      assertThat(writeFreeze.isFrozen()).isFalse();
    }
  }

  static Stream<Exception> importFailures() {
    return Stream.of(new SQLException("offline"), new MigrationIntegrityException("mismatch"));
  }

  private record StoredFile(OneDriveItem item, byte[] content) {}

  private final class FakeOneDrive implements OneDrivePort {

    private final Map<String, StoredFile> items = new LinkedHashMap<>();
    private int nextId;
    private int calls;
    private boolean corruptDownloads;
    private boolean nullDownloads;
    private boolean failDeletes;

    String put(String folder, String name, String lastModified) {
      return put(folder, name, lastModified, 1, "x");
    }

    String put(String folder, String name, String lastModified, long size, String content) {
      String id = "id-" + nextId++;
      items.put(
          id,
          new StoredFile(
              OneDriveItem.builder()
                  .id(id)
                  .name(name)
                  .size(size)
                  .lastModified(lastModified)
                  .parentPath("/drive/root:/" + folder)
                  .build(),
              content.getBytes(StandardCharsets.UTF_8)));
      return id;
    }

    void putAt(String id, String name, String parentPath) {
      items.put(
          id,
          new StoredFile(
              OneDriveItem.builder().id(id).name(name).size(6).parentPath(parentPath).build(),
              "ENC:archive".getBytes(StandardCharsets.UTF_8)));
    }

    void putFolder(String parent, String name) {
      String id = "id-" + nextId++;
      items.put(
          id,
          new StoredFile(
              OneDriveItem.builder()
                  .id(id)
                  .name(name)
                  .folder(true)
                  .parentPath("/drive/root:/" + parent)
                  .build(),
              new byte[0]));
    }

    List<String> names() {
      return items.values().stream().map(file -> file.item().name()).toList();
    }

    String content(String id) {
      return new String(items.get(id).content(), StandardCharsets.UTF_8);
    }

    @Override
    public OneDriveItem upload(String path, InputStream content) {
      calls++;
      int slash = path.lastIndexOf('/');
      byte[] bytes;
      try {
        bytes = content.readAllBytes();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      String id =
          put(
              path.substring(0, slash),
              path.substring(slash + 1),
              clock.instant().toString(),
              bytes.length,
              new String(bytes, StandardCharsets.UTF_8));
      return items.get(id).item();
    }

    @Override
    public List<OneDriveItem> listChildren(String folderPath) {
      calls++;
      return items.values().stream()
          .map(StoredFile::item)
          .filter(item -> item.parentPath().equals("/drive/root:/" + folderPath))
          .toList();
    }

    @Override
    public boolean isAppFolderItem(OneDriveItem item) {
      return item != null
          && item.parentPath() != null
          && item.parentPath().startsWith("/drive/root:/Apps/Bookie");
    }

    @Override
    public List<OneDriveItem> listChildrenById(String itemId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<OneDriveItem> getItem(String fileId) {
      calls++;
      return Optional.ofNullable(items.get(fileId)).map(StoredFile::item);
    }

    @Override
    public InputStream download(String fileId) {
      calls++;
      if (nullDownloads) {
        return null;
      }
      byte[] bytes = items.get(fileId).content();
      if (corruptDownloads) {
        bytes = "tampered".getBytes(StandardCharsets.UTF_8);
      }
      return new ByteArrayInputStream(bytes);
    }

    @Override
    public void delete(String fileId) {
      calls++;
      if (failDeletes) {
        throw new IllegalStateException("offline");
      }
      items.remove(fileId);
    }

    @Override
    public String ensureFolder(String parentPath, String name) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void move(String itemId, String destinationFolderId) {
      throw new UnsupportedOperationException();
    }
  }

  private static final class MutableClock extends Clock {

    private Instant instant;

    private MutableClock(Instant instant) {
      this.instant = instant;
    }

    void advance(Duration duration) {
      instant = instant.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
