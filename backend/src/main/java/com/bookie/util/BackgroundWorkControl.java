package com.bookie.util;

import java.time.Duration;

/** Controls durable background intake work from modules that cannot depend on intake. */
public interface BackgroundWorkControl {

  /**
   * Starts or extends processing of due intake work, recovering any work whose kickoff was lost.
   * Does nothing while writes are frozen.
   */
  void requestDrain();

  /**
   * Processes due and bound intake work, even while writes are frozen, until none remains.
   *
   * @return {@code false} if work still remained when the timeout elapsed
   */
  boolean drainUntilIdle(Duration timeout);

  /** Makes leased but unfinished jobs due again, so they run after a restore replaced them. */
  int releaseLeases();
}
