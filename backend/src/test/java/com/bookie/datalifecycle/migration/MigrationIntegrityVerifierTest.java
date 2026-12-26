package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MigrationIntegrityVerifierTest {

  private final MigrationIntegrityVerifier verifier = new MigrationIntegrityVerifier();
  private Connection connection;

  // In-memory H2 with SQL Server's schema name and lower-case identifiers.
  @BeforeEach
  void setUp() throws Exception {
    connection =
        DriverManager.getConnection(
            "jdbc:h2:mem:"
                + UUID.randomUUID().toString().replace("-", "")
                + ";DATABASE_TO_LOWER=TRUE;INIT=CREATE SCHEMA IF NOT EXISTS dbo\\;SET SCHEMA dbo",
            "sa",
            "");
    execute(
        """
        CREATE TABLE financial_activities (id BIGINT PRIMARY KEY, name VARCHAR(50) UNIQUE);
        CREATE TABLE financial_transactions (
            id BIGINT PRIMARY KEY,
            amount DECIMAL(10, 2) NOT NULL,
            direction VARCHAR(10) NOT NULL,
            transaction_date DATE NOT NULL,
            activity_id BIGINT NOT NULL REFERENCES financial_activities (id),
            neutral_category_id BIGINT NOT NULL,
            source_id VARCHAR(20),
            deleted_at TIMESTAMP
        );
        INSERT INTO financial_activities VALUES (1, 'Rental');
        INSERT INTO financial_transactions VALUES
            (1, 100.00, 'INCOME', DATE '2026-01-02', 1, 5, 'income-source', NULL),
            (2, 25.00, 'EXPENSE', DATE '2026-01-03', 1, 6, NULL, NULL)
        """);
  }

  @AfterEach
  void tearDown() throws Exception {
    connection.close();
  }

  private void execute(String sql) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private MigrationIntegrityManifest capture() {
    return verifier.capture(connection, "test");
  }

  @Nested
  class Capture {

    @Test
    void recordsCountsTotalsReferencesConstraintsAndRowHashes() {
      MigrationIntegrityManifest manifest = capture();

      assertThat(manifest.schemaVersion()).isEqualTo(MigrationIntegrityVerifier.UNVERSIONED);
      assertThat(manifest.applicationVersion()).isEqualTo("test");
      assertThat(manifest.tableCounts())
          .containsOnly(
              Map.entry("FINANCIAL_ACTIVITIES", 1L), Map.entry("FINANCIAL_TRANSACTIONS", 2L));
      assertThat(manifest.referenceCounts()).containsEntry("FINANCIAL_TRANSACTIONS.SOURCE_ID", 1L);
      assertThat(manifest.financialAggregates())
          .extracting(MigrationIntegrityManifest.FinancialAggregate::direction)
          .containsExactly("EXPENSE", "INCOME");
      assertThat(manifest.uniquenessChecks())
          .extracting(MigrationIntegrityManifest.ConstraintCheck::name)
          .contains("FINANCIAL_ACTIVITIES.UNIQUE(NAME)");
      assertThat(manifest.orphanChecks())
          .containsExactly(
              new MigrationIntegrityManifest.ConstraintCheck(
                  "FINANCIAL_TRANSACTIONS.FK(ACTIVITY_ID)->FINANCIAL_ACTIVITIES", 0));
      assertThat(manifest.rowHashes().get("FINANCIAL_TRANSACTIONS")).hasSize(2);
      assertThat(manifest.tableIdentityColumns())
          .containsEntry("FINANCIAL_TRANSACTIONS", List.of("ID"));
      assertThat(manifest).isEqualTo(capture());
    }

    @Test
    void recordsAMissingApplicationVersionAsUnknown() {
      assertThat(verifier.capture(connection, " ").applicationVersion()).isEqualTo("unknown");
    }

    @Test
    void wrapsADatabaseError() throws Exception {
      Connection broken = mock(Connection.class);
      when(broken.getMetaData()).thenThrow(new SQLException("offline"));

      assertThatThrownBy(() -> verifier.capture(broken, "test"))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasRootCauseMessage("offline");
    }
  }

  @Nested
  class Reconcile {

    @Test
    void allowsNewTablesAndColumns() throws Exception {
      execute("CREATE TABLE tags (label VARCHAR(30)); INSERT INTO tags VALUES ('keep')");
      MigrationIntegrityManifest before = capture();
      execute(
          """
          CREATE TABLE additive_table (id BIGINT PRIMARY KEY);
          INSERT INTO additive_table VALUES (1);
          ALTER TABLE tags ADD COLUMN context VARCHAR(20);
          ALTER TABLE financial_transactions ADD COLUMN marker VARCHAR(20) DEFAULT 'x' NOT NULL
          """);

      verifier.reconcile(before, capture());
    }

    @Test
    void rejectsAChangedAmount() throws Exception {
      MigrationIntegrityManifest before = capture();
      execute("UPDATE financial_transactions SET amount = 99.00 WHERE id = 1");

      assertThatThrownBy(() -> verifier.reconcile(before, capture()))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("canonical row hashes changed")
          .hasMessageContaining("financial aggregates changed");
    }

    @Test
    void rejectsAMissingRow() throws Exception {
      MigrationIntegrityManifest before = capture();
      execute("DELETE FROM financial_transactions WHERE id = 2");

      assertThatThrownBy(() -> verifier.reconcile(before, capture()))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("FINANCIAL_TRANSACTIONS count changed from 2 to 1");
    }

    @Test
    void rejectsARowWhoseParentIsMissing() throws Exception {
      MigrationIntegrityManifest before = capture();
      execute("SET REFERENTIAL_INTEGRITY FALSE; DELETE FROM financial_activities");

      assertThatThrownBy(() -> verifier.reconcile(before, capture()))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("orphan check");
    }
  }
}
