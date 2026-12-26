# Bookie Major Flow Sequence Diagrams

These Mermaid sequence diagrams cover the system's major end-to-end flows. They emphasize transaction
boundaries, explicit user confirmation, asynchronous execution, and failure-safe restore behavior.

## Desktop Startup and Supervision

```mermaid
sequenceDiagram
  actor User
  participant Tauri as Tauri host
  participant Backend as Spring Boot
  participant DB as Azure SQL
  participant UI as React WebView
  participant Supervisor as Backend supervisor

  User->>Tauri: Launch Bookie
  Tauri->>Tauri: Enforce single instance
  alt backend is not already available
    Tauri->>Backend: Spawn bundled runtime
  end
  opt migrations are pending and the backup key is confirmed
    Backend->>DB: Export every table
    Backend->>Backend: Check, encrypt and keep the backup in the data directory
    Note over Backend: If this fails, stop without upgrading
  end
  Backend->>DB: Flyway migrate, Hibernate validates the schema
  Tauri->>Backend: Check the port until it answers
  Backend-->>Tauri: Ready
  Tauri->>UI: Show main window
  Tauri->>Supervisor: Start release-mode supervision

  loop every 5 seconds
    Supervisor->>Backend: Check owned child process
    alt unexpected exit
      Supervisor->>Backend: Restart, up to bounded retry limit
    end
  end
```

## AI Proposal and Explicit Save

```mermaid
sequenceDiagram
  actor User
  participant UI as Agent page
  participant Agent as AgentController / AgentService
  participant LLM as LLM gateway
  participant Catalog as Catalog + classification
  participant API as TransactionController (/api/v2/transactions)
  participant Ledger as LedgerTransactionService
  participant DB as Azure SQL

  User->>UI: Describe a transaction
  UI->>Agent: POST /api/agent/transaction
  Agent->>LLM: Extract neutral transaction fields
  LLM-->>Agent: Direction, amount, date, description, counterparty
  Agent->>Catalog: Resolve stored activity, category, property, counterparty
  Catalog-->>Agent: Proposed classification + ambiguity flag
  Agent-->>UI: Editable proposal
  UI-->>User: Show proposal without saving

  User->>UI: Review, edit, and click Save
  UI->>API: POST /api/v2/transactions (activityId, neutralCategoryId)
  API->>Ledger: create(input)
  rect rgb(235, 248, 235)
    Note over Ledger,DB: One database transaction
    Ledger->>Catalog: Resolve and validate activity/category/direction/counterparty
    Ledger->>DB: Insert financial transaction + import reference + attachment
    Ledger->>Catalog: Record confirmed classification history
  end
  API-->>UI: Saved transaction
  UI->>UI: Invalidate transactions, inbox, and report queries
```

## Automated Intake Discovery and Parsing

```mermaid
sequenceDiagram
  participant Import as AutoImportService
  participant Graph as Microsoft Graph
  participant Intake as Outlook/receipt intake service
  participant DB as Durable inbox + background_jobs
  participant Worker as DurableBackgroundJobWorker
  participant Parser as EmailParserService
  participant LLM as LLM gateway
  participant UI as Review queue

  Note over Import: Once after startup, or on Check for new items
  Import->>Graph: List watched emails and configured receipt folders
  Graph-->>Import: Candidate messages, attachments, and files
  loop each unseen target within the run's limit
    Import->>Intake: Queue source identity
    rect rgb(235, 248, 235)
      Note over Intake,DB: One database transaction
      Intake->>DB: Create or reuse inbox item by (origin, source id)
      Intake->>DB: Persist artifacts and PARSE_* background_jobs row
    end
    Intake->>Worker: Post-commit kickoff hint (async listener; may be lost)
  end

  Worker->>DB: claimDue (stamp lease_owner + lease_expires_at)
  Worker->>Parser: Fetch and parse source
  Parser->>Graph: Read immutable email/attachment or receipt bytes
  Parser->>LLM: Extract neutral financial fields
  LLM-->>Parser: Structured suggestion
  Parser->>DB: Verify lease_owner and persist READY proposal or visible failure
  Worker->>DB: finish(jobId, leaseOwner, outcome)
  Parser-->>UI: SSE inbox-updated (/api/v2/inbox/events)
  Note over UI,DB: Poll-while-transient is the fallback if SSE is missed
```

## Review Queue Save and External Synchronization

```mermaid
sequenceDiagram
  actor User
  participant UI as Review queue
  participant Controller as InboxController
  participant Save as InboxCommandService
  participant Ledger as LedgerTransactionService
  participant Inbox as Durable inbox/job store
  participant Worker as DurableBackgroundJobWorker
  participant Graph as Graph / OneDrive

  User->>UI: Correct direction, activity, category, and details
  User->>UI: Click Save (or Save selected in Review Queue)
  UI->>Controller: POST /api/v2/inbox/{id}/save (or /batch-save per-item REQUIRES_NEW)
  Controller->>Save: save(id, command)
  rect rgb(235, 248, 235)
    Note over Save,Inbox: One database transaction
    Save->>Ledger: createFromInbox (validate, insert transaction; never files a receipt)
    Save->>Inbox: Mark item SAVED and persist MOVE_OUTLOOK / MOVE_RECEIPT job
  end
  Save-->>Worker: After commit, the async kickoff listener starts the job drain
  Save-->>UI: Return saved inbox item
  UI->>UI: Refresh inbox, transactions, and reports

  Worker->>Inbox: claimDue(MOVE_OUTLOOK / MOVE_RECEIPT)
  Worker->>Graph: Move Outlook message, move AppFolder receipt, or copy external-folder receipt into Apps/Bookie/{year}
  alt remote effect succeeds or is already complete
    Worker->>Inbox: finish -> COMPLETED, external sync SUCCEEDED
  else retryable provider failure
    Worker->>Inbox: finish -> AVAILABLE with 3^n backoff + visible error
  else ambiguous or unsafe outcome
    Worker->>Inbox: finish -> TERMINAL (MANUAL_REVIEW)
  end
```

## Manual Receipt Filing

```mermaid
sequenceDiagram
  actor User
  participant UI as Transaction form
  participant API as TransactionController
  participant Ledger as LedgerTransactionService
  participant Filing as ReceiptFilingListener (intake)
  participant Jobs as background_jobs
  participant Worker as DurableBackgroundJobWorker
  participant OneDrive

  User->>UI: Save an expense with origin RECEIPT and an attachment
  UI->>API: POST /api/v2/transactions
  API->>Ledger: create(input)
  rect rgb(235, 248, 235)
    Note over Ledger,Jobs: One database transaction
    Ledger->>Ledger: Insert transaction + attachment, record classification
    Ledger->>Filing: Publish TransactionRecorded (synchronous @EventListener)
    Filing->>Jobs: Insert inbox-less MOVE_RECEIPT job (source_external_id, target_year)
  end
  API-->>UI: Saved transaction (receipt may not be filed yet)
  Filing-->>Worker: After commit, BackgroundJobQueued starts the job drain
  Worker->>Jobs: claimDue(MOVE_RECEIPT)
  Worker->>OneDrive: Move file into the tax-year folder (idempotent)
  alt move succeeds
    Worker->>Jobs: finish -> COMPLETED
  else transient failure
    Worker->>Jobs: finish -> AVAILABLE with 3^n retry backoff
  end
```

Only the manual create path publishes `TransactionRecorded`; a rolled-back create records and files
nothing. An inbox receipt save records the transaction without the event; its durable
`MOVE_RECEIPT` job moves the file after commit (see above).

## Reporting

```mermaid
sequenceDiagram
  actor User
  participant UI as Dashboard / Tax Report
  participant API as ReportController
  participant Service as ReportService
  participant Query as UnifiedLedgerReportQuery
  participant Policy as ReportPolicyResolver

  User->>UI: Open report or change filters
  UI->>API: GET /api/reports/cashflow or /tax-summary
  API->>Service: Request period + owner/activity filters
  Service->>Query: Query immutable aggregate totals
  Query->>Query: Aggregate active financial_transactions
  Query-->>Service: Totals by activity/category
  Service->>Policy: Load the categories and lines of the tax form (tax-summary only)
  Policy-->>Service: Form lines, or an error if the form has no rules
  Service-->>API: Cashflow or tax-summary result
  API-->>UI: Authoritative server-side report
```

## Backup Restore

```mermaid
sequenceDiagram
  actor User
  participant UI as Backup page
  participant Restore as BackupRestoreCoordinator
  participant OneDrive
  participant Jobs as IntakeDrainer
  participant Importer as PortableBackupImporter
  participant DB as Azure SQL

  User->>UI: Choose a backup and confirm
  UI->>Restore: POST /api/backup/restore/{fileId}
  Restore->>OneDrive: Check the item and download it
  Restore->>Importer: Decrypt, verify, check the version can be restored
  Restore->>Restore: Block changes (423)
  Restore->>Jobs: Wait for running jobs
  Restore->>OneDrive: Upload and verify a safety backup
  Restore->>Importer: Import
  rect rgb(235, 248, 235)
    Note over Importer,DB: One database transaction
    Importer->>DB: Drop tables, rebuild them at the backup's version
    Importer->>DB: Insert rows, compare hashes and totals
    opt backup is from an earlier version
      Importer->>DB: Apply later migrations, check nothing was lost
    end
    Importer->>DB: Check the tables, move identities past used IDs
  end
  alt any step fails
    DB-->>Restore: Roll back, data unchanged
  end
  Restore->>Restore: Allow changes again
  Restore-->>UI: Result
  UI->>UI: Reload all data
```
