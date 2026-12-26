# Ledger

[← Feature specs](README.md)

**Goal:** the final list of income and expenses, which the user can search, add to, correct and
delete from.

## How it works

1. Income and Expenses are two views of one ledger. Each loads one year of transactions, starting with
   the current year, then filters by property, activity, owner, category, counterparty and text in the
   browser. Clearing the year filter loads every year.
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

1. **There is no paging.** All rows for the year and direction go to the browser with their activity,
   owner, property, category, attachments and source. Choosing all years slows down as history grows.
2. **Search covers only the chosen year.**
3. **Deletes cannot be undone in the app**, although the row still exists.
4. **A deleted import stays used up.** The same email or statement row cannot be imported again.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Filter and page on the server | Scales with history | Text search and totals must move to the server too |
| Add an undo or a "recently deleted" view | Uses data that is already kept | Must reopen the original source as well |

## Decisions

- **2026-12-25: Start on the current year.** Loading the full history every time was the slowest part,
  and grew each year. The choice of year is remembered, including "all years".
