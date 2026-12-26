# Tax Report

[← Feature specs](README.md)

**Goal:** yearly totals by activity and tax category that the user can hand to a tax preparer or type
into tax software.

## How it works

1. The user picks Schedule E, Schedule C or W-2, a year, and optionally an owner and activity.
2. The server loads the year's transactions and adds them up by activity and category.
3. It keeps the activities whose tax treatment matches the chosen report.
4. It looks up the tax form line for each category. Totals whose category is not on the form are listed
   separately, with a warning, and are in no other amount.
5. The page shows the result and can export it as CSV, including what was left out.

Categories end up off the form when an activity's tax treatment changes: its older transactions keep
the categories of the old one until the user edits them. If the form has no rules at all, the report
fails with an error.

## Code

| Part | File |
| --- | --- |
| Report building | `reporting/application/ReportService.java` |
| Transaction totals | `ledger/infrastructure/UnifiedLedgerReportQuery.java` |
| Tax rule lookup | `catalog/reportpolicy/infrastructure/JpaReportPolicyResolver.java` |
| Page and CSV | `pages/TaxReport.jsx`, `hooks/useReports.js` |

See the [reporting model](../architecture/financial-model.md#financial-activity-and-reporting-model)
for tax treatments and mappings.

## Constraints

- It organizes records. It does not calculate tax or give tax advice.
- Missing tax rules and left-out transactions must always be visible, never just a wrong total.
- Losses stay negative.
- Transactions are not tied to a tax form; the activity's tax treatment decides at report time.

## Costs and limits

1. **Filters do not reduce the first step.** All activities are added up before owner and activity
   are applied.
2. **A changed tax treatment changes past reports too.** A report that was already filed can look
   different when opened again.
3. **Only the last eight years can be chosen.**

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Save a copy of a report once it is filed | Fixes cost 2 | Needs storage and a way to compare it with today's numbers |
| Add up only the chosen owner and activity in the database | Fixes cost 1 | Small gain until the ledger is much larger |

## Decisions

- **2026-12-25: Load the tax rules once per report.** Checking them one by one took up to five queries
  for each activity and category.
- **2026-12-25: Tax treatments have no dates.** A change partway through a year used to make the reports
  for both forms fail. A second activity now covers a real mid-year change.
- **2026-12-25: List what is left out instead of failing.** The user can see the amounts and fix the
  categories, while the rest of the report stays usable.
