package com.bookie.datalifecycle.portable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Bookie's released migration scripts, applied on a caller's connection so a restore can build an
 * older schema and upgrade it inside its own transaction. Flyway still owns normal startup
 * migrations and the schema history; this class never touches the history table.
 */
@Component
public class SchemaMigrations {

  static final String LOCATION = "classpath:db/migration-sqlserver/V*.sql";

  private static final Pattern FILE_NAME = Pattern.compile("V([0-9.]+)__.+\\.sql");
  // The batch separator Flyway uses for SQL Server: GO alone on a line.
  private static final Pattern BATCH_SEPARATOR = Pattern.compile("(?im)^\\s*GO\\s*$");

  record Script(MigrationVersion version, List<String> batches) {}

  private final List<Script> scripts;

  public SchemaMigrations() {
    this(LOCATION);
  }

  SchemaMigrations(String location) {
    this.scripts = load(location);
  }

  public MigrationVersion oldest() {
    return scripts.getFirst().version();
  }

  public MigrationVersion latest() {
    return scripts.getLast().version();
  }

  public boolean contains(MigrationVersion version) {
    return scripts.stream().anyMatch(script -> script.version().equals(version));
  }

  /** Applies every script after {@code after} (exclusive) up to {@code upTo} (inclusive). */
  void apply(Connection connection, MigrationVersion after, MigrationVersion upTo)
      throws SQLException {
    for (Script script : scripts) {
      if (script.version().compareTo(after) <= 0 || script.version().compareTo(upTo) > 0) {
        continue;
      }
      try (Statement statement = connection.createStatement()) {
        for (String batch : script.batches()) {
          execute(statement, batch);
        }
      }
    }
  }

  // The driver reports an error in a later statement of a batch only once its results are read.
  private static void execute(Statement statement, String batch) throws SQLException {
    boolean resultSet = statement.execute(batch);
    while (resultSet || statement.getUpdateCount() != -1) {
      resultSet = statement.getMoreResults();
    }
  }

  static List<String> batches(String sql) {
    return BATCH_SEPARATOR.splitAsStream(sql).filter(batch -> !batch.isBlank()).toList();
  }

  private static List<Script> load(String location) {
    try {
      List<Script> scripts = new ArrayList<>();
      for (Resource resource : new PathMatchingResourcePatternResolver().getResources(location)) {
        Matcher name = FILE_NAME.matcher(String.valueOf(resource.getFilename()));
        if (!name.matches()) {
          throw new IllegalStateException("Unexpected migration script: " + resource.getFilename());
        }
        scripts.add(
            new Script(
                MigrationVersion.fromVersion(name.group(1)),
                batches(resource.getContentAsString(StandardCharsets.UTF_8))));
      }
      if (scripts.isEmpty()) {
        throw new IllegalStateException("No migration scripts found at " + location);
      }
      scripts.sort((left, right) -> left.version().compareTo(right.version()));
      return List.copyOf(scripts);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the migration scripts", e);
    }
  }
}
