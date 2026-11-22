package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.ColumnDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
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

        DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
        List<TableDefinition> tables = reader.discoverTables(connection, vendor, false);
        List<ConstraintCheck> result = checks.uniquenessChecks(connection, vendor, tables);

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
        when(metadata.getIndexInfo(null, "PUBLIC", "ITEMS", true, false)).thenReturn(indexRows);
        when(indexRows.next()).thenReturn(true, true, true, true, false);
        when(indexRows.getString("INDEX_NAME")).thenReturn(null, "IDX_NULL_COL", "IDX_1", "IDX_2");
        when(indexRows.getString("COLUMN_NAME")).thenReturn("CODE", null, "CODE", "CODE");
        when(indexRows.getShort("ORDINAL_POSITION")).thenReturn((short) 1);

        TableDefinition table =
            new TableDefinition(
                "ITEMS", List.of(new ColumnDefinition("CODE", "STRING", 1)), List.of("CODE"));
        List<ConstraintCheck> result =
            checks.uniquenessChecks(connection, DatabaseVendorOperations.of(real), List.of(table));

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
        when(metadata.getImportedKeys(null, "PUBLIC", "PARENTS")).thenReturn(emptyFkRows);
        when(metadata.getImportedKeys(null, "PUBLIC", "CHILDREN")).thenReturn(fkRows);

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

        List<ConstraintCheck> result =
            checks.orphanChecks(
                connection, DatabaseVendorOperations.of(real), List.of(parents, children));

        assertThat(result)
            .containsExactly(new ConstraintCheck("CHILDREN.FK(PARENT_ID)->PARENTS", 1L));
      }
    }
  }

  @Nested
  class FinancialAggregates {

    @Test
    void aggregatesUnifiedLegacyMappedUnmappedAndSoftDeletedTablesWhileSkippingNonFinancialOnes()
        throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute("CREATE TABLE no_amount (id BIGINT PRIMARY KEY, date DATE)");
        statement.execute("CREATE TABLE no_date (id BIGINT PRIMARY KEY, amount DECIMAL(10, 2))");
        statement.execute(
            "CREATE TABLE unknown_direction (id BIGINT PRIMARY KEY, amount DECIMAL(10, 2), date DATE)");
        statement.execute(
            """
            CREATE TABLE legacy_category_map (
              legacy_category_id BIGINT PRIMARY KEY,
              neutral_category_id BIGINT NOT NULL
            )
            """);
        statement.execute(
            """
            CREATE TABLE incomes (
              id BIGINT PRIMARY KEY,
              amount DECIMAL(10, 2) NOT NULL,
              date DATE NOT NULL,
              category_id BIGINT
            )
            """);
        statement.execute(
            """
            CREATE TABLE pending_expenses (
              id BIGINT PRIMARY KEY,
              amount DECIMAL(10, 2) NOT NULL,
              date DATE NOT NULL,
              activity_id BIGINT,
              category_id BIGINT
            )
            """);
        statement.execute(
            """
            CREATE TABLE financial_transactions (
              id BIGINT PRIMARY KEY,
              direction VARCHAR(16) NOT NULL,
              transaction_date DATE NOT NULL,
              amount DECIMAL(10, 2) NOT NULL,
              activity_id BIGINT,
              neutral_category_id BIGINT,
              deleted_at TIMESTAMP
            )
            """);
        statement.execute(
            """
            CREATE TABLE uncategorized_income (
              id BIGINT PRIMARY KEY,
              amount DECIMAL(10, 2) NOT NULL,
              date DATE NOT NULL
            )
            """);

        statement.execute("INSERT INTO legacy_category_map VALUES (5, 50)");
        statement.execute("INSERT INTO incomes VALUES (1, 100.00, DATE '2026-02-01', 5)");
        statement.execute(
            "INSERT INTO pending_expenses VALUES (1, 40.00, DATE '2026-03-01', NULL, 9)");
        statement.execute(
            """
            INSERT INTO financial_transactions VALUES
              (1, 'EXPENSE', DATE '2026-04-01', 25.00, 7, 50, NULL),
              (2, 'EXPENSE', DATE '2026-04-02', 99.00, 7, 50, TIMESTAMP '2026-04-03 00:00:00')
            """);
        statement.execute("INSERT INTO uncategorized_income VALUES (1, 10.00, DATE '2026-05-01')");

        DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
        List<TableDefinition> tables = reader.discoverTables(connection, vendor, false);
        List<FinancialAggregate> mappedResult =
            checks.financialAggregates(connection, vendor, tables);

        assertThat(mappedResult)
            .containsExactly(
                new FinancialAggregate(
                    "FINANCIAL_TRANSACTIONS",
                    "EXPENSE",
                    2026,
                    7L,
                    50L,
                    1L,
                    new BigDecimal("25.00")),
                new FinancialAggregate(
                    "INCOMES", "INCOME", 2026, null, 50L, 1L, new BigDecimal("100.00")),
                new FinancialAggregate(
                    "PENDING_EXPENSES", "EXPENSE", 2026, null, 9L, 1L, new BigDecimal("40.00")),
                new FinancialAggregate(
                    "UNCATEGORIZED_INCOME",
                    "INCOME",
                    2026,
                    null,
                    null,
                    1L,
                    new BigDecimal("10.00")));

        // Without LEGACY_CATEGORY_MAP in the table list, INCOMES falls back to direct CATEGORY_ID
        List<TableDefinition> withoutLegacyMap =
            tables.stream().filter(t -> !t.name().equals("LEGACY_CATEGORY_MAP")).toList();
        List<FinancialAggregate> unmappedResult =
            checks.financialAggregates(connection, vendor, withoutLegacyMap);
        assertThat(unmappedResult)
            .contains(
                new FinancialAggregate(
                    "INCOMES", "INCOME", 2026, null, 5L, 1L, new BigDecimal("100.00")));
      }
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

  private static Connection openDatabase() throws SQLException {
    String url = "jdbc:h2:mem:db_checks_" + UUID.randomUUID().toString().replace("-", "");
    return DriverManager.getConnection(url, "sa", "");
  }
}
