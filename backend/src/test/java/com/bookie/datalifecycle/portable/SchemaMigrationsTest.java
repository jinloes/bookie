package com.bookie.datalifecycle.portable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SchemaMigrationsTest {

  @Nested
  class Load {

    @Test
    void ordersTheReleasedScriptsByVersion() {
      SchemaMigrations migrations = new SchemaMigrations();

      assertThat(migrations.oldest()).isEqualTo(MigrationVersion.fromVersion("24"));
      assertThat(migrations.latest()).isGreaterThan(migrations.oldest());
      assertThat(migrations.contains(migrations.latest())).isTrue();
      assertThat(migrations.contains(MigrationVersion.fromVersion("23"))).isFalse();
    }

    @Test
    void rejectsAFileNameWithoutAVersion() {
      assertThatThrownBy(
              () -> new SchemaMigrations("classpath:fixtures/unexpected-migrations/V*.sql"))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Unexpected migration script: Vx__not_a_version.sql");
    }

    @Test
    void failsWhenTheScriptsAreMissing() {
      assertThatThrownBy(() -> new SchemaMigrations("classpath:fixtures/migrations/X*.sql"))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageStartingWith("No migration scripts found");
      assertThatThrownBy(() -> new SchemaMigrations("classpath:no-such-folder/V*.sql"))
          .isInstanceOf(UncheckedIOException.class);
    }
  }

  @Nested
  class Batches {

    @Test
    void splitsOnlyOnGoAloneOnALine() {
      String sql = "SELECT 'GO';\r\nGO\r\n-- GO on\nSELECT 2;\n  go  \n\nGO\n";

      assertThat(SchemaMigrations.batches(sql))
          .extracting(String::strip)
          .containsExactly("SELECT 'GO';", "-- GO on\nSELECT 2;");
    }
  }
}
