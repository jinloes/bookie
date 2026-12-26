# Ledger

[← Feature specs](README.md)

**Goal:** the final list of income and expenses, which the user can search, add to, correct and
delete from.

## How it works

1. Income and Expenses are two views of one ledger. Each loads its transactions, then filters by
   property, activity, owner, category, counterparty and text in the browser. Only the year filter is
   sent to the server.
2. When adding a transaction, the user picks an activity, and Bookie offers only the categories that
   fit it. The property comes from the activity.
3. An expense can have a receipt attached. The file is uploaded first and filed into its year folder
   after the transaction is saved.
4. Edits carry a version number, so an edit based on old data is rejected instead of overwriting a
   newer one.
5. Deleting hides the row but keeps it in the database.
6. Saving or editing also updates [classification](classification.md) history.

## Code

| Part | File |
| --- | --- |
| Rules for create, edit and delete | `ledger/application/LedgerTransactionService.java` |
| Queries | `ledger/infrastructure/FinancialTransactionRepository.java` |
| Endpoint | `ledger/api/TransactionController.java` |
| Shared page logic and filters | `hooks/useLedgerPage.js` |
| Pages | `hooks/useExpensesPage.js`, `hooks/useIncomesPage.js`, `pages/ExpensesTable.jsx`, `pages/IncomesTable.jsx` |

See the [unified ledger](../architecture/financial-model.md#unified-ledger) for the data model.

## Constraints

- Amounts are positive with at most two decimals. The direction cannot change after saving.
- The activity, direction and category must fit together.
- One source, such as one email, can create only one transaction.
- Receipt filing must never delay or undo a save.

## Costs and limits

1. **Every year loads by default.** All rows for that direction go to the browser with their
   activity, owner, property, category, attachments and source.
2. **There is no paging.** The page slows down as history grows.
3. **Choosing an activity runs two queries per category** to work out which ones fit.
4. **Deletes cannot be undone in the app**, although the row still exists.
5. **A deleted import stays used up.** The same email or statement row cannot be imported again.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Start on the current year | Much smaller first load | Older rows need one more click; search covers one year unless changed |
| Filter and page on the server | Scales with history | Text search and totals must move to the server too |
| Load category rules in one query | Faster form | Small change; [Tax Report](tax-report.md) can reuse the same bulk lookup |
| Add an undo or a "recently deleted" view | Uses data that is already kept | Must reopen the original source as well |
