package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableSnapshot;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
public class MigrationIntegrityVerifier {

  public static final String UNVERSIONED = "unversioned";

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();
  private final MigrationSnapshotReader snapshotReader = new MigrationSnapshotReader();
  private final MigrationDatabaseChecks databaseChecks = new MigrationDatabaseChecks();
  private final MigrationReconciler reconciler = new MigrationReconciler(codec);

  /** Captures every Bookie table, which is what a portable backup carries. */
  public MigrationIntegrityManifest capture(Connection connection, String applicationVersion) {
    try {
      List<TableDefinition> tables = snapshotReader.discoverTables(connection);
      SortedMap<String, List<String>> rowHashes = new TreeMap<>();
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> preservedColumnHashes =
          new TreeMap<>();
      SortedMap<String, Long> tableCounts = new TreeMap<>();
      SortedMap<String, List<String>> tableColumns = new TreeMap<>();
      SortedMap<String, List<String>> tableIdentityColumns = new TreeMap<>();
      SortedMap<String, Long> referenceCounts = new TreeMap<>();
      for (TableDefinition table : tables) {
        TableSnapshot snapshot = snapshotReader.hashRows(connection, table);
        rowHashes.put(table.name(), snapshot.rowHashes());
        preservedColumnHashes.put(table.name(), snapshot.preservedColumnHashes());
        tableCounts.put(table.name(), (long) snapshot.rowHashes().size());
        tableColumns.put(
            table.name(),
            table.columns().stream().map(column -> column.name() + ":" + column.type()).toList());
        tableIdentityColumns.put(table.name(), table.identityColumns());
        referenceCounts.putAll(snapshotReader.referenceCounts(connection, table));
      }
      List<ConstraintCheck> uniquenessChecks = databaseChecks.uniquenessChecks(connection, tables);
      List<ConstraintCheck> orphanChecks = databaseChecks.orphanChecks(connection, tables);
      List<FinancialAggregate> financialAggregates =
          databaseChecks.financialAggregates(connection, tables);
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
              canonicalDatabaseHash,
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

  public void reconcile(MigrationIntegrityManifest before, MigrationIntegrityManifest after) {
    reconciler.reconcile(before, after);
  }

  /** The latest successfully applied Flyway version, or {@value #UNVERSIONED}. */
  public String currentSchemaVersion(Connection connection) throws SQLException {
    return snapshotReader.currentSchemaVersion(connection);
  }

  /** The canonical text of one column value, read through the getter for its type family. */
  static String canonicalValue(ResultSet rows, int index, String family) throws SQLException {
    return MigrationSnapshotReader.canonicalValue(rows, index, family);
  }
}
