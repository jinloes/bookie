# Bookie Product Overview

Bookie is a household financial-activity tracking desktop application for Windows, macOS, and Linux. It helps a household capture, classify, reconcile, and summarize income and
expenses across rental properties, employment, self-employment, and unclassified activity — without
handing bank credentials to third-party aggregators or auto-committing unreviewed AI output.

For technical architecture, module boundaries, schemas, and API contracts, see
[`ARCHITECTURE.md`](ARCHITECTURE.md). For how each feature works today, its costs, and other ways to
build it, see [`docs/features/`](docs/features/README.md).

## Target User & Operating Model

- **Single-household desktop app:** Built for one household's financial records, packaged as a
  standalone desktop app. The data lives in the household's own Azure SQL database (the free offer is
  enough), so several of their computers can share it. Bookie needs an internet connection.
- **Optional Microsoft 365 integration:** Connects to Outlook and OneDrive for automated email and
  receipt intake, post-save filing, and encrypted cloud backups, while remaining usable manually
  when disconnected.

## Core Domain Concepts

- **Household Members & Activities:** Every transaction belongs to a financial activity owned by a
  household member. Each activity pairs an activity type (`Rental`, `Employment`,
  `Self-Employment`, or system `Needs Classification`) with one tax treatment (`Schedule E`,
  `Schedule C`, `W-2`, or `None`) that applies to every year.
- **Properties:** Each rental property owns a dedicated Schedule E rental activity. Property
  attribution on transactions always derives from the selected rental activity rather than a
  separate property field.
- **Categories:** Neutral income and expense categories are filtered to those compatible with the
  chosen activity and direction, then mapped by reporting policy to tax-prep report lines without
  locking historical transactions to a single tax form.
- **Counterparties:** Unified directory of employers, vendors, tenants, customers, and other
  payers/payees, with aliases, account identifiers, and learned activity-scoped keyword hints.

## Core Workflows & Workspace Surfaces

### 1. Capture & Intake

- **Outlook Emails:** Discovery at startup and on request from watched mail folders (optionally pinned to an
  activity, or filtered to rental-tagged mail) plus manual selection on **Emails**.
- **OneDrive Receipts:** Discovery at startup and on request from an unfiled OneDrive folder plus manual
  PDF/image upload and OCR/text parsing under **Transactions → Receipts**.
- **Statement Uploads:** Deterministic import of **Venmo CSV** and **Bank / Credit-Card OFX/QFX**
  statements from the Review Queue, Income, or Expenses tabs with direction filtering (`Both`,
  `Income only`, `Expenses only` — raw OFX/QFX files and bank credentials are never stored).
- **Financial Assistant:** Natural-language prompt entry on **Financial Assistant** that drafts an
  editable income or expense proposal.
- **Manual Ledger Entry:** Direct creation and editing of finalized **Expenses** and **Income**
  under **Transactions**, including optional receipt attachments filed into tax-year OneDrive
  folders.

### 2. Review & Classification (`Transactions → Review Queue`)

- All automated and imported items land in the **Review Queue** as editable proposals before
  touching the ledger.
- Activity, category, and counterparty proposals are resolved deterministically from folder
  context, confirmed activity-scoped keyword history, or rental-property matches; unresolved or
  conflicting evidence stays on `Needs Classification` with an explicit ambiguity warning.
- Users check each item against the email or receipt it came from, edit it, and **Save** it
  individually or in multi-select batches (**Select ready**, **Save selected**, **Dismiss selected**)
  to commit ledger transactions (queuing post-save Outlook folder moves or OneDrive tax-year receipt
  filing). They can also **Read again** a source item, retry one that could not be read, or
  **Dismiss** non-financial items. An item on `Needs Classification` needs a real activity before it
  can be saved.

### 3. Reconciliation (`Reconciliation`)

- Highlights unlinked OneDrive receipts, saved ledger transactions still on `Needs Classification`,
  and ready or failed Review Queue items so missing or unreviewed records are caught before
  tax-season reporting.

### 4. Reporting (`Dashboard` & `Tax Report`)

- **Dashboard:** Saved cashflow (income, expenses, net cashflow, monthly trends, and per-activity
  totals) filterable by period, household member, and activity, with CSV export. The Review Queue
  link counts ready proposals across the whole household, independent of those filters. Proposals
  are excluded from cashflow until saved.
- **Tax Report:** Annual Schedule E, Schedule C, and W-2 employment summaries grouped by activity
  and income/expense category with report-line labels, filterable by tax year, household member, and
  activity, with CSV export for tax preparation.

### 5. Catalog, Backups & Settings (`Properties`, `Activities`, `Counterparties`, `Backup`, `Settings`)

- Manage rental properties, household members, financial activities, counterparties, and learned
  auto-match keyword associations (inspectable and deletable on Properties, Activities, and
  Counterparties).
- **Backup:** AES-256-GCM encrypted backups to OneDrive, daily, on demand and before every database
  upgrade. Backups from earlier versions stay restorable, a safety backup is made first, and a failed
  restore changes nothing.
- **Settings:** Configure Outlook connection, watched mail folders, post-save mail archive folder,
  OneDrive receipt folders, and desktop app updates.

## Product & Trust Invariants

1. **Human confirmation before ledger writes:** AI extraction, email/receipt parsing, and statement
   imports only create editable proposals or Review Queue items — never finalized ledger records
   without an explicit user **Save**.
2. **Deterministic classification, visible uncertainty:** Untrusted source text is used strictly to
   extract raw fields. Counterparties, activities, and categories are matched deterministically, and
   ambiguous items remain on `Needs Classification` rather than guessing or leaking classifications
   across activities.
3. **Lossless catalog lifecycle:** Deleting a property or counterparty never deletes ledger
   transactions or inbox items; affected records are safely reclassified to `Needs Classification`
   or detached.
4. **Ledger durability over external sync:** Saving a transaction commits the financial record
   first; Outlook mail moves and OneDrive receipt moves run asynchronously, verify identity and file
   checksums before mutating user storage, and surface sync failures for retry without losing saved
   transactions.
5. **Privacy and user-owned secrets:** No third-party bank aggregators or stored bank logins;
   credentials and encryption keys live in the OS secret store, and encrypted backups require a
   user-confirmed key.

## Explicit Non-Goals

- **Not tax-filing or tax-advice software:** Organizes records and produces cashflow, Schedule E,
  Schedule C and W-2 summaries for tax prep; does not compute tax liability, depreciation schedules,
  or file returns.
- **Not a multi-tenant SaaS:** Built for a single household's trusted desktop workflow, not
  multi-organization tenancy, role-based access control, or public web hosting.
- **Not a live bank-feed or payment product:** Does not integrate with Plaid/aggregators, track
  live account balances, or move money.
- **Not double-entry accounting:** Tracks directional income and expense cashflow per activity and
  category rather than chart-of-accounts journals and balance sheets.
