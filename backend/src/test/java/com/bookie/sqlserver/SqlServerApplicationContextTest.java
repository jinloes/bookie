package com.bookie.sqlserver;

import static org.assertj.core.api.Assertions.assertThat;

import com.bookie.config.DatabaseConnectionPolicy;
import com.bookie.datalifecycle.portable.SchemaMigrations;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The whole application starts on SQL Server with the packaged database settings, migrates with
 * Flyway, passes Hibernate schema validation and runs as the least-privilege user.
 */
@Tag("sqlserver")
@SpringBootTest(
    properties = {
      "spring.config.import=classpath:database.properties",
      "bookie.db.enforce-connection-policy=true",
      "bookie.db.allow-env-password=true",
      "bookie.db.allow-insecure-tls=true"
    })
class SqlServerApplicationContextTest {

  @Autowired private Environment environment;
  @Autowired private DatabaseConnectionPolicy connectionPolicy;
  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) throws SQLException {
    SqlServerTestContainer.Database database = SqlServerTestContainer.createDatabase();
    registry.add("BOOKIE_DB_URL", database::url);
    registry.add("BOOKIE_DB_USERNAME", () -> SqlServerTestContainer.APP_USER);
    registry.add("BOOKIE_DB_PASSWORD", database::appPassword);
  }

  @Test
  void usesThePackagedDatabaseSettings() {
    assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    assertThat(environment.getProperty("spring.flyway.locations"))
        .isEqualTo("classpath:db/migration-sqlserver");
    assertThat(connectionPolicy).isNotNull();
  }

  @Test
  void migratesToTheLatestSchemaVersion() {
    assertThat(
            jdbc.queryForObject(
                """
                SELECT TOP 1 version FROM flyway_schema_history
                WHERE success = 1 ORDER BY installed_rank DESC
                """,
                String.class))
        .isEqualTo(new SchemaMigrations().latest().getVersion());
  }

  @Test
  void connectsAsTheContainedApplicationUser() {
    assertThat(jdbc.queryForObject("SELECT USER_NAME()", String.class))
        .isEqualTo(SqlServerTestContainer.APP_USER);
    assertThat(jdbc.queryForObject("SELECT IS_SRVROLEMEMBER('sysadmin')", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT IS_ROLEMEMBER('db_owner')", Integer.class)).isZero();
  }
}
