# Review Queue

[← Feature specs](README.md)

**Goal:** one place to check, fix and save everything Bookie has imported, before it counts in the
ledger.

## How it works

1. The queue lists every item that has not been saved or dismissed, newest first, with filters for
   status and source. **Ready** items can be saved as they are. **Needs details** items are missing a
   field, have no real activity, or have an unchecked classification warning.
2. The backend announces each change over a live connection, and the page reloads the queue. If any
   item is still parsing, the page also checks every 5 seconds in case an announcement was missed. It
   stops after four minutes without a change, and starts again when the window gets focus. If nothing
   is unfinished, focus does nothing, so a paused database stays asleep.
3. One item is open beside the list. For an email, the page quotes the text that supports the amount,
   date, sender and property, or says it was not found. This is a text search in the browser, so a
   value found another way (such as an account number) can be right and still show as not found.
4. Saving, or Ctrl+Enter, opens the next item to review. If the open item is dismissed or handled
   elsewhere, its neighbor opens. New arrivals never replace the open item, and unsaved edits are kept
   while moving between items.
5. The user can also select several items. **Select ready** picks only Ready items, and
   **Save selected** leaves out any that cannot be saved.
6. Saving writes the ledger transaction, marks the item saved, and schedules any Outlook or OneDrive
   move, all in one database transaction. The move happens afterwards.
7. A batch saves each item separately, so one bad item does not block the rest.
8. Emails and receipts can be read again, which replaces unsaved edits. Failed items can be retried or
   dismissed.

## Code

| Part | File |
| --- | --- |
| Save, dismiss, batch and reparse | `intake/sources/InboxCommandService.java` |
| List and response | `intake/application/InboxQueryService.java`, `intake/api/InboxItemResponseAssembler.java` |
| Live updates | `intake/application/InboxEventStream.java`, `hooks/usePendingSSE.js` |
| Backup polling | `hooks/usePendingQueue.js`, `hooks/useBoundedPoll.js` |
| Queue, filters and batch actions | `components/InboxQueue.jsx`, `hooks/useBatchInboxActions.js` |
| Open item: source, form and actions | `components/PendingItem.jsx`, `components/pending-item/` |
| Which item is open, and unsaved edits | `hooks/useOpenReviewItem.js`, `hooks/useReviewDrafts.js` |
| Evidence quotes and highlights | `utils/sourceEvidence.js` |
| Import and **Check for new items** | `pages/InboxActions.jsx` |

See the [inbox API](../architecture/financial-model.md#inbox-api) for endpoints and status codes.

## Constraints

- A saved item and its ledger transaction must commit together or not at all.
- An Outlook or OneDrive failure must never lose a saved transaction.
- Nothing may query while the queue is idle, so the database can pause.
- One failed item in a batch must not affect the others.

## Costs and limits

1. **Every change reloads the whole queue.** There is no paging, and the announcement does not carry
   the item's details.
2. **Saving a batch refreshes ten kinds of data**, including the email and receipt lists, which are
   slow to load from Outlook and OneDrive.
3. **Unsaved edits are lost** when the user leaves the page.
4. **Another computer's changes appear only when a page is opened** or data older than five minutes is
   loaded again, not when the window gets focus. **Check for new items** also reloads the queue.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| After an announcement, fetch only that item | Smaller, faster updates | The page must handle items that arrive, leave or change order |
| Refresh email and receipt lists only if a saved item came from there | Fewer slow Outlook and OneDrive calls | Easy to miss a case and show stale data |
| Keep unsaved edits in session storage | Edits survive navigation | Must drop edits when the item is parsed again |
| Page the queue | Keeps large imports responsive | **Select ready** and the counts then need server support |

## Decisions

- **2026-12-26: List beside the open item, replacing items that expanded in place.** An open item hid
  the rest of the queue and pushed Save off screen. Editing in table rows was rejected because it
  splits one item's fields and lets it be saved without its source in view.
- **2026-12-26: A real activity is required to save.** Saving to `Needs Classification` only moved the
  work to Reconciliation. This is checked in the page, not by the backend.
- **2026-12-26: No Refresh button.** The queue updates itself.
- **2026-12-25: Do nothing on window focus unless an item is unfinished.** Every focus woke the
  database and kept it awake for at least 15 minutes.
- **2026-12-25: Load categories once per request** instead of once per item.
