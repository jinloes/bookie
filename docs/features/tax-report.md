# Tax Report

[← Feature specs](README.md)

**Goal:** yearly totals by activity and tax category that the user can hand to a tax preparer or type
into tax software.

## How it works

1. The user picks Schedule E, Schedule C or W-2, a year, and optionally an owner and activity.
2. The server loads the year's transactions and adds them up by activity and category.
3. For each activity, it checks which tax profile applied during that year and keeps the ones that
   match the chosen report.
4. It looks up the tax form line for each category and leaves out categories that do not belong on
   the form.
5. The page shows the result and can export it as CSV.

If a matching activity's tax rules are missing, overlap, or change during the year, the report fails
with an error instead of guessing.

## Code

| Part | File |
| --- | --- |
| Report building | `reporting/application/ReportService.java` |
| Profile and category checks | `reporting/application/ReportPolicyEvaluator.java` |
| Transaction totals | `ledger/infrastructure/UnifiedLedgerReportQuery.java` |
| Tax rule lookup | `catalog/reportpolicy/infrastructure/JpaReportPolicyResolver.java` |
| Page and CSV | `pages/TaxReport.jsx`, `hooks/useReports.js` |

See the [reporting model](../architecture/financial-model.md#financial-activity-and-reporting-model)
for profiles and mappings.

## Constraints

- It organizes records. It does not calculate tax or give tax advice.
- Wrong or missing tax rules must cause a visible error, never a wrong total.
- Losses stay negative.
- Transactions are not tied to a tax form; the activity's profile decides at report time.

## Costs and limits

1. **Up to five queries for each activity and category** in the report. An activity with 12 categories
   needs about 60. The first step already loads the same rules in bulk, but does not share them.
2. **Filters do not reduce the first step.** All activities are added up before owner and activity
   are applied.
3. **Changing an activity's tax treatment mid-year breaks the report.** The change starts that day, so
   the year has two profiles, and the reports for both of them fail.
4. **Only the last eight years can be chosen.**
5. **The older Schedule E endpoint is unused.** `/api/reports/schedule-e` still exists, but the app
   uses `/api/reports/tax-summary` for every form.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Reuse the bulk rule lookup (`forPeriod`) when checking categories | Removes nearly all of cost 1 | Must keep the same error checks at the start and end of the year |
| Let the user choose when a tax treatment change starts | Fixes cost 3 for corrections made late | Needs rules for changing past years |
| Split a year at the change and report each part | Supports real mid-year changes | Harder to present and to check |
| Remove the Schedule E endpoint and its hook | Less code to maintain | Confirm that no script calls it |
