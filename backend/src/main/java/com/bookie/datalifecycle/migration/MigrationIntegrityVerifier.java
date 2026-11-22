package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableSnapshot;
import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
public class MigrationIntegrityVerifier {

  public static final String UNVERSIONED = "unversioned";
  static final Set<String> RETIRED_TABLES = MigrationReconciler.RETIRED_TABLES;

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();
  private final MigrationSnapshotReader snapshotReader = new MigrationSnapshotReader();
  private final MigrationDatabaseChecks databaseChecks = new MigrationDatabaseChecks();
  private final MigrationReconciler reconciler = new MigrationReconciler(codec);

  public MigrationIntegrityManifest capture(
      DataSource dataSource, String applicationVersion, String sourceDatabaseHash) {
    try (Connection connection = dataSource.getConnection()) {
      return capture(connection, applicationVersion, sourceDatabaseHash);
    } catch (SQLException e) {
      throw new MigrationIntegrityException("Could not capture migration integrity manifest", e);
    }
  }

  /**
   * Captures every Bookie table plus JobRunr's tables, as a restored H2 file must preserve both.
   */
  public MigrationIntegrityManifest capture(
      Connection connection, String applicationVersion, String sourceDatabaseHash) {
    return capture(connection, applicationVersion, sourceDatabaseHash, true);
  }

  /**
   * Captures only the Bookie tables, which is what a portable backup carries; JobRunr recreates its
   * own tables on each database vendor.
   */
  public MigrationIntegrityManifest captureBookieTables(
      Connection connection, String applicationVersion, String sourceDatabaseHash) {
    return capture(connection, applicationVersion, sourceDatabaseHash, false);
  }

  private MigrationIntegrityManifest capture(
      Connection connection,
      String applicationVersion,
      String sourceDatabaseHash,
      boolean includeEngineTables) {
    try {
      // A caller-owned transaction (a snapshot export or an import's post-check) must not be
      // switched to read-only mid-flight.
      if (connection.getAutoCommit()) {
        connection.setReadOnly(true);
      }
      DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
      List<TableDefinition> tables =
          snapshotReader.discoverTables(connection, vendor, includeEngineTables);
      SortedMap<String, List<String>> rowHashes = new TreeMap<>();
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> preservedColumnHashes =
          new TreeMap<>();
      SortedMap<String, Long> tableCounts = new TreeMap<>();
      SortedMap<String, List<String>> tableColumns = new TreeMap<>();
      SortedMap<String, List<String>> tableIdentityColumns = new TreeMap<>();
      SortedMap<String, Long> referenceCounts = new TreeMap<>();
      for (TableDefinition table : tables) {
        TableSnapshot snapshot = snapshotReader.hashRows(connection, vendor, table);
        rowHashes.put(table.name(), snapshot.rowHashes());
        preservedColumnHashes.put(table.name(), snapshot.preservedColumnHashes());
        tableCounts.put(table.name(), (long) snapshot.rowHashes().size());
        tableColumns.put(
            table.name(),
            table.columns().stream().map(column -> column.name() + ":" + column.type()).toList());
        tableIdentityColumns.put(table.name(), table.identityColumns());
        referenceCounts.putAll(snapshotReader.referenceCounts(connection, vendor, table));
      }
      List<ConstraintCheck> uniquenessChecks =
          databaseChecks.uniquenessChecks(connection, vendor, tables);
      List<ConstraintCheck> orphanChecks = databaseChecks.orphanChecks(connection, vendor, tables);
      List<FinancialAggregate> financialAggregates =
          databaseChecks.financialAggregates(connection, vendor, tables);
      String canonicalDatabaseHash =
          MigrationIntegrityManifestCodec.sha256(
              rowHashes.entrySet().stream()
                  .map(entry -> entry.getKey() + ":" + String.join(",", entry.getValue()))
                  .collect(Collectors.joining("\n")));
      MigrationIntegrityManifest manifest =
          new MigrationIntegrityManifest(
              MigrationIntegrityManifest.CURRENT_VERSION,
              currentSchemaVersion(connection),
              StringUtils.defaultIfBlank(applicationVersion, "unknown"),
              StringUtils.defaultIfBlank(sourceDatabaseHash, canonicalDatabaseHash),
              tableCounts,
              tableColumns,
              tableIdentityColumns,
              financialAggregates,
              referenceCounts,
              uniquenessChecks,
              orphanChecks,
              rowHashes,
              preservedColumnHashes,
              "");
      return codec.seal(manifest);
    } catch (SQLException e) {
      throw new MigrationIntegrityException("Could not capture migration integrity manifest", e);
    }
  }

  public void assertHealthy(MigrationIntegrityManifest manifest) {
    reconciler.assertHealthy(manifest);
  }

  public void reconcile(MigrationIntegrityManifest before, MigrationIntegrityManifest after) {
    reconciler.reconcile(before, after);
  }

  public void assertFinancialParity(
      MigrationIntegrityManifest manifest,
      Collection<String> sourceTables,
      Collection<String> targetTables) {
    reconciler.assertFinancialParity(manifest, sourceTables, targetTables);
  }

  /** The latest successfully applied Flyway version, or {@value #UNVERSIONED}. */
  public String currentSchemaVersion(Connection connection) throws SQLException {
    return snapshotReader.currentSchemaVersion(connection);
  }

  /**
   * The vendor-neutral text of one column value, read through the getter for its type family so H2
   * and SQL Server rows with equal values hash identically.
   */
  static String canonicalValue(ResultSet rows, int index, String family) throws SQLException {
    return MigrationSnapshotReader.canonicalValue(rows, index, family);
  }
}
