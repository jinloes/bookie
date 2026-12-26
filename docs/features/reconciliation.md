# Reconciliation

[← Feature specs](README.md)

**Goal:** show what is still unfinished, so nothing is missing or unclassified before tax time.

## How it works

1. The page loads all receipts, the whole Review Queue, every transaction and the Outlook status.
2. The browser works out four lists: receipts with no transaction, items ready to save, items that
   failed to parse, and saved transactions still on **Needs Classification**.
3. Each list links to the page where the user can fix it. Nothing is changed here.

There is no reconciliation endpoint or stored result; the page recalculates everything each time.

## Code

| Part | File |
| --- | --- |
| Page | `pages/Reconciliation.jsx` |
| How the lists are built | `utils/reconciliation.js` |
| Transactions it loads | `ledger/api/TransactionController.java` |
| Receipts it loads | `intake/sources/ReceiptDirectoryScanner.java` |

## Constraints

- It must cover every year, not just the current one.
- It must not change any data.
- A receipt counts as linked only while its transaction exists. Deleting the transaction makes the
  receipt unlinked again.

## Costs and limits

1. **It loads every transaction** to find the few that need classifying.
2. **It walks every receipt folder** in OneDrive. See [Receipts](receipts.md).
3. **One failure hides everything.** If Outlook is disconnected, the receipt request fails and the
   page shows only an error, even though the transactions and queue loaded.
4. **Items still parsing are not shown.** They are counted in the code but never displayed.
5. **Links are general.** They open the right page, not the specific receipt or item.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Add a "needs classification" filter to the transactions endpoint | Loads only the rows shown; the activity column is already indexed | Small backend change plus a regenerated API client |
| Show each section on its own, with its own error | Fixes cost 3 | Totals must say when a section is missing |
| Add one summary endpoint that returns counts and rows | One request, and other pages could show the counts | It would belong in `intake`, the only module allowed to read both the queue and the ledger |
| Show items that are still parsing | The page then covers everything unfinished | Small frontend change |
| Link to the exact item | Faster fixes | The target pages must accept an item to open |

The first two are independent and small, so they are a sensible place to start.
