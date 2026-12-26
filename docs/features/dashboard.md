# Dashboard

[← Feature specs](README.md)

**Goal:** show how money is moving at a glance, and what needs attention.

## How it works

1. The user picks a period (this year, last year or all time), and optionally an owner and activity.
2. The server returns total income, expenses and net, plus totals for each activity.
3. The browser separately loads the period's transactions. It uses them for the monthly chart, the
   trends and the recent lists.
4. The page also shows how many Review Queue items are ready, and setup steps that are still open.
   The ready count covers the whole household, whatever the filters.
5. The CSV export contains the server's totals by activity.

## Code

| Part | File |
| --- | --- |
| Page | `pages/Dashboard.jsx` |
| Periods, monthly totals and CSV | `utils/dashboardUtils.js` |
| Charts and lists | `components/dashboard/DashboardBreakdowns.jsx`, `components/dashboard/DashboardStatCards.jsx`, `components/dashboard/DashboardRecentLists.jsx` |
| Server totals | `reporting/application/ReportService.java`, `ledger/infrastructure/UnifiedLedgerReportQuery.java` |

## Constraints

- Only saved transactions count. Proposals never do.
- The server's totals are the correct ones. The page must not add up its own.
- Monthly figures must agree with the totals for the same filters.

## Costs and limits

1. **The same transactions load twice:** once on the server to add up totals, and once in the browser
   for the chart and lists. "All time" does this for the full history.
2. **The server adds up rows in Java.** It loads each transaction instead of letting the database sum
   them.
3. **Filters do not reduce the work.** Owner and activity are applied after everything in the period
   is loaded.
4. **"All time" charts only the current year**, although its totals cover every year.
5. **The page makes eight requests** when it opens.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Return monthly totals from the cashflow endpoint | The browser no longer needs every row, and all figures come from one place | API change and a regenerated client |
| Let the database add up totals by activity and month | Faster on large histories | Date grouping must also work in the H2 unit tests |
| Add a limit to the transactions endpoint for the recent lists | Loads ten rows instead of all of them | Useful only with server-side monthly totals |
| Show yearly bars for "All time" | The chart matches the totals | A second chart layout |
