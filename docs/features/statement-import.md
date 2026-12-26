# Statement Import

[← Feature specs](README.md)

**Goal:** bring in many transactions at once from a Venmo CSV or a bank or credit-card OFX/QFX file,
without connecting Bookie to a bank.

## How it works

1. The user opens the import drawer from Review Queue, Income or Expenses, and picks a file, a
   direction (both, income only or expenses only) and optionally an activity. Venmo imports can also
   be limited to one counterparty.
2. Bookie reads the file with fixed rules; no model is involved.
3. Each row is skipped if it is the wrong direction, invalid, or already imported.
4. The rest go straight to the Review Queue as ready items. Each one gets a counterparty if the name
   or an alias matches, and an activity from the user's choice or that counterparty's property
   history.
5. A Venmo CSV is stored in OneDrive, if connected, and attached to its rows. A bank file is never
   stored.

If a caller of the API leaves out `direction`, only income is imported.

## Code

| Part | File |
| --- | --- |
| Bank import | `intake/sources/BankImportService.java` |
| Venmo import | `intake/sources/VenmoImportService.java` |
| OFX/QFX reader | `integrations/bank/OfxStatementInputAdapter.java` |
| Venmo CSV reader | `integrations/venmo/VenmoCsvInputAdapter.java` |
| Import drawer | `pages/IncomesImportDrawer.jsx`, `hooks/useImportIncomeStatement.js` |

## Constraints

- Bank files are never stored, and account numbers and row contents are never logged.
- Importing overlapping statements must not create duplicates. Bank rows use a hash of the bank,
  account and transaction IDs; Venmo rows use Venmo's transaction ID.
- Dismissed rows may be imported again. Saved rows may not.
- Rows are proposals until the user saves them.

## Costs and limits

1. **Categories are never learned.** Rows always get the activity's default category, and saving
   them does not teach Bookie anything about their descriptions.
2. **About ten queries per imported row**, with nothing looked up in bulk.
3. **One database transaction covers the whole file.** For Venmo that includes the OneDrive upload
   and move.
4. **A Venmo CSV is filed under its earliest year**, even if it covers two.
5. **Files are limited to 1 MB**, Spring's default.
6. **Other bank CSV formats are not supported.**

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Learn from statement descriptions the way emails learn from keywords | Fewer category fixes on repeat merchants | Bank descriptions are noisy and need cleaning first |
| Look up existing rows, counterparties and history in bulk | Fewer queries, mostly helping Azure SQL | More complex import code |
| Upload the Venmo CSV in a job after the import commits | No network call inside a transaction | The attachment appears slightly later |
| Add a CSV format with user-chosen columns | Supports more banks | Needs a mapping screen and a way to detect duplicates without bank IDs |
