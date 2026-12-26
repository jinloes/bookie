package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.migration.MigrationIntegrityVerifier;
import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.datalifecycle.portable.SchemaMigrations;
import com.bookie.sqlserver.SqlServerTestContainer;
import com.bookie.util.SecretStore;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

/** The whole safety net: back up before a real upgrade, then restore that backup after it. */
@Tag("sqlserver")
class SqlServerUpgradeBackupTest {

  @TempDir Path directory;

  @Test
  void aBackupMadeBeforeAnUpgradeRestoresAfterIt() throws Exception {
    DataSource database = SqlServerTestContainer.createDatabase().appDataSource();
    flyway(database, "24").migrate();
    execute(database, "INSERT INTO household_members (name) VALUES (N'Before the upgrade')");
    BackupEncryption encryption =
        new BackupEncryption(inMemorySecrets(), directory, new SecureRandom());
    encryption.confirmKey();
    PortableBackupArchive archive = new PortableBackupArchive();
    MigrationIntegrityVerifier verifier = new MigrationIntegrityVerifier();
    PreMigrationBackup backup =
        new PreMigrationBackup(
            new PortableBackupExporter(database, verifier, archive, Clock.systemUTC(), "test"),
            archive,
            encryption,
            directory,
            Clock.systemUTC());

    backup.migrate(flyway(database, "latest"));

    SchemaMigrations migrations = new SchemaMigrations();
    String latest = migrations.latest().getVersion();
    assertThat(schemaVersion(database, verifier)).isEqualTo(latest);
    List<Path> waiting = backup.waiting();
    assertThat(waiting).singleElement().asString().contains("bookie-before-v" + latest + "-");
    execute(database, "DELETE FROM household_members WHERE name = N'Before the upgrade'");

    @SuppressWarnings("unchecked")
    PortableBackupImporter importer =
        new PortableBackupImporter(
            database, verifier, archive, migrations, mock(ObjectProvider.class), "test");
    Path decrypted = directory.resolve("decrypted.zip");
    encryption.decrypt(waiting.getFirst(), decrypted);
    PortableBackupArchive.Contents contents = importer.readRestorable(decrypted);
    assertThat(contents.manifest().flywayVersion()).isEqualTo("24");
    importer.importArchive(contents);

    assertThat(
            single(
                database,
                "SELECT COUNT(*) FROM household_members WHERE name = N'Before the upgrade'"))
        .isEqualTo("1");
    assertThat(schemaVersion(database, verifier)).isEqualTo(latest);
    backup.migrate(flyway(database, "latest"));
    assertThat(backup.waiting()).isEqualTo(waiting);
  }

  private static Flyway flyway(DataSource database, String target) {
    return Flyway.configure()
        .dataSource(database)
        .locations("classpath:db/migration-sqlserver")
        .target(target)
        .load();
  }

  private static SecretStore inMemorySecrets() {
    AtomicReference<String> secret = new AtomicReference<>();
    SecretStore store = mock(SecretStore.class);
    when(store.read(any(), any())).thenAnswer(invocation -> Optional.ofNullable(secret.get()));
    doAnswer(
            invocation -> {
              secret.set(invocation.getArgument(2));
              return true;
            })
        .when(store)
        .write(any(), any(), any());
    return store;
  }

  private static String schemaVersion(DataSource database, MigrationIntegrityVerifier verifier)
      throws Exception {
    try (Connection connection = database.getConnection()) {
      return verifier.currentSchemaVersion(connection);
    }
  }

  private static void execute(DataSource database, String sql) throws Exception {
    try (Connection connection = database.getConnection();
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(sql);
    }
  }

  private static String single(DataSource database, String sql) throws Exception {
    try (Connection connection = database.getConnection();
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery(sql)) {
      result.next();
      return result.getString(1);
    }
  }
}
