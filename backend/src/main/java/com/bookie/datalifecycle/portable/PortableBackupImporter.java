package com.bookie.datalifecycle.portable;

import com.bookie.datalifecycle.migration.MigrationIntegrityException;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest;
import com.bookie.datalifecycle.migration.MigrationIntegrityVerifier;
import com.bookie.datalifecycle.portable.SqlServerOperations.ColumnMetadata;
import com.bookie.datalifecycle.portable.SqlServerOperations.TableMetadata;
import com.bookie.util.BackgroundWorkControl;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Replaces the whole database with a verified portable archive, in one transaction. The tables are
 * rebuilt at the archive's schema version, filled and checked against the archive's sealed
 * integrity manifest, then upgraded to the current version. SQL Server rolls back DDL, so any
 * failure leaves the database exactly as it was.
 */
@Slf4j
@Component
public class PortableBackupImporter {

  private static final int BATCH_SIZE = 500;

  private final DataSource dataSource;
  private final MigrationIntegrityVerifier verifier;
  private final PortableBackupArchive archive;
  private final SchemaMigrations migrations;
  private final ObjectProvider<BackgroundWorkControl> workControl;
  private final String applicationVersion;

  public PortableBackupImporter(
      DataSource dataSource,
      MigrationIntegrityVerifier verifier,
      PortableBackupArchive archive,
      SchemaMigrations migrations,
      ObjectProvider<BackgroundWorkControl> workControl,
      @Value("${bookie.application-version:dev}") String applicationVersion) {
    this.dataSource = dataSource;
    this.verifier = verifier;
    this.archive = archive;
    this.migrations = migrations;
    this.workControl = workControl;
    this.applicationVersion = applicationVersion;
  }

  /** The archive that was imported and the integrity manifest captured after the import. */
  public record ImportResult(
      PortableBackupArchive.Manifest archiveManifest, MigrationIntegrityManifest after) {}

  /**
   * Reads the archive at {@code source} and checks that this version of Bookie can restore it.
   *
   * @throws IllegalArgumentException with a message for the user when the archive's schema version
   *     is too old or too new
   * @throws MigrationIntegrityException when the archive is damaged or inconsistent
   */
  public PortableBackupArchive.Contents readRestorable(Path source) throws IOException {
    PortableBackupArchive.Contents contents = archive.read(source);
    String version = contents.manifest().flywayVersion();
    if (!Objects.equals(version, contents.manifest().integrityManifest().schemaVersion())) {
      throw new MigrationIntegrityException("Backup archive has conflicting schema versions");
    }
    MigrationVersion archived = archivedVersion(contents);
    if (archived.compareTo(migrations.latest()) > 0) {
      throw new IllegalArgumentException(
          "This backup was made by a newer version of Bookie (database version %s, this one uses %s). Update Bookie, then restore it."
              .formatted(archived, migrations.latest()));
    }
    if (!migrations.contains(archived)) {
      throw new IllegalArgumentException(
          "This backup uses database version %s. Bookie can only restore backups from version %s or later."
              .formatted(archived, migrations.oldest()));
    }
    return contents;
  }

  /**
   * Replaces the database with an archive that {@link #readRestorable} accepted.
   *
   * @throws MigrationIntegrityException when the archive does not match its own schema version or
   *     the restored data does not reconcile; the database is unchanged
   */
  public ImportResult importArchive(PortableBackupArchive.Contents contents) throws SQLException {
    ImportResult result;
    try (Connection connection = dataSource.getConnection()) {
      boolean autoCommit = connection.getAutoCommit();
      connection.setAutoCommit(false);
      try {
        result = replaceDatabase(connection, contents);
        connection.commit();
      } catch (SQLException | RuntimeException e) {
        connection.rollback();
        throw e;
      } finally {
        connection.setAutoCommit(autoCommit);
      }
    }
    BackgroundWorkControl control = workControl.getIfAvailable();
    int released = control == null ? 0 : control.releaseLeases();
    log.info(
        "Imported portable backup of schema version {} ({} tables); released {} job leases",
        contents.manifest().flywayVersion(),
        contents.rows().size(),
        released);
    return result;
  }

  private ImportResult replaceDatabase(
      Connection connection, PortableBackupArchive.Contents contents) throws SQLException {
    MigrationIntegrityManifest expected = contents.manifest().integrityManifest();
    MigrationVersion archived = archivedVersion(contents);
    List<TableMetadata> live = SqlServerOperations.bookieTables(connection);
    Map<String, Long> liveIdentities = maxIdentities(connection, live);

    dropTables(connection, live);
    migrations.apply(connection, MigrationVersion.EMPTY, archived);
    List<TableMetadata> rebuilt = SqlServerOperations.bookieTables(connection);
    validateTarget(rebuilt, contents);
    replaceRows(connection, rebuilt, contents);
    MigrationIntegrityManifest after = capture(connection);
    assertExactRows(expected, after);
    assertExactFinancialParity(expected, after);

    if (archived.compareTo(migrations.latest()) < 0) {
      migrations.apply(connection, archived, migrations.latest());
      after = capture(connection);
    }
    verifier.reconcile(expected, after);
    List<TableMetadata> upgraded = SqlServerOperations.bookieTables(connection);
    if (!upgraded.equals(live)) {
      throw new MigrationIntegrityException(
          "The restored tables do not match the tables this version of Bookie uses");
    }
    reseedIdentities(connection, upgraded, liveIdentities);
    return new ImportResult(contents.manifest(), after);
  }

  private static MigrationVersion archivedVersion(PortableBackupArchive.Contents contents) {
    return MigrationVersion.fromVersion(contents.manifest().flywayVersion());
  }

  private MigrationIntegrityManifest capture(Connection connection) {
    return verifier.capture(connection, applicationVersion);
  }

  private static void dropTables(Connection connection, List<TableMetadata> tables)
      throws SQLException {
    try (Statement statement = connection.createStatement()) {
      for (TableMetadata table : tables.reversed()) {
        statement.execute("DROP TABLE " + SqlServerOperations.qualified(table.name()));
      }
    }
  }

  private static void validateTarget(
      List<TableMetadata> tables, PortableBackupArchive.Contents contents) {
    Set<String> targetTables =
        tables.stream().map(TableMetadata::name).collect(Collectors.toCollection(TreeSet::new));
    if (!targetTables.equals(contents.rows().keySet())) {
      throw new MigrationIntegrityException(
          "Backup tables "
              + contents.rows().keySet()
              + " do not match the tables of its schema version "
              + targetTables);
    }
    Map<String, List<String>> archivedColumns =
        contents.manifest().integrityManifest().tableColumns();
    for (TableMetadata table : tables) {
      Set<String> targetColumns =
          table.columns().stream()
              .map(column -> column.name() + ":" + column.family())
              .collect(Collectors.toSet());
      List<String> archived = archivedColumns.get(table.name());
      if (archived == null || !targetColumns.equals(new HashSet<>(archived))) {
        throw new MigrationIntegrityException(
            "Backup columns for "
                + table.name()
                + " "
                + archived
                + " do not match the columns of its schema version "
                + targetColumns);
      }
      Set<String> insertable =
          table.insertableColumns().stream()
              .map(column -> column.name().toLowerCase(Locale.ROOT))
              .collect(Collectors.toSet());
      for (Map<String, Object> row : contents.rows().get(table.name())) {
        if (!row.keySet().equals(insertable)) {
          throw new MigrationIntegrityException(
              "Backup row for " + table.name() + " has columns " + row.keySet());
        }
      }
    }
  }

  // The scripts also insert system rows, which the archive already contains.
  private static void replaceRows(
      Connection connection, List<TableMetadata> tables, PortableBackupArchive.Contents contents)
      throws SQLException {
    try (Statement statement = connection.createStatement()) {
      for (TableMetadata table : tables.reversed()) {
        statement.executeUpdate("DELETE FROM " + SqlServerOperations.qualified(table.name()));
      }
    }
    for (TableMetadata table : tables) {
      insertRows(connection, table, contents.rows().get(table.name()));
    }
  }

  private static Map<String, Long> maxIdentities(Connection connection, List<TableMetadata> tables)
      throws SQLException {
    Map<String, Long> identities = new TreeMap<>();
    for (TableMetadata table : tables) {
      if (table.identityColumn() != null) {
        identities.put(
            table.name(),
            SqlServerOperations.maxIdentity(connection, table.name(), table.identityColumn()));
      }
    }
    return identities;
  }

  // New rows must not reuse the ID of a row that existed before the restore.
  private static void reseedIdentities(
      Connection connection, List<TableMetadata> tables, Map<String, Long> liveIdentities)
      throws SQLException {
    for (Map.Entry<String, Long> restored : maxIdentities(connection, tables).entrySet()) {
      long floor = Math.max(restored.getValue(), liveIdentities.get(restored.getKey()));
      if (floor > 0) {
        SqlServerOperations.reseed(connection, restored.getKey(), floor);
      }
    }
  }

  private static void insertRows(
      Connection connection, TableMetadata table, List<Map<String, Object>> rows)
      throws SQLException {
    if (rows.isEmpty()) {
      return;
    }
    List<ColumnMetadata> columns = table.insertableColumns();
    String sql =
        "INSERT INTO "
            + SqlServerOperations.qualified(table.name())
            + " ("
            + columns.stream()
                .map(ColumnMetadata::name)
                .map(SqlServerOperations::quote)
                .collect(Collectors.joining(", "))
            + ") VALUES ("
            + columns.stream().map(column -> "?").collect(Collectors.joining(", "))
            + ")";
    boolean identityInsert = table.identityColumn() != null;
    if (identityInsert) {
      SqlServerOperations.setIdentityInsert(connection, table.name(), true);
    }
    try (PreparedStatement insert = connection.prepareStatement(sql)) {
      int pending = 0;
      for (Map<String, Object> row : rows) {
        for (int index = 1; index <= columns.size(); index++) {
          ColumnMetadata column = columns.get(index - 1);
          bind(insert, index, column, row.get(column.name().toLowerCase(Locale.ROOT)));
        }
        insert.addBatch();
        if (++pending == BATCH_SIZE) {
          insert.executeBatch();
          pending = 0;
        }
      }
      if (pending > 0) {
        insert.executeBatch();
      }
    } finally {
      // A session setting: left on, it would survive the rollback in the connection pool.
      if (identityInsert) {
        SqlServerOperations.setIdentityInsert(connection, table.name(), false);
      }
    }
  }

  static void bind(PreparedStatement statement, int index, ColumnMetadata column, Object value)
      throws SQLException {
    if (value == null) {
      statement.setNull(index, column.jdbcType());
      return;
    }
    switch (column.family()) {
      case "INTEGER" -> statement.setLong(index, ((Number) value).longValue());
      case "DECIMAL" -> statement.setBigDecimal(index, new BigDecimal(value.toString()));
      case "BOOLEAN" -> statement.setBoolean(index, (Boolean) value);
      case "FLOAT" -> statement.setDouble(index, ((Number) value).doubleValue());
      case "BINARY" -> statement.setBytes(index, Base64.getDecoder().decode(value.toString()));
      case "DATE" -> statement.setObject(index, LocalDate.parse(value.toString()));
      case "TIME" -> statement.setObject(index, LocalTime.parse(value.toString()));
      case "TIMESTAMP" -> statement.setObject(index, LocalDateTime.parse(value.toString()));
      case "TIMESTAMP_TZ" -> statement.setObject(index, OffsetDateTime.parse(value.toString()));
      default -> statement.setString(index, value.toString());
    }
  }

  private static void assertExactRows(
      MigrationIntegrityManifest expected, MigrationIntegrityManifest after) {
    for (Map.Entry<String, List<String>> table : expected.rowHashes().entrySet()) {
      if (!table.getValue().equals(after.rowHashes().get(table.getKey()))) {
        throw new MigrationIntegrityException(
            "Imported rows for " + table.getKey() + " differ from the backup");
      }
    }
  }

  private static void assertExactFinancialParity(
      MigrationIntegrityManifest expected, MigrationIntegrityManifest after) {
    if (!normalized(expected).equals(normalized(after))) {
      throw new MigrationIntegrityException(
          "Imported financial totals differ from the backup: expected="
              + expected.financialAggregates()
              + ", actual="
              + after.financialAggregates());
    }
  }

  private static Map<String, Object> normalized(MigrationIntegrityManifest manifest) {
    Map<String, Object> totals = new TreeMap<>();
    for (MigrationIntegrityManifest.FinancialAggregate aggregate : manifest.financialAggregates()) {
      totals.put(
          String.join(
              "|",
              aggregate.table(),
              String.valueOf(aggregate.direction()),
              String.valueOf(aggregate.year()),
              String.valueOf(aggregate.activityId()),
              String.valueOf(aggregate.categoryId())),
          aggregate.rowCount()
              + "|"
              + Objects.requireNonNullElse(aggregate.amountTotal(), BigDecimal.ZERO)
                  .stripTrailingZeros()
                  .toPlainString());
    }
    return totals;
  }
}
