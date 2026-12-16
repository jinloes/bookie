package com.bookie.datalifecycle.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.bookie.datalifecycle.portable.BackupEncryption;
import com.bookie.datalifecycle.portable.PortableBackupArchive;
import com.bookie.datalifecycle.portable.PortableBackupExporter;
import com.bookie.datalifecycle.portable.PortableBackupImporter;
import com.bookie.datalifecycle.restore.ShadowRestoreService;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.util.BackgroundWorkControl;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class BackupServiceDailyAuthTest {

  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-09-22T19:00:00Z"), ZoneOffset.UTC);

  @TempDir Path dataDirectory;

  @Mock private DataSource dataSource;
  @Mock private OneDrivePort oneDrive;
  @Mock private OutlookAuthorization outlookAuthorization;
  @Mock private ShadowRestoreService shadowRestoreService;
  @Mock private PortableBackupExporter exporter;
  @Mock private PortableBackupImporter importer;
  @Mock private PortableBackupArchive archiveFormat;
  @Mock private BackupEncryption encryption;
  @Mock private BackgroundWorkControl backgroundWork;

  private BackupService backupService;

  @BeforeEach
  void setUp() throws Exception {
    when(encryption.isKeyConfirmed()).thenReturn(true);
    when(outlookAuthorization.isConnected()).thenReturn(true);
    doAnswer(
            inv -> {
              Files.writeString(inv.<Path>getArgument(0), "archive", StandardCharsets.UTF_8);
              return null;
            })
        .when(exporter)
        .export(any());
    doAnswer(
            inv -> {
              Files.writeString(inv.<Path>getArgument(1), "enc-archive", StandardCharsets.UTF_8);
              return null;
            })
        .when(encryption)
        .encrypt(any(), any());

    backupService =
        BackupService.builder()
            .clock(FIXED_CLOCK)
            .dataSource(dataSource)
            .oneDrive(oneDrive)
            .outlookAuthorization(outlookAuthorization)
            .shadowRestoreService(shadowRestoreService)
            .exporter(exporter)
            .importer(importer)
            .archiveFormat(archiveFormat)
            .encryption(encryption)
            .writeFreeze(new WriteFreeze(dataDirectory))
            .backgroundWork(backgroundWork)
            .vendor("h2")
            .dataDirectory(dataDirectory)
            .drainTimeout(Duration.ofSeconds(5))
            .build();
  }

  @Nested
  class StartupBackup {

    static Stream<Arguments> reconnectRequiredFailures() {
      return Stream.of(
          Arguments.of(
              new ResponseStatusException(
                  HttpStatus.UNAUTHORIZED,
                  "Outlook reconnection required: permissions have changed"),
              "Outlook reconnection required: permissions have changed"),
          Arguments.of(
              new ResponseStatusException(HttpStatus.UNAUTHORIZED),
              "Outlook reconnection required"),
          Arguments.of(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .message("resolve OneDrive failed with Microsoft Graph status 401")
                  .statusCode(401)
                  .build(),
              "resolve OneDrive failed with Microsoft Graph status 401"),
          Arguments.of(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .message("")
                  .statusCode(401)
                  .build(),
              "Outlook reconnection required"));
    }

    @ParameterizedTest
    @MethodSource("reconnectRequiredFailures")
    void logsWarningWithoutErrorWhenUploadRequiresOutlookReconnection(
        RuntimeException failure, String expectedReason, CapturedOutput output) {
      when(oneDrive.upload(any(), any())).thenThrow(failure);

      backupService.startupBackup();

      assertThat(output.getOut())
          .contains("Startup portable backup skipped: " + expectedReason)
          .doesNotContain("Startup portable backup failed");
    }

    static Stream<RuntimeException> nonReconnectFailures() {
      return Stream.of(
          new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Graph down"),
          IntegrationException.builder()
              .kind(IntegrationFailureKind.TRANSIENT)
              .message("resolve OneDrive failed with Microsoft Graph status 503")
              .statusCode(503)
              .build());
    }

    @ParameterizedTest
    @MethodSource("nonReconnectFailures")
    void logsErrorWhenNonAuthFailureOccurs(RuntimeException failure, CapturedOutput output) {
      when(oneDrive.upload(any(), any())).thenThrow(failure);

      backupService.startupBackup();

      assertThat(output.getOut())
          .contains("Startup portable backup failed")
          .doesNotContain("Startup portable backup skipped:");
    }
  }
}
