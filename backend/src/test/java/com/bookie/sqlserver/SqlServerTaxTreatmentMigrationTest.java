package com.bookie.sqlserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** V27 may only drop the dated tax treatments when they agree with the activity. */
@Tag("sqlserver")
class SqlServerTaxTreatmentMigrationTest {

  private static Flyway flyway(SqlServerTestContainer.Database database, String target) {
    return Flyway.configure()
        .dataSource(database.appDataSource())
        .locations("classpath:db/migration-sqlserver")
        .target(target)
        .load();
  }

  @Test
  void stopsBeforeChangingAnythingWhenTheCurrentTreatmentsDisagree() throws Exception {
    SqlServerTestContainer.Database database = SqlServerTestContainer.createDatabase();
    flyway(database, "26").migrate();
    JdbcTemplate jdbc = new JdbcTemplate(database.appDataSource());
    jdbc.update("UPDATE financial_activities SET tax_treatment = N'W2'");

    assertThatThrownBy(() -> flyway(database, "27").migrate())
        .isInstanceOf(FlywayException.class)
        .hasMessageContaining("tax treatment differs from its current reporting profile");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM activity_reporting_profile_assignments", Long.class))
        .isEqualTo(1);

    jdbc.update("UPDATE financial_activities SET tax_treatment = N'NONE'");
    flyway(database, "27").migrate();
    assertThat(jdbc.queryForObject("SELECT tax_treatment FROM financial_activities", String.class))
        .isEqualTo("NONE");
  }
}
