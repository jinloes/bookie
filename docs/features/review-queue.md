# Review Queue

[← Feature specs](README.md)

**Goal:** one place to check, fix and save everything Bookie has imported, before it counts in the
ledger.

## How it works

1. The queue shows every item that has not been saved or dismissed, newest first, with filters for
   status and source.
2. The backend announces each change over a live connection, and the page reloads the queue. If any
   item is still parsing, the page also checks every 5 seconds in case an announcement was missed. It
   stops after four minutes without a change, and starts again when the window gets focus. If nothing
   is unfinished, focus does nothing, so a paused database stays asleep.
3. The user edits an item and saves it, or selects several. **Select ready** skips items with missing
   fields and items with an unchecked classification warning.
4. Saving writes the ledger transaction, marks the item saved, and schedules any Outlook or OneDrive
   move, all in one database transaction. The move happens afterwards.
5. A batch saves each item separately, so one bad item does not block the rest.
6. Emails and receipts can be parsed again, and failed items can be retried or dismissed.

## Code

| Part | File |
| --- | --- |
| Save, dismiss, batch and reparse | `intake/sources/InboxCommandService.java` |
| List and response | `intake/application/InboxQueryService.java`, `intake/api/InboxItemResponseAssembler.java` |
| Live updates | `intake/application/InboxEventStream.java`, `hooks/usePendingSSE.js` |
| Backup polling | `hooks/usePendingQueue.js`, `hooks/useBoundedPoll.js` |
| Queue and batch actions | `components/InboxQueue.jsx`, `hooks/useBatchInboxActions.js` |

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
   loaded again, not when the window gets focus.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| After an announcement, fetch only that item | Smaller, faster updates | The page must handle items that arrive, leave or change order |
| Refresh email and receipt lists only if a saved item came from there | Fewer slow Outlook and OneDrive calls | Easy to miss a case and show stale data |
| Keep unsaved edits in session storage | Edits survive navigation | Must drop edits when the item is parsed again |
| Page the queue | Keeps large imports responsive | **Select ready** and the counts then need server support |

## Decisions

- **2026-12-25: Do nothing on window focus unless an item is unfinished.** Every focus woke the
  database and kept it awake for at least 15 minutes.
- **2026-12-25: Load categories once per request** instead of once per item.
