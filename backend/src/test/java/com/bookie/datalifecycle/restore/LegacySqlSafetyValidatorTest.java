package com.bookie.datalifecycle.restore;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LegacySqlSafetyValidatorTest {

  private static void validateSql(String sql) throws IOException {
    LegacySqlSafetyValidator.validate(new StringReader(sql));
  }

  @Nested
  class SafeBackupConstructs {

    @Test
    void acceptsStandardSchemaDataCommentsAndLiteralsContainingKeywords() {
      String sql =
          """
          -- H2 legacy dump header
          // Secondary line comment
          CREATE CACHED TABLE "PUBLIC"."flyway_schema_history"(
              "installed_rank" INTEGER NOT NULL,
              "script" CHARACTER VARYING(1000) NOT NULL
          );
          CREATE CACHED TABLE "PUBLIC"."counterparty_aliases"(
              "id" BIGINT NOT NULL,
              "alias" CHARACTER VARYING(255) NOT NULL,
              `value` CHARACTER VARYING(100)
          );
          INSERT INTO "PUBLIC"."counterparty_aliases" VALUES (
              1,
              'CREATE ALIAS X FOR ''java.lang.System.exit''; CALL CSVREAD(''/etc/passwd''); $$ U&''x''',
              'normal'
          );
          CREATE FORCE TRIGGER "PUBLIC"."enforce_activity_reporting_profile_non_overlap"
          BEFORE INSERT, UPDATE ON "PUBLIC"."activity_reporting_profile_assignments"
          FOR EACH ROW
          CALL 'com.bookie.catalog.reportpolicy.infrastructure.NonOverlappingReportingProfileAssignmentTrigger';
          """;

      assertThatCode(() -> validateSql(sql)).doesNotThrowAnyException();
    }

    @Test
    void acceptsH2SystemCombineLobHelperAliases() {
      String sql =
          """
          CREATE ALIAS IF NOT EXISTS SYSTEM_COMBINE_CLOB FOR 'org.h2.command.dml.ScriptCommand.combineClob';
          CREATE FORCE ALIAS IF NOT EXISTS PUBLIC.SYSTEM_COMBINE_BLOB FOR "org.h2.command.dml.ScriptCommand.combineBlob";
          """;

      assertThatCode(() -> validateSql(sql)).doesNotThrowAnyException();
    }

    @Test
    void acceptsLiveH2ScriptToDumpWithLargeTextAndFlywaySchema(@TempDir Path tempDir)
        throws Exception {
      Path dbBase = tempDir.resolve("live-oracle");
      Path dumpFile = tempDir.resolve("oracle.sql");
      JdbcDataSource dataSource = new JdbcDataSource();
      dataSource.setURL("jdbc:h2:file:" + dbBase.toAbsolutePath());
      dataSource.setUser("sa");
      dataSource.setPassword("");

      Flyway.configure()
          .dataSource(dataSource)
          .locations("classpath:db/migration")
          .load()
          .migrate();

      String largeDescription = "Receipt line ".repeat(600) + " with 'quotes' and /* comment */";
      try (Connection connection = dataSource.getConnection();
          Statement statement = connection.createStatement()) {
        statement.execute("CREATE TABLE clob_probe (id INT PRIMARY KEY, body CLOB)");
        try (var ps = connection.prepareStatement("INSERT INTO clob_probe VALUES (1, ?)")) {
          ps.setString(1, largeDescription);
          ps.executeUpdate();
        }
        String literal = dumpFile.toAbsolutePath().toString().replace("\\", "/").replace("'", "''");
        statement.execute("SCRIPT TO '" + literal + "'");
        statement.execute("SHUTDOWN");
      }

      assertThatCode(() -> LegacySqlSafetyValidator.validate(dumpFile)).doesNotThrowAnyException();
    }
  }

  @Nested
  class DisallowedConstructs {

    @ParameterizedTest
    @ValueSource(
        strings = {
          "CREATE ALIAS EXEC FOR 'java.lang.System.exit';",
          "CREATE OR REPLACE FORCE ALIAS EXEC FOR 'java.lang.System.exit';",
          "CREATE ALIAS SYSTEM_COMBINE_CLOB FOR 'java.lang.Runtime.getRuntime';",
          "CREATE ALIAS EXEC AS 'void x() {}';",
          "SELECT 1; CREATE ALIAS EXEC FOR 'org.h2.command.dml.ScriptCommand.combineClob';",
          "CREATE ALIAS IF NOT EXISTS PUBLIC.EXEC FOR 'org.h2.command.dml.ScriptCommand.combineClob' EXTRA;",
          "CREATE ALIAS 123 FOR 'org.h2.command.dml.ScriptCommand.combineClob';",
          "CREATE ALIAS EXEC FOR 123;",
          "CREATE AGGREGATE MY_AGG FOR 'com.evil.Agg';",
          "CREATE FORCE LINKED TABLE T('org.h2.Driver', 'jdbc:h2:mem:x', 'sa', '', 'T');",
          "CREATE TRIGGER T BEFORE INSERT ON X FOR EACH ROW CALL 'com.evil.RogueTrigger';",
          "CREATE TRIGGER T BEFORE INSERT ON X FOR EACH ROW CALL UNQUOTED_CLASS;",
          "CREATE TRIGGER T BEFORE INSERT ON X FOR EACH ROW AS 'org.h2.api.Trigger create() { return null; }';",
          "CREATE TRIGGER T BEFORE INSERT ON X CALL 'a' CALL 'com.bookie.catalog.reportpolicy.infrastructure.NonOverlappingReportingProfileAssignmentTrigger';",
          "SELECT 1 FROM (CREATE TRIGGER T BEFORE INSERT ON X CALL 'com.bookie.catalog.reportpolicy.infrastructure.NonOverlappingReportingProfileAssignmentTrigger');",
          "CALL 1 + 1;",
          "RUNSCRIPT FROM '/tmp/evil.sql';",
          "SELECT * FROM CSVREAD('/etc/passwd');",
          "SELECT \"CSVWRITE\"('/tmp/out.csv', 'SELECT 1');",
          "SELECT `FILE_WRITE`('x', '/tmp/pwn');",
          "SELECT FILE_READ('/etc/hosts');",
          "CALL LINK_SCHEMA('X', '', 'jdbc:h2:mem:y', 'sa', '', 'PUBLIC');",
          "SELECT DB_OBJECT_SQL('TABLE', 'PUBLIC', 'X');",
          "SET DATABASE_EVENT_LISTENER 'com.evil.Listener';",
          "SET JAVA_OBJECT_SERIALIZER 'com.evil.Serializer';",
          "CREATE TABLE bad_obj (payload JAVA_OBJECT);",
          "SET BUILTIN_ALIAS_OVERRIDE TRUE;",
          "SET AUTHENTICATOR TRUE;",
          "SET NON_KEYWORDS VALUE;",
          "SCRIPT TO '/tmp/leak.sql';",
          "SELECT * FROM (SCRIPT SIMPLE);",
          "BACKUP TO '/tmp/leak.zip';",
          "SELECT $$java code$$;",
          "SELECT U&'\\0041';",
          "SELECT u&\"\\0041\";",
          "SELECT U & '\\0041';",
          "SELECT [FILE_WRITE]('a', 'b');",
          "/* /* nested */ ' */ CREATE ALIAS X FOR 'java.lang.System.exit'; -- '",
          "SELECT `bad;id` FROM T;",
          "SELECT `bad--id` FROM T;",
          "SELECT `bad//id` FROM T;",
          "SELECT `bad/*id` FROM T;",
          "SELECT 1; CREATE OR REPLACE ALIAS SYSTEM_COMBINE_CLOB FOR 'org.h2.command.dml.ScriptCommand.combineClob';",
          "EXPLAIN CREATE ALIAS SYSTEM_COMBINE_CLOB FOR 'org.h2.command.dml.ScriptCommand.combineClob';",
          "CREATE ALIAS 123 FOR 'org.h2.command.dml.ScriptCommand.combineClob';",
          "CREATE ALIAS SYSTEM_COMBINE_CLOB FOR 'org.h2.command.dml.ScriptCommand.combineClob' EXTRA;",
          "EXPLAIN CREATE TRIGGER T1 BEFORE INSERT ON T CALL 'com.bookie.reporting.NonOverlappingReportingProfileAssignmentTrigger';",
          "CREATE TRIGGER T1 BEFORE INSERT ON T CALL 'com.bookie.reporting.NonOverlappingReportingProfileAssignmentTrigger' CREATE TRIGGER T2 BEFORE INSERT ON T CALL 'com.bookie.reporting.NonOverlappingReportingProfileAssignmentTrigger';",
          "CREATE TRIGGER T1 BEFORE INSERT ON T CALL 'a' CALL 'b';",
          "CREATE TRIGGER T1 BEFORE INSERT ON T FOR EACH ROW;",
          "/* unterminated comment",
          "SELECT 'unterminated literal",
          "EXECUTE IMMEDIATE 'CREATE ALIAS X FOR ''java.lang.System.exit''';",
          "PREPARE p1 AS SELECT 1;",
          "EXEC p1;",
          "DEALLOCATE PLAN p1;",
          "DECLARE ALIAS X FOR 'java.lang.System.exit';",
          "CREATE\u00A0ALIAS X FOR 'java.lang.System.exit';",
          "CREATE\u0007ALIAS X FOR 'java.lang.System.exit';",
          "CREATE TABLE evil_engine (id INT) ENGINE \"com.evil.Engine\";",
          "CREATE TABLE evil_obj (payload OBJECT);",
          "CREATE TABLE evil_other (payload OTHER);",
          "SELECT `bad'quote` FROM T;",
          "SELECT `bad\"quote` FROM T;",
          "SELECT `bad$dollar` FROM T;",
          "SELECT * FROM (SCRIPT NOVERSION);"
        })
    void rejectsDangerousOrBypassSqlConstructs(String maliciousSql) {
      assertThatThrownBy(() -> validateSql(maliciousSql))
          .isInstanceOf(IOException.class)
          .hasMessageStartingWith("Unsafe SQL rejected in legacy backup:");
    }
  }
}
