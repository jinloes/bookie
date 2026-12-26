package com.bookie.intake.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.bookie.intake.application.DurableBackgroundJobWorker;
import com.bookie.intake.domain.BackgroundJobType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;

class IntakeWorkerConfigurationTest {

  private final IntakeWorkerConfiguration configuration = new IntakeWorkerConfiguration();

  @Nested
  class Settings {

    @Test
    void defaultsEnableRemoteMovesAndDeriveLeaseSeconds() {
      var settings = configuration.intakeWorkerSettings(new MockEnvironment());

      assertThat(settings.enabled()).isTrue();
      assertThat(settings.allowedTypes())
          .contains(BackgroundJobType.MOVE_OUTLOOK, BackgroundJobType.MOVE_RECEIPT);
      assertThat(settings.leaseSeconds()).isEqualTo(300L);
      assertThat(settings.pollIntervalMillis()).isEqualTo(5000L);
      assertThat(settings.maxJobsPerPoll()).isEqualTo(10);
    }

    @ParameterizedTest
    @CsvSource({
      "bookie.intake.worker.lease-seconds,0",
      "bookie.intake.worker.max-jobs-per-poll,0",
      "bookie.intake.worker.poll-interval-ms,0"
    })
    void rejectsInvalidBoundsBeforeWorkerConstruction(String key, String value) {
      assertThatThrownBy(() ->
              configuration.intakeWorkerSettings(new MockEnvironment().withProperty(key, value)))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void explicitEmptyAllowlistStaysEmpty() {
      assertThat(
              configuration
                  .intakeWorkerSettings(
                      new MockEnvironment()
                          .withProperty("bookie.intake.worker.allowed-job-types", ""))
                  .allowedTypes())
          .isEmpty();
    }
  }

  @Nested
  class DrainerWiring {

    @Test
    void buildsDrainerWithSettingsClockAndDependencies() {
      var settings = configuration.intakeWorkerSettings(new MockEnvironment());
      DurableBackgroundJobWorker worker = mock(DurableBackgroundJobWorker.class);
      var jobService = mock(com.bookie.intake.application.BackgroundJobService.class);
      var drainer =
          configuration.intakeDrainer(
              worker, jobService, () -> false, settings, java.time.Clock.systemUTC());
      try {
        drainer.onReady();
        verify(worker, timeout(5_000)).runDueJobs();
      } finally {
        drainer.destroy();
      }
    }
  }
}
