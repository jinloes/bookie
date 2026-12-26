package com.bookie.intake.application;

import com.bookie.intake.domain.BackgroundJob;
import com.bookie.intake.domain.BackgroundJobType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class DurableBackgroundJobWorker {

  private final BackgroundJobService jobService;
  private final IntakeJobDispatcher dispatcher;
  private final Settings settings;

  public boolean hasDueOrBoundWork() {
    return settings.enabled() && jobService.hasDueOrBoundWork(settings.allowedTypes());
  }

  /** Claims and runs one batch of due jobs, one job at a time. */
  public synchronized void runDueJobs() {
    if (!settings.enabled() || settings.allowedTypes().isEmpty()) {
      return;
    }
    List<BackgroundJob> claimed =
        jobService.claimDue(
            settings.maxJobsPerPoll(),
            settings.allowedTypes(),
            Duration.ofSeconds(settings.leaseSeconds()));
    if (claimed.isEmpty()) {
      return;
    }

    List<BackgroundJob> translations = new ArrayList<>();
    List<BackgroundJob> singletons = new ArrayList<>();
    for (BackgroundJob job : claimed) {
      if (job.getType() == BackgroundJobType.TRANSLATE_OUTLOOK_ID) {
        translations.add(job);
      } else {
        singletons.add(job);
      }
    }

    if (translations.size() > 1) {
      executeTranslationBatch(translations);
    } else {
      singletons.addAll(0, translations);
    }

    for (BackgroundJob job : singletons) {
      executeSingle(job);
    }
  }

  private void executeTranslationBatch(List<BackgroundJob> jobs) {
    Map<Long, JobExecutionOutcome> outcomes;
    try {
      outcomes = dispatcher.executeBatch(jobs);
    } catch (Exception failure) {
      outcomes =
          jobs.stream()
              .collect(
                  Collectors.toMap(
                      BackgroundJob::getId, ignored -> JobExecutionOutcome.failed(failure)));
    }
    for (BackgroundJob job : jobs) {
      JobExecutionOutcome outcome = outcomes == null ? null : outcomes.get(job.getId());
      if (outcome == null) {
        outcome =
            JobExecutionOutcome.failed(
                JobExecutionException.terminal("Dispatcher omitted a bound batch member", null));
      }
      jobService.finish(job.getId(), job.getLeaseOwner(), outcome);
    }
  }

  private void executeSingle(BackgroundJob job) {
    JobExecutionOutcome outcome;
    BackgroundJobService.enterExecution(job);
    try {
      outcome = JobExecutionOutcome.succeeded(dispatcher.execute(job));
    } catch (Exception failure) {
      outcome = JobExecutionOutcome.failed(failure);
    } finally {
      BackgroundJobService.leaveExecution();
    }
    jobService.finish(job.getId(), job.getLeaseOwner(), outcome);
  }

  @Builder
  public record Settings(
      boolean enabled,
      Set<BackgroundJobType> allowedTypes,
      long pollIntervalMillis,
      int maxJobsPerPoll,
      long leaseSeconds) {
    public Settings {
      allowedTypes = Set.copyOf(allowedTypes);
      if (pollIntervalMillis <= 0 || maxJobsPerPoll <= 0 || leaseSeconds <= 0) {
        throw new IllegalArgumentException("Invalid intake worker timing or capacity settings");
      }
    }
  }
}
