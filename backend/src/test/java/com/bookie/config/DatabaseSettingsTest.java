package com.bookie.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

/** Loads the packaged settings the way Spring Boot does, which the test settings otherwise hide. */
class DatabaseSettingsTest {

  @TempDir Path directory;

  private StandardEnvironment packaged(String... profiles) throws Exception {
    // The test classpath has its own application.properties, so load a copy of the app's.
    for (String file : List.of("application.properties", "application-dev.properties")) {
      Files.copy(Path.of("src/main/resources", file), directory.resolve(file));
    }
    StandardEnvironment environment = new StandardEnvironment();
    environment
        .getPropertySources()
        .addFirst(
            new MapPropertySource(
                "test",
                Map.of(
                    "spring.config.location",
                    directory.toUri().toString(),
                    "BOOKIE_DB_URL",
                    "jdbc:sqlserver://example.database.windows.net;encrypt=true",
                    "BOOKIE_DB_USERNAME",
                    "someone",
                    "OUTLOOK_CLIENT_ID",
                    "real-client")));
    ConfigDataEnvironmentPostProcessor.applyTo(
        environment, new DefaultResourceLoader(), null, profiles);
    return environment;
  }

  @Nested
  class PackagedDefault {

    @Test
    void usesTheConfiguredAzureDatabaseAndLetsItPause() throws Exception {
      StandardEnvironment environment = packaged();

      assertThat(environment.getProperty("spring.datasource.url"))
          .isEqualTo("jdbc:sqlserver://example.database.windows.net;encrypt=true");
      assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("someone");
      assertThat(environment.getProperty("spring.datasource.hikari.minimum-idle")).isEqualTo("0");
      assertThat(environment.getProperty("spring.flyway.locations"))
          .isEqualTo("classpath:db/migration-sqlserver");
      assertThat(environment.getProperty("bookie.db.allow-env-password")).isNull();
      assertThat(environment.getProperty("bookie.db.allow-insecure-tls")).isNull();
    }
  }

  @Nested
  class DevProfile {

    @Test
    void neverUsesTheRealDatabaseDataDirectoryOrOutlook() throws Exception {
      StandardEnvironment environment = packaged("dev");

      assertThat(environment.getProperty("spring.datasource.url"))
          .startsWith("jdbc:sqlserver://localhost:14333;");
      assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("bookie_app");
      assertThat(environment.getProperty("bookie.data-dir")).endsWith(".bookie-dev");
      assertThat(environment.getProperty("outlook.client-id")).isEqualTo("dev");
      assertThat(environment.getProperty("spring.flyway.locations"))
          .isEqualTo("classpath:db/migration-sqlserver");
    }
  }
}
