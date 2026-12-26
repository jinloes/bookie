package com.bookie.datalifecycle.portable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.migration.MigrationIntegrityException;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifestCodec;
import com.bookie.datalifecycle.migration.MigrationIntegrityVerifier;
import com.bookie.sqlserver.SqlServerTestContainer;
import com.bookie.util.BackgroundWorkControl;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;

class PortableBackupImporterTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-10-03T02:00:00Z"), ZoneOffset.UTC);
  // More rows than one insert batch, so the batch flush and the remainder both run.
  private static final int ROWS = 501;
  private static final String LEDGER = "FINANCIAL_TRANSACTIONS";

  @TempDir Path dir;

  private DataSource dataSource = mock(DataSource.class);
  private final PortableBackupArchive archive = new PortableBackupArchive();
  private final SchemaMigrations migrations = new SchemaMigrations();
  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();
  private MigrationIntegrityVerifier verifier = new MigrationIntegrityVerifier();

  @SuppressWarnings("unchecked")
  private final ObjectProvider<BackgroundWorkControl> control = mock(ObjectProvider.class);

  private PortableBackupImporter importer() {
    return new PortableBackupImporter(dataSource, verifier, archive, migrations, control, "test");
  }

  /** A backup that Bookie wrote while its database was still H2, at schema {@code version}. */
  private static Path h2Backup(String version) throws Exception {
    return Path.of(
        PortableBackupImporterTest.class
            .getResource("/fixtures/backups/h2-v" + version + ".zip")
            .toURI());
  }

  private static PortableBackupArchive.Contents with(
      PortableBackupArchive.Contents contents, String version, MigrationIntegrityManifest sealed) {
    PortableBackupArchive.Manifest manifest = contents.manifest();
    return new PortableBackupArchive.Contents(
        new PortableBackupArchive.Manifest(
            manifest.formatVersion(),
            version,
            manifest.vendor(),
            manifest.createdAt(),
            manifest.tables(),
            sealed),
        contents.rows());
  }

  private MigrationIntegrityManifest reseal(
      MigrationIntegrityManifest manifest,
      String schemaVersion,
      SortedMap<String, List<String>> tableColumns,
      List<FinancialAggregate> aggregates) {
    return codec.seal(
        new MigrationIntegrityManifest(
            manifest.manifestVersion(),
            schemaVersion,
            manifest.applicationVersion(),
            manifest.sourceDatabaseHash(),
            manifest.tableCounts(),
            tableColumns,
            manifest.tableIdentityColumns(),
            aggregates,
            manifest.referenceCounts(),
            manifest.uniquenessChecks(),
            manifest.orphanChecks(),
            manifest.rowHashes(),
            manifest.preservedColumnHashes(),
            ""));
  }

  @Nested
  class ReadRestorable {

    private Path backupOfVersion(String version, String sealedVersion) throws Exception {
      PortableBackupArchive.Contents contents = archive.read(h2Backup("26"));
      MigrationIntegrityManifest sealed = contents.manifest().integrityManifest();
      PortableBackupArchive.Manifest manifest =
          with(
                  contents,
                  version,
                  reseal(
                      sealed, sealedVersion, sealed.tableColumns(), sealed.financialAggregates()))
              .manifest();
      Path target = dir.resolve("other-version.zip");
      archive.write(target, manifest, contents.rows());
      return target;
    }

    @ParameterizedTest
    @ValueSource(strings = {"24", "25", "26"})
    void acceptsEveryVersionBookieHasScriptsFor(String version) throws Exception {
      assertThat(importer().readRestorable(h2Backup(version)).manifest().flywayVersion())
          .isEqualTo(version);
    }

    @Test
    void asksForAnUpdateWhenTheBackupIsNewer() throws Exception {
      Path backup = backupOfVersion("99", "99");

      assertThatThrownBy(() -> importer().readRestorable(backup))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("newer version of Bookie (database version 99")
          .hasMessageContaining("Update Bookie");
    }

    @Test
    void namesTheOldestVersionWhenTheBackupIsOlder() throws Exception {
      Path backup = backupOfVersion("23", "23");

      assertThatThrownBy(() -> importer().readRestorable(backup))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("only restore backups from version 24 or later");
    }

    @Test
    void rejectsConflictingVersions() throws Exception {
      Path backup = backupOfVersion("25", "26");

      assertThatThrownBy(() -> importer().readRestorable(backup))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("conflicting schema versions");
    }
  }

  private abstract class OnSqlServer {

    SqlServerTestContainer.Database database;

    @BeforeEach
    void createDatabase() throws Exception {
      database = SqlServerTestContainer.createDatabase();
      database.migrate();
      dataSource = database.appDataSource();
      execute(
          """
          INSERT INTO household_members (name) VALUES (N'Zoë 🏠 名前');
          INSERT INTO financial_transactions (
              amount, direction, transaction_date, description, activity_id, neutral_category_id
          )
          SELECT TOP %d
              ROW_NUMBER() OVER (ORDER BY a.object_id) + 0.25,
              N'INCOME',
              '2026-08-24',
              CONCAT(N'Row — ', ROW_NUMBER() OVER (ORDER BY a.object_id)),
              (SELECT id FROM financial_activities WHERE system_key = N'NEEDS_CLASSIFICATION'),
              (SELECT MIN(id) FROM neutral_categories WHERE direction = N'INCOME')
          FROM sys.all_objects a
          """
              .formatted(ROWS));
    }

    void execute(String sql) throws Exception {
      try (Connection connection = dataSource.getConnection();
          Statement statement = connection.createStatement()) {
        statement.execute(sql);
      }
    }

    long single(String sql) throws Exception {
      try (Connection connection = dataSource.getConnection();
          Statement statement = connection.createStatement();
          ResultSet result = statement.executeQuery(sql)) {
        result.next();
        return result.getLong(1);
      }
    }

    void insertTransaction(String description) throws Exception {
      execute(
          """
          INSERT INTO financial_transactions (
              amount, direction, transaction_date, description, activity_id, neutral_category_id
          )
          SELECT TOP 1 1, direction, '2026-09-01', N'%s', 1, id
          FROM neutral_categories ORDER BY id
          """
              .formatted(description));
    }

    MigrationIntegrityManifest capture() throws Exception {
      try (Connection connection = dataSource.getConnection()) {
        return new MigrationIntegrityVerifier().capture(connection, "test");
      }
    }

    PortableBackupArchive.Contents exported() throws Exception {
      Path target = dir.resolve("backup.zip");
      new PortableBackupExporter(dataSource, verifier, archive, CLOCK, "test").export(target);
      return importer().readRestorable(target);
    }
  }

  @Nested
  @Tag("sqlserver")
  class ImportArchive extends OnSqlServer {

    @Test
    void replacesEveryRowAndGivesNewRowsNewIds() throws Exception {
      MigrationIntegrityManifest original = capture();
      PortableBackupArchive.Contents backup = exported();
      long maxId = single("SELECT MAX(id) FROM financial_transactions");
      execute("DELETE FROM financial_transactions WHERE id = " + maxId);
      execute("UPDATE financial_transactions SET description = N'changed'");
      insertTransaction("added later");
      long laterId = single("SELECT MAX(id) FROM financial_transactions");

      PortableBackupImporter.ImportResult result = importer().importArchive(backup);

      assertThat(result.after().rowHashes()).isEqualTo(original.rowHashes());
      assertThat(result.archiveManifest().flywayVersion()).isEqualTo("27");
      assertThat(capture().rowHashes()).isEqualTo(original.rowHashes());
      insertTransaction("after the restore");
      assertThat(single("SELECT MAX(id) FROM financial_transactions")).isGreaterThan(laterId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"24", "25", "26"})
    void upgradesABackupOfAnyRestorableVersion(String version) throws Exception {
      PortableBackupImporter.ImportResult result =
          importer().importArchive(importer().readRestorable(h2Backup(version)));

      assertThat(result.after().schemaVersion()).isEqualTo("27");
      // Same rows as the old app's own upgrade to V26, except for what V27 drops.
      Map<String, Object> expected =
          new TreeMap<>(archive.read(h2Backup("26")).manifest().integrityManifest().rowHashes());
      expected.remove("ACTIVITY_REPORTING_PROFILE_ASSIGNMENTS");
      expected.remove("EMAIL_KEYWORD_PROPERTY_HISTORY");
      Map<String, Object> restored = new TreeMap<>(result.after().rowHashes());
      assertThat(restored.keySet()).isEqualTo(expected.keySet());
      expected.remove("INBOX_ITEMS");
      restored.remove("INBOX_ITEMS");
      assertThat(restored).isEqualTo(expected);
      assertThat(capture().rowHashes()).isEqualTo(result.after().rowHashes());
      // The restored tables keep their constraints: the backup already has this activity.
      assertThatThrownBy(() ->
              execute(
                  """
                  INSERT INTO financial_activities (name, activity_type, tax_treatment, owner_id)
                  VALUES (N'Elm rental', N'OTHER', N'NONE', 1)
                  """))
          .isInstanceOf(SQLException.class);
    }

    @Test
    void leavesTheMigrationHistoryAlone() throws Exception {
      long before = single("SELECT COUNT(*) FROM flyway_schema_history");

      importer().importArchive(importer().readRestorable(h2Backup("24")));

      assertThat(single("SELECT COUNT(*) FROM flyway_schema_history")).isEqualTo(before);
      database.migrate();
      assertThat(single("SELECT COUNT(*) FROM flyway_schema_history")).isEqualTo(before);
    }

    @Test
    void releasesTheRestoredJobLeases() throws Exception {
      BackgroundWorkControl work = mock(BackgroundWorkControl.class);
      when(control.getIfAvailable()).thenReturn(work);

      importer().importArchive(exported());

      verify(work).releaseLeases();
    }
  }

  @Nested
  @Tag("sqlserver")
  class Refusals extends OnSqlServer {

    private void assertUnchangedAfter(
        PortableBackupArchive.Contents backup, Class<? extends Exception> type, String message)
        throws Exception {
      MigrationIntegrityManifest before = capture();

      assertThatThrownBy(() -> importer().importArchive(backup))
          .isInstanceOf(type)
          .hasMessageContaining(message);

      MigrationIntegrityManifest after = capture();
      assertThat(after.tableColumns()).isEqualTo(before.tableColumns());
      assertThat(after.rowHashes()).isEqualTo(before.rowHashes());
      verify(control, never()).getIfAvailable();
    }

    private void assertRefused(PortableBackupArchive.Contents backup, String message)
        throws Exception {
      assertUnchangedAfter(backup, MigrationIntegrityException.class, message);
    }

    private PortableBackupArchive.Contents altered(
        PortableBackupArchive.Contents contents,
        Consumer<Map<String, List<Map<String, Object>>>> change) {
      Map<String, List<Map<String, Object>>> copy = new TreeMap<>();
      contents
          .rows()
          .forEach((table, rows) -> {
            List<Map<String, Object>> copied = new ArrayList<>();
            rows.forEach(row -> copied.add(new HashMap<>(row)));
            copy.put(table, copied);
          });
      change.accept(copy);
      return new PortableBackupArchive.Contents(contents.manifest(), copy);
    }

    private PortableBackupArchive.Contents withColumns(List<String> columns) throws Exception {
      PortableBackupArchive.Contents contents = exported();
      MigrationIntegrityManifest sealed = contents.manifest().integrityManifest();
      SortedMap<String, List<String>> tableColumns = new TreeMap<>(sealed.tableColumns());
      if (columns == null) {
        tableColumns.remove(LEDGER);
      } else {
        tableColumns.put(LEDGER, columns);
      }
      return with(
          contents,
          sealed.schemaVersion(),
          reseal(sealed, sealed.schemaVersion(), tableColumns, sealed.financialAggregates()));
    }

    @Test
    void refusesADifferentTableSet() throws Exception {
      assertRefused(
          altered(exported(), rows -> rows.remove(LEDGER)),
          "do not match the tables of its schema version");
    }

    @Test
    void refusesATableMissingFromTheColumnManifest() throws Exception {
      assertRefused(withColumns(null), "Backup columns for FINANCIAL_TRANSACTIONS null");
    }

    @Test
    void refusesDifferentColumns() throws Exception {
      assertRefused(
          withColumns(List.of("ID:INTEGER")),
          "Backup columns for FINANCIAL_TRANSACTIONS [ID:INTEGER]");
    }

    @Test
    void refusesARowWithDifferentColumns() throws Exception {
      assertRefused(
          altered(exported(), rows -> rows.get(LEDGER).getFirst().put("extra", 1)),
          "Backup row for FINANCIAL_TRANSACTIONS has columns");
    }

    @Test
    void refusesRowsThatDoNotMatchTheSealedManifest() throws Exception {
      assertRefused(
          altered(exported(), rows -> rows.get(LEDGER).getFirst().put("description", "tampered")),
          "Imported rows for FINANCIAL_TRANSACTIONS differ");
    }

    @Test
    void refusesRowsTheDatabaseRejects() throws Exception {
      assertUnchangedAfter(
          altered(exported(), rows -> rows.get(LEDGER).getLast().put("activity_id", 999_999)),
          SQLException.class,
          "FOREIGN KEY");
    }

    @Test
    void refusesDifferentFinancialTotals() throws Exception {
      PortableBackupArchive.Contents contents = exported();
      MigrationIntegrityManifest sealed = contents.manifest().integrityManifest();
      FinancialAggregate first = sealed.financialAggregates().getFirst();
      FinancialAggregate withoutTotal =
          new FinancialAggregate(
              first.table(),
              first.direction(),
              first.year(),
              first.activityId(),
              first.categoryId(),
              first.rowCount(),
              null);

      assertRefused(
          with(
              contents,
              sealed.schemaVersion(),
              reseal(sealed, sealed.schemaVersion(), sealed.tableColumns(), List.of(withoutTotal))),
          "Imported financial totals differ");
    }

    @Test
    void refusesAnUpgradeThatDoesNotReconcile() throws Exception {
      PortableBackupArchive.Contents backup = importer().readRestorable(h2Backup("24"));
      verifier = spy(verifier);
      doThrow(new MigrationIntegrityException("rows were lost"))
          .when(verifier)
          .reconcile(any(), any());

      assertRefused(backup, "rows were lost");
    }

    @Test
    void refusesWhenTheResultWouldNotFitThisVersionOfBookie() throws Exception {
      PortableBackupArchive.Contents backup = exported();
      execute("ALTER TABLE household_members ADD nickname NVARCHAR(20) NULL");

      assertRefused(backup, "do not match the tables this version of Bookie uses");
    }

    @Test
    void undoesAFailedUpgradeScript() throws Exception {
      PortableBackupArchive.Contents backup = importer().readRestorable(h2Backup("25"));
      SchemaMigrations failing = spy(migrations);
      doThrow(new SQLException("precheck"))
          .when(failing)
          .apply(any(), any(), eq(migrations.latest()));
      PortableBackupImporter importer =
          new PortableBackupImporter(dataSource, verifier, archive, failing, control, "test");
      MigrationIntegrityManifest before = capture();

      assertThatThrownBy(() -> importer.importArchive(backup)).hasMessage("precheck");

      assertThat(capture().rowHashes()).isEqualTo(before.rowHashes());
    }

    @Test
    void reportsAnErrorInALaterStatementOfAScript() throws Exception {
      try (Connection connection = dataSource.getConnection()) {
        SchemaMigrations broken = new SchemaMigrations("classpath:fixtures/migrations/V*.sql");

        assertThatThrownBy(
                () -> broken.apply(connection, MigrationVersion.EMPTY, MigrationVersion.LATEST))
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("late failure");
      }
    }
  }

  @Nested
  class Bind {

    private final PreparedStatement statement = mock(PreparedStatement.class);

    private void bind(String family, Object value) throws Exception {
      PortableBackupImporter.bind(
          statement,
          1,
          new SqlServerOperations.ColumnMetadata("C", family, Types.VARCHAR, false, false),
          value);
    }

    @Test
    void bindsNullWithTheColumnType() throws Exception {
      bind("STRING", null);

      verify(statement).setNull(1, Types.VARCHAR);
    }

    @Test
    void bindsEachFamilyFromItsPortableForm() throws Exception {
      bind("INTEGER", 7);
      bind("DECIMAL", "12.50");
      bind("BOOLEAN", true);
      bind("FLOAT", 1.5);
      bind("BINARY", "AQI=");
      bind("DATE", "2026-01-02");
      bind("TIME", "03:04:05");
      bind("TIMESTAMP", "2026-01-02T03:04:05");
      bind("TIMESTAMP_TZ", "2026-01-02T03:04:05-07:00");
      bind("UUID", "abc");

      verify(statement).setLong(1, 7L);
      verify(statement).setBigDecimal(1, new BigDecimal("12.50"));
      verify(statement).setBoolean(1, true);
      verify(statement).setDouble(1, 1.5);
      verify(statement).setBytes(1, new byte[] {1, 2});
      verify(statement).setObject(1, LocalDate.of(2026, 1, 2));
      verify(statement).setObject(1, LocalTime.of(3, 4, 5));
      verify(statement).setObject(1, LocalDateTime.of(2026, 1, 2, 3, 4, 5));
      verify(statement)
          .setObject(1, OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.ofHours(-7)));
      verify(statement).setString(1, "abc");
    }
  }
}
