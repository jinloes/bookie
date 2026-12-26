# Reconciliation

[← Feature specs](README.md)

**Goal:** show what is still unfinished, so nothing is missing or unclassified before tax time.

## How it works

1. The page loads all receipts, the whole Review Queue, the transactions still on **Needs
   Classification** and the Outlook status.
2. The browser works out four lists: receipts with no transaction, items ready to save, items that
   failed to parse, and the transactions to classify.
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

1. **It walks every receipt folder** in OneDrive. See [Receipts](receipts.md).
2. **One failure hides everything.** If Outlook is disconnected, the receipt request fails and the
   page shows only an error, even though the transactions and queue loaded.
3. **Items still parsing are not shown.** They are counted in the code but never displayed.
4. **Links are general.** They open the right page, not the specific receipt or item. The Income and
   Expenses pages start on the current year, so an older transaction needs another year chosen first.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Show each section on its own, with its own error | Fixes cost 2 | Totals must say when a section is missing |
| Add one summary endpoint that returns counts and rows | One request, and other pages could show the counts | It would belong in `intake`, the only module allowed to read both the queue and the ledger |
| Show items that are still parsing | The page then covers everything unfinished | Small frontend change |
| Link to the exact item | Faster fixes | The target pages must accept an item to open |

The first is small and independent, so it is a sensible place to start.

## Decisions

- **2026-12-25: Ask the server only for transactions that need classifying**
  (`GET /api/v2/transactions/needs-classification`), instead of loading them all.
