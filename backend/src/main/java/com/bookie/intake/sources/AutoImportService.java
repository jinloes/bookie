package com.bookie.intake.sources;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxState;
import com.bookie.intake.sources.InboxItemCreationService.FindOrCreateResult;
import com.bookie.intake.sources.InboxItemCreationService.IntakeSource;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.ledger.domain.ExpenseSource;
import com.bookie.util.WriteFreezeState;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Checks watched Outlook folders and configured OneDrive receipt folders for items that haven't
 * been queued for parsing yet, and queues them: once after startup, then whenever the user asks. It
 * runs on no timer because each run would wake the paused database.
 *
 * <p>Without this, "automatic bookkeeping" required the user to remember to open the Emails or
 * Receipts page and manually trigger a parse for every new item — this closes that gap by reusing
 * the same {@link InboxItemCreationService#findOrCreate} path the manual "Parse" buttons already
 * use, so behavior (dedup, conflict handling, parse kickoff, SSE notification) is identical either
 * way.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoImportService {

  // Venmo and bank statements archived to pending/ are not receipts and have no extractable text.
  private static final String[] STATEMENT_EXTENSIONS = {".csv", ".ofx", ".qfx"};
  private static final int PRIOR_YEAR_LOOKBACK_DAYS = 14;

  private final Clock clock;

  private final OutlookService outlookService;
  private final OutlookEmailIntakeService outlookEmailIntakeService;
  private final ReceiptService receiptService;
  private final InboxItemCreationService inboxItemCreationService;
  private final InboxItemStore inboxItemStore;
  private final OutlookAuthorization outlookAuthorization;
  private final WriteFreezeState writeFreeze;

  @Value("${bookie.auto-import.enabled:true}")
  private boolean enabled;

  @Value("${bookie.auto-import.max-items-per-run:20}")
  private int maxItemsPerRun;

  /** Imports once, shortly after startup. */
  @Scheduled(initialDelayString = "${bookie.auto-import.initial-delay-ms:15000}")
  public void importAfterStartup() {
    runNow();
  }

  /**
   * Imports new items now. Skips while auto-import is disabled, Outlook is disconnected or writes
   * are frozen.
   *
   * @return the number of items queued for parsing
   */
  public int runNow() {
    if (!enabled || writeFreeze.isFrozen() || !outlookAuthorization.isConnected()) {
      return 0;
    }
    try {
      int queued = importEmails();
      queued += importReceipts(queued);
      if (queued > 0) {
        log.info("Auto-import queued {} new item(s) for parsing", queued);
      }
      return queued;
    } catch (Exception e) {
      log.error("Auto-import failed unexpectedly", e);
      return 0;
    }
  }

  /**
   * Queues any new rental emails (no active inbox item) up to {@link #maxItemsPerRun}. During the
   * first two weeks of January, also checks the prior calendar year so late-December messages
   * received while the desktop app was closed are not missed across the year boundary.
   */
  private int importEmails() {
    LocalDate today = LocalDate.now(clock);
    int queued = importEmailsForYear(today.getYear(), 0);
    if (queued < maxItemsPerRun
        && today.getMonth() == Month.JANUARY
        && today.getDayOfMonth() <= PRIOR_YEAR_LOOKBACK_DAYS) {
      queued += importEmailsForYear(today.getYear() - 1, queued);
    }
    return queued;
  }

  private int importEmailsForYear(int year, int alreadyQueued) {
    int queued = 0;
    int budget = maxItemsPerRun - alreadyQueued;
    for (OutlookEmail email : outlookService.listUnqueuedRentalEmails(year)) {
      if (queued >= budget) {
        break;
      }
      queued += queueEmail(email);
    }
    return queued;
  }

  private int queueEmail(OutlookEmail email) {
    try {
      return outlookEmailIntakeService.queue(email.id(), email.activityId()).queuedCount();
    } catch (Exception e) {
      log.warn("Failed to auto-queue email {} for parsing", email.id(), e);
      return 0;
    }
  }

  /**
   * Queues any pending receipts (loose files, unorganized subfolders, or configured import folders)
   * that don't already have an active inbox item, up to the remaining {@link #maxItemsPerRun}
   * budget for this run.
   */
  private int importReceipts(int alreadyQueued) {
    if (!receiptService.isConnected()) {
      return 0;
    }
    int queued = 0;
    int budget = maxItemsPerRun - alreadyQueued;
    for (ReceiptDto receipt : receiptService.listReceipts()) {
      if (queued >= budget) {
        break;
      }
      if (!receipt.pending() || receipt.expenseId() != null || receipt.incomeId() != null) {
        continue;
      }
      if (Strings.CI.endsWithAny(receipt.name(), STATEMENT_EXTENSIONS)) {
        continue;
      }
      if (hasActiveInboxItem(receipt.id())) {
        continue;
      }
      if (queueReceipt(receipt)) {
        queued++;
      }
    }
    return queued;
  }

  private boolean queueReceipt(ReceiptDto receipt) {
    try {
      FindOrCreateResult result =
          inboxItemCreationService.findOrCreate(
              IntakeSource.of(receipt.id(), ExpenseSource.RECEIPT, receipt.name()));
      // Counts only items this run queued; the parse kick follows their commit (InboxItemQueued).
      // An item already processing means a concurrent request won the race.
      return !result.alreadyProcessing();
    } catch (Exception e) {
      log.warn("Failed to auto-queue receipt {} for parsing", receipt.id(), e);
      return false;
    }
  }

  private boolean hasActiveInboxItem(String receiptId) {
    return inboxItemStore
        .findBySourceIdentity(ExpenseSource.RECEIPT, receiptId)
        .filter(
            item -> item.getState() != InboxState.SAVED && item.getState() != InboxState.DISMISSED)
        .isPresent();
  }
}
