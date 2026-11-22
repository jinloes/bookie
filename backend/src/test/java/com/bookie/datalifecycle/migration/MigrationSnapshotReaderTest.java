package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableSnapshot;
import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.SortedMap;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MigrationSnapshotReaderTest {

  private final MigrationSnapshotReader reader = new MigrationSnapshotReader();

  @Nested
  class DiscoverTables {

    @Test
    void filtersEngineAndNonBookieTablesAndFallsBackToAllColumnsWithoutPrimaryKey()
        throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute("CREATE TABLE properties (id BIGINT PRIMARY KEY, name VARCHAR(64))");
        statement.execute("CREATE TABLE keyless_notes (note VARCHAR(64), rank INT)");
        statement.execute("CREATE TABLE jobrunr_jobs (id VARCHAR(64) PRIMARY KEY)");
        statement.execute("CREATE TABLE event_publication (id VARCHAR(64) PRIMARY KEY)");

        DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
        List<TableDefinition> bookieOnly = reader.discoverTables(connection, vendor, false);
        List<TableDefinition> withEngine = reader.discoverTables(connection, vendor, true);

        assertThat(bookieOnly)
            .extracting(TableDefinition::name)
            .containsExactly("KEYLESS_NOTES", "PROPERTIES");
        assertThat(withEngine)
            .extracting(TableDefinition::name)
            .containsExactly("JOBRUNR_JOBS", "KEYLESS_NOTES", "PROPERTIES");

        TableDefinition keyless = bookieOnly.get(0);
        assertThat(keyless.identityColumns()).containsExactly("NOTE", "RANK");
        TableDefinition keyed = bookieOnly.get(1);
        assertThat(keyed.identityColumns()).containsExactly("ID");
      }
    }
  }

  @Nested
  class HashRowsAndReferenceCounts {

    @Test
    void hashesDuplicateIdentitiesAndCountsReferenceAttachmentAndImportTables() throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute(
            """
            CREATE TABLE ledger_receipt_attachments (
              source_id VARCHAR(64),
              receipt_one_drive_id VARCHAR(64),
              receipt_file_name VARCHAR(64)
            )
            """);
        statement.execute("CREATE TABLE ledger_import_references (id BIGINT PRIMARY KEY)");
        statement.execute("CREATE TABLE properties (id BIGINT PRIMARY KEY, name VARCHAR(64))");
        statement.execute(
            """
            INSERT INTO ledger_receipt_attachments (source_id, receipt_one_drive_id, receipt_file_name)
            VALUES ('s1', 'od1', NULL), ('s1', 'od1', NULL), (NULL, 'od2', 'f2.pdf')
            """);
        statement.execute("INSERT INTO ledger_import_references (id) VALUES (1)");
        statement.execute("INSERT INTO properties (id, name) VALUES (10, 'Oak')");

        DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
        List<TableDefinition> tables = reader.discoverTables(connection, vendor, false);

        TableDefinition attachments =
            tables.stream()
                .filter(t -> t.name().equals("LEDGER_RECEIPT_ATTACHMENTS"))
                .findFirst()
                .orElseThrow();
        TableSnapshot attachmentSnapshot = reader.hashRows(connection, vendor, attachments);
        assertThat(attachmentSnapshot.rowHashes()).hasSize(3);
        assertThat(attachmentSnapshot.preservedColumnHashes().keySet())
            .anyMatch(key -> key.endsWith("#2"));

        SortedMap<String, Long> attachmentRefs =
            reader.referenceCounts(connection, vendor, attachments);
        assertThat(attachmentRefs)
            .containsEntry("LEDGER_RECEIPT_ATTACHMENTS.SOURCE_ID", 2L)
            .containsEntry("LEDGER_RECEIPT_ATTACHMENTS.RECEIPT_ONE_DRIVE_ID", 3L)
            .containsEntry("LEDGER_RECEIPT_ATTACHMENTS.RECEIPT_FILE_NAME", 1L)
            .containsEntry("LEDGER_RECEIPT_ATTACHMENTS.*", 3L);

        TableDefinition imports =
            tables.stream()
                .filter(t -> t.name().equals("LEDGER_IMPORT_REFERENCES"))
                .findFirst()
                .orElseThrow();
        assertThat(reader.referenceCounts(connection, vendor, imports))
            .containsExactlyEntriesOf(java.util.Map.of("LEDGER_IMPORT_REFERENCES.*", 1L));

        TableDefinition properties =
            tables.stream().filter(t -> t.name().equals("PROPERTIES")).findFirst().orElseThrow();
        TableSnapshot propSnapshot = reader.hashRows(connection, vendor, properties);
        assertThat(propSnapshot.rowHashes()).hasSize(1);
        assertThat(reader.referenceCounts(connection, vendor, properties)).isEmpty();
      }
    }
  }

  @Nested
  class CurrentSchemaVersion {

    @Test
    void returnsUnversionedWhenHistoryTableMissingOrOnlyFailedAndRepeatableRowsExist()
        throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        assertThat(reader.currentSchemaVersion(connection))
            .isEqualTo(MigrationIntegrityVerifier.UNVERSIONED);

        statement.execute(
            """
            CREATE TABLE "flyway_schema_history" (
              "installed_rank" INT PRIMARY KEY,
              "version" VARCHAR(50),
              "success" BOOLEAN NOT NULL
            )
            """);
        statement.execute(
            """
            INSERT INTO "flyway_schema_history" ("installed_rank", "version", "success")
            VALUES (1, '25', FALSE), (2, NULL, TRUE)
            """);
        assertThat(reader.currentSchemaVersion(connection))
            .isEqualTo(MigrationIntegrityVerifier.UNVERSIONED);

        statement.execute(
            """
            INSERT INTO "flyway_schema_history" ("installed_rank", "version", "success")
            VALUES (3, '26', TRUE), (4, '27', FALSE)
            """);
        assertThat(reader.currentSchemaVersion(connection)).isEqualTo("26");
      }
    }
  }

  @Nested
  class CanonicalValue {

    @Test
    void formatsAllSupportedTypeFamiliesForPresentAndNullValues() throws Exception {
      try (Connection connection = openDatabase();
          Statement statement = connection.createStatement()) {
        statement.execute(
            """
            CREATE TABLE typed_values (
              row_id INT PRIMARY KEY,
              i BIGINT,
              dec DECIMAL(10, 2),
              flag BOOLEAN,
              flt DOUBLE,
              uid VARCHAR(64),
              bin VARBINARY(16),
              dt DATE,
              tm TIME,
              ts TIMESTAMP,
              tstz TIMESTAMP WITH TIME ZONE,
              txt VARCHAR(32)
            )
            """);
        statement.execute(
            """
            INSERT INTO typed_values VALUES
              (1, 42, 12.50, TRUE, 3.5, 'ABCDEF01-2345-6789-ABCD-EF0123456789', X'0102',
               DATE '2026-03-15', TIME '08:30:00', TIMESTAMP '2026-03-15 08:30:00',
               TIMESTAMP WITH TIME ZONE '2026-03-15 08:30:00+00:00', 'hello'),
              (2, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)
            """);

        try (ResultSet rows =
            statement.executeQuery("SELECT * FROM typed_values ORDER BY row_id")) {
          assertThat(rows.next()).isTrue();
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 2, "INTEGER")).isEqualTo("42");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 3, "DECIMAL")).isEqualTo("12.50");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 4, "BOOLEAN")).isEqualTo("true");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 5, "FLOAT")).isEqualTo("3.5");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 6, "UUID"))
              .isEqualTo("abcdef01-2345-6789-abcd-ef0123456789");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 7, "BINARY")).isEqualTo("AQI=");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 8, "DATE"))
              .isEqualTo("2026-03-15");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 9, "TIME")).isEqualTo("08:30");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 10, "TIMESTAMP"))
              .isEqualTo("2026-03-15T08:30");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 11, "TIMESTAMP_TZ"))
              .isEqualTo("2026-03-15T08:30Z");
          assertThat(MigrationSnapshotReader.canonicalValue(rows, 12, "STRING")).isEqualTo("hello");

          assertThat(rows.next()).isTrue();
          for (var entry :
              List.of(
                  java.util.Map.entry(2, "INTEGER"),
                  java.util.Map.entry(3, "DECIMAL"),
                  java.util.Map.entry(4, "BOOLEAN"),
                  java.util.Map.entry(5, "FLOAT"),
                  java.util.Map.entry(6, "UUID"),
                  java.util.Map.entry(7, "BINARY"),
                  java.util.Map.entry(8, "DATE"),
                  java.util.Map.entry(9, "TIME"),
                  java.util.Map.entry(10, "TIMESTAMP"),
                  java.util.Map.entry(11, "TIMESTAMP_TZ"),
                  java.util.Map.entry(12, "STRING"))) {
            assertThat(
                    MigrationSnapshotReader.canonicalValue(rows, entry.getKey(), entry.getValue()))
                .isEqualTo("<NULL>");
          }
        }
      }
    }
  }

  private static Connection openDatabase() throws SQLException {
    String url = "jdbc:h2:mem:snapshot_reader_" + UUID.randomUUID().toString().replace("-", "");
    return DriverManager.getConnection(url, "sa", "");
  }
}
