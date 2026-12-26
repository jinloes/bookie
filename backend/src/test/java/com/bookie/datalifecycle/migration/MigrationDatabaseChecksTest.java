package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.ColumnDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MigrationDatabaseChecksTest {

  private final MigrationDatabaseChecks checks = new MigrationDatabaseChecks();
  private final MigrationSnapshotReader reader = new MigrationSnapshotReader();

  @Nested
  class UniquenessChecks {

    @Test
    void evaluatesUniqueIndexesDeduplicatesSameColumnsAndSkipsNullMetadataEntries()
        throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute(
            """
            CREATE TABLE properties (
              id BIGINT PRIMARY KEY,
              code VARCHAR(32),
              CONSTRAINT uk_properties_code UNIQUE (code)
            )
            """);
        statement.execute("INSERT INTO properties VALUES (1, 'A'), (2, 'B')");

        List<TableDefinition> tables = reader.discoverTables(connection);
        List<ConstraintCheck> result = checks.uniquenessChecks(connection, tables);

        assertThat(result)
            .contains(
                new ConstraintCheck("PROPERTIES.UNIQUE(CODE)", 0L),
                new ConstraintCheck("PROPERTIES.UNIQUE(ID)", 0L));
      }
    }

    @Test
    void skipsNullIndexOrNullColumnRowsAndDuplicateColumnDefinitionsFromMetadata()
        throws Exception {
      Connection real = openDatabase();
      try (real;
          Statement statement = real.createStatement()) {
        statement.execute("CREATE TABLE items (id BIGINT, code VARCHAR(32))");
        statement.execute("INSERT INTO items VALUES (1, 'DUP'), (2, 'DUP')");

        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        ResultSet indexRows = mock(ResultSet.class);
        when(connection.getMetaData()).thenReturn(metadata);
        when(connection.createStatement()).thenAnswer(inv -> real.createStatement());
        when(metadata.getIndexInfo(null, "dbo", "items", true, false)).thenReturn(indexRows);
        when(indexRows.next()).thenReturn(true, true, true, true, false);
        when(indexRows.getString("INDEX_NAME")).thenReturn(null, "IDX_NULL_COL", "IDX_1", "IDX_2");
        when(indexRows.getString("COLUMN_NAME")).thenReturn("CODE", null, "CODE", "CODE");
        when(indexRows.getShort("ORDINAL_POSITION")).thenReturn((short) 1);

        TableDefinition table =
            new TableDefinition(
                "ITEMS", List.of(new ColumnDefinition("CODE", "STRING", 1)), List.of("CODE"));
        List<ConstraintCheck> result = checks.uniquenessChecks(connection, List.of(table));

        assertThat(result).containsExactly(new ConstraintCheck("ITEMS.UNIQUE(CODE)", 1L));
      }
    }
  }

  @Nested
  class OrphanChecks {

    @Test
    void detectsOrphansSkipsUnknownParentsBlankConstraintNamesAndDuplicateForeignKeys()
        throws Exception {
      Connection real = openDatabase();
      try (real;
          Statement statement = real.createStatement()) {
        statement.execute("CREATE TABLE parents (id BIGINT PRIMARY KEY)");
        statement.execute("CREATE TABLE children (id BIGINT PRIMARY KEY, parent_id BIGINT)");
        statement.execute("INSERT INTO parents VALUES (1)");
        statement.execute("INSERT INTO children VALUES (10, 1), (11, 99)");

        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        ResultSet fkRows = mock(ResultSet.class);
        when(connection.getMetaData()).thenReturn(metadata);
        when(connection.createStatement()).thenAnswer(inv -> real.createStatement());

        ResultSet emptyFkRows = mock(ResultSet.class);
        when(emptyFkRows.next()).thenReturn(false);
        when(metadata.getImportedKeys(null, "dbo", "parents")).thenReturn(emptyFkRows);
        when(metadata.getImportedKeys(null, "dbo", "children")).thenReturn(fkRows);

        when(fkRows.next()).thenReturn(true, true, true, false);
        when(fkRows.getString("PKTABLE_NAME")).thenReturn("EXTERNAL_UNKNOWN", "PARENTS", "PARENTS");
        when(fkRows.getString("FK_NAME")).thenReturn("FK_EXT", "", "FK_DUP");
        when(fkRows.getString("FKCOLUMN_NAME")).thenReturn("PARENT_ID", "PARENT_ID", "PARENT_ID");
        when(fkRows.getString("PKCOLUMN_NAME")).thenReturn("ID", "ID", "ID");
        when(fkRows.getShort("KEY_SEQ")).thenReturn((short) 1);

        TableDefinition parents =
            new TableDefinition(
                "PARENTS", List.of(new ColumnDefinition("ID", "INTEGER", 1)), List.of("ID"));
        TableDefinition children =
            new TableDefinition(
                "CHILDREN",
                List.of(
                    new ColumnDefinition("ID", "INTEGER", 1),
                    new ColumnDefinition("PARENT_ID", "INTEGER", 2)),
                List.of("ID"));

        List<ConstraintCheck> result = checks.orphanChecks(connection, List.of(parents, children));

        assertThat(result)
            .containsExactly(new ConstraintCheck("CHILDREN.FK(PARENT_ID)->PARENTS", 1L));
      }
    }
  }

  @Nested
  class FinancialAggregates {

    @Test
    void totalsUndeletedTransactionsByDirectionYearActivityAndCategory() throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute(
            """
            CREATE TABLE financial_transactions (
              id BIGINT PRIMARY KEY,
              direction VARCHAR(16) NOT NULL,
              transaction_date DATE NOT NULL,
              amount DECIMAL(10, 2) NOT NULL,
              activity_id BIGINT NOT NULL,
              neutral_category_id BIGINT NOT NULL,
              deleted_at TIMESTAMP
            )
            """);
        statement.execute(
            """
            INSERT INTO financial_transactions VALUES
              (1, 'INCOME', DATE '2026-04-01', 10.00, 7, 51, NULL),
              (2, 'EXPENSE', DATE '2026-04-01', 25.00, 7, 50, NULL),
              (3, 'EXPENSE', DATE '2026-05-01', 5.00, 7, 50, NULL),
              (4, 'EXPENSE', DATE '2025-04-01', 1.00, 7, 50, NULL),
              (5, 'EXPENSE', DATE '2026-04-02', 99.00, 7, 50, TIMESTAMP '2026-04-03 00:00:00')
            """);

        assertThat(checks.financialAggregates(connection, reader.discoverTables(connection)))
            .containsExactly(
                total("EXPENSE", 2025, 50, 1, "1.00"),
                total("EXPENSE", 2026, 50, 2, "30.00"),
                total("INCOME", 2026, 51, 1, "10.00"));
      }
    }

    @Test
    void isEmptyWithoutALedgerTable() throws Exception {
      try (Connection connection = openDatabase()) {
        assertThat(checks.financialAggregates(connection, List.of())).isEmpty();
      }
    }

    private static FinancialAggregate total(
        String direction, int year, long category, long rows, String amount) {
      return new FinancialAggregate(
          "FINANCIAL_TRANSACTIONS", direction, year, 7L, category, rows, new BigDecimal(amount));
    }
  }

  @Nested
  class QueryLong {

    @Test
    void returnsScalarCountFromQuery() throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute("CREATE TABLE empty_nums (n BIGINT)");
        assertThat(MigrationDatabaseChecks.queryLong(connection, "SELECT COUNT(*) FROM empty_nums"))
            .isZero();
      }
    }
  }

  // In-memory H2 with SQL Server's schema name and lower-case identifiers.
  private static Connection openDatabase() throws SQLException {
    String name = UUID.randomUUID().toString().replace("-", "");
    return DriverManager.getConnection(
        "jdbc:h2:mem:"
            + name
            + ";DATABASE_TO_LOWER=TRUE;INIT=CREATE SCHEMA IF NOT EXISTS dbo\\;SET SCHEMA dbo",
        "sa",
        "");
  }
}
