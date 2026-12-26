# Feature Specs

[← Architecture index](../../ARCHITECTURE.md)

One file per feature: what it is for, how it works today, what must not break, what it costs, and
other ways to build it. Read one before changing how a feature works.

[`PRODUCT.md`](../../PRODUCT.md) says what Bookie does, and
[`docs/architecture/`](../architecture/) holds the detailed contracts. These files link to both
instead of repeating them.

## Features

| Feature | Where in the app | Main cost or limit today |
| --- | --- | --- |
| [Email intake](email-intake.md) | Emails; Settings → Email Sync | Every page of the email list rescans the whole year in Outlook |
| [Receipts](receipts.md) | Transactions → Receipts; Settings → Receipt Storage | Every listing walks every year folder in OneDrive |
| [Statement import](statement-import.md) | Review Queue, Income and Expenses | Rows always get the default category |
| [Financial Assistant](assistant.md) | Financial Assistant | Each message is handled alone, so follow-up answers lose their context |
| [Classification](classification.md) | Behind intake; rules on Activities and Counterparties | One conflicting keyword cancels a well-established match |
| [Review Queue](review-queue.md) | Transactions → Review Queue | Any change reloads the whole queue |
| [Ledger](ledger.md) | Transactions → Income and Expenses | Loads a whole year and filters in the browser |
| [Reconciliation](reconciliation.md) | Reconciliation | One failed request hides the whole page |
| [Dashboard](dashboard.md) | Dashboard | Loads the same transactions twice |
| [Tax Report](tax-report.md) | Tax Report | A changed tax treatment also changes past years |
| [Catalog](catalog.md) | Properties, Activities, Counterparties | Duplicate counterparties cannot be merged |
| [Backup and restore](backup-restore.md) | Backup | Every backup is a full upload and a full download |
| [Desktop app](desktop-app.md) | Startup, tray; Settings → Application | A hung backend is not noticed |

## How to use these files

1. Pick a feature and read its **Constraints** first. An option that breaks one needs a product
   decision, not just a code change.
2. Measure before choosing. The costs listed are call and query counts read from the code; none
   have been timed.
3. Compare the **Options to review**. They are ideas, not approved plans.
4. After a change ships, update the flow, delete the cost it fixed, and add a **Decisions** entry
   saying what was chosen and why.

Query counts matter because every query is a network round trip to Azure SQL. When queries run matters
more: any query while the app is idle wakes the paused database for at least 15 minutes. See
[the free allowance](../architecture/data-lifecycle.md#keeping-within-the-free-allowance).

## File layout

Backend paths are relative to `backend/src/main/java/com/bookie/`, and frontend paths to
`frontend/src/`, unless they start with another top-level folder.

```markdown
# Feature name

[← Feature specs](README.md)

**Goal:** one sentence on what the user gets.

## How it works
Numbered steps, in the order they happen.

## Code
Table of the files to open first.

## Constraints
What any new approach must keep true.

## Costs and limits
Numbered facts that the code confirms.

## Options to review
Table: option, what it improves, what it costs or risks.

## Decisions
Only when a choice has been made: date, choice and reason.
```
