# Bookie

A household income and expense tracking desktop app built with Spring Boot, React, and Tauri.

## Contributor Docs

- `PRODUCT.md` for product scope, core user workflows, trust invariants, and non-goals
- [DESIGN.md](DESIGN.md) for UI standards and paired light/dark examples
- `AGENTS.md` for coding-agent rules and the documentation checklist, with style and testing rules in
  `backend/AGENTS.md` and `frontend/AGENTS.md`
- `ARCHITECTURE.md` for the architecture overview, conventions, and environment variables, with
  detailed topic docs under `docs/architecture/`
- [docs/features/](docs/features/README.md) for how each feature works, its constraints and known
  costs, and options to review

## Repo Layout

```
backend/              Spring Boot project (Gradle)
  src/main/java/
  src/main/resources/
  src/test/java/
frontend/             React + Vite + Tauri desktop app
  src/
  src-tauri/
diagrams/             Mermaid architecture, ERD, and major-flow sequences
docs/architecture/    Topic docs indexed from ARCHITECTURE.md
docs/features/        One spec per feature: flow, constraints, costs and options
```

## Tech Stack

- **Backend:** Spring Boot 4.2, Java 21, H2, JPA/Hibernate, Flyway
- **Frontend:** React 19, React Router, Vite
- **Desktop delivery:** Tauri 2
- **AI integrations:** GitHub Copilot SDK for assistant, email parsing, and OCR flows

## Prerequisites

- Java 21+
- Node.js 22 (see `frontend/package.json` `engines`)
- Rust toolchain (required for Tauri; on Windows also the Visual Studio C++ build tools)
- [uv](https://docs.astral.sh/uv/) (only for formatting the Python scripts)
- Docker (only for `./gradlew sqlServerTest`)

On Windows, `.\scripts\Install-BookieDevDependencies.ps1` installs these plus the 1Password and
GitHub Copilot CLIs with winget, skipping anything already installed. Preview with `-WhatIf`; leave
tools out with e.g. `-Skip Docker`.

## Configuration

Copy `.env.example` to `.env.local.properties` in the repository root (or `backend/`) and fill
values as needed. The backend imports that file at startup; it uses Spring properties format, so
`KEY=value` lines work as-is. `BOOKIE_DB_VENDOR` must still be set as a real environment variable,
because it selects the Spring profile before the file is read:

```bash
cp .env.example .env.local.properties
```

For stable Outlook token persistence in local dev, use a fixed backend data directory so every
restart uses the same H2 file:

```bash
export BOOKIE_DATA_DIR="$HOME/.bookie-dev"
```

Optional: set `BOOKIE_TOKEN_ENCRYPTION_KEY` (base64 32-byte key). If unset, Bookie reads the
Outlook token-cache key from the OS secret store (macOS Keychain or Windows Credential Manager,
`com.bookie.msal-token-cache:default`), creating it there on first use; an existing
`${BOOKIE_DATA_DIR}/token-cache.key` from older versions is still honored. Every machine sharing one
database (e.g. Azure SQL) must hold the same key, or the stored Outlook token fails with
`Failed to decrypt Outlook token cache`.

Reconnect Outlook after an upgrade adds Microsoft Graph permissions so the refreshed consent
includes them. By default Bookie requests `Mail.ReadWrite`, `Files.ReadWrite.AppFolder` (storing
backups and managed receipts inside OneDrive's `Apps/Bookie` app folder), and delegated
`User.Read`; read-only `Files.Read` is requested incrementally from **Settings** only when external
OneDrive receipt import folders are configured.

The unified ledger (`financial_transactions`) and durable inbox (`inbox_items`) are the only
financial read and write model; Flyway V20 retired the legacy expense, income and pending tables.
Flyway V22 lets a durable `MOVE_RECEIPT` job file a manually entered receipt without an inbox item,
and drops the short-lived Spring Modulith event registry (`EVENT_PUBLICATION`, V21) it replaces.
The intake worker is configured with:

| Variable | Default | Notes |
| --- | --- | --- |
| `BOOKIE_INTAKE_WORKER_ENABLED` | `true` | Set to `false` and restart to prevent worker startup |
| `BOOKIE_INTAKE_WORKER_ALLOWED_JOB_TYPES` | `TRANSLATE_OUTLOOK_ID,PARSE_OUTLOOK,PARSE_RECEIPT,MOVE_OUTLOOK,MOVE_RECEIPT` | Startup-immutable allowlist; empty disables all intake types |
| `BOOKIE_INTAKE_WORKER_INITIAL_DELAY_MS` | `5000` | Periodic outbox polling begins this long after Ready; post-Ready hints may run sooner |
| `BOOKIE_INTAKE_WORKER_POLL_INTERVAL_MS` | `5000` | Outbox poll interval |
| `BOOKIE_INTAKE_WORKER_MAX_JOBS_PER_POLL` | `10` | Maximum due `background_jobs` rows claimed per poll |
| `BOOKIE_INTAKE_WORKER_LEASE_SECONDS` | `300` | Lease duration in seconds before an unfinished `LEASED` job can be reclaimed |

The intake worker executes only allowlisted job types. Translation, parsing, and remote Outlook and
OneDrive moves are enabled by default; Outlook moves retain their parent-folder identity and replay
safeguards. Receipt moves verify the persisted SHA-256 checksum against the current remote
bytes before moving and are idempotent, so a repeated or replayed job cannot move the wrong file.
See `docs/architecture/financial-model.md` and `docs/architecture/automated-intake.md` for the
ledger and intake contracts.

Intake execution polls `background_jobs` directly via `DurableBackgroundJobWorker` and
`BackgroundJobService` (one worker, five-second poll; on-demand draining in `sqlserver` mode).
Retryable failures back off after **3, 9, 27, 81, 243, 729, 2187, 6561, 19683, and 59049 seconds**
(`3^n`) up to `max_attempts` (default 11), and expired `LEASED` jobs are reclaimed automatically.
Business-terminal and manual-review outcomes are not automatically retried. Save commits the
financial record and durable outbox row together; remote effects remain at-least-once, protected by
immutable identity, checksum, and destination-year guards.

Employers, vendors, tenants, and customers are **counterparties**, served at
`/api/counterparties` (types and keyword history under `/api/counterparties/types` and
`/api/counterparties/keywords`). V20 renamed the `payers*` tables to `counterparties*` in place,
so counterparty IDs are unchanged.

Optional backend local overrides:

```bash
touch backend/.env.local.properties
```

### Database: H2 or Azure SQL

Bookie stores data in a local H2 file by default. It can instead use an Azure SQL Database (the
free serverless offer is enough for a single user):

| Variable | Default | Notes |
| --- | --- | --- |
| `BOOKIE_DB_VENDOR` | `h2` | `h2` or `sqlserver`; any other value fails startup. Must be a real environment variable |
| `BOOKIE_DB_URL` | _(none)_ | `sqlserver` only; must contain `encrypt=true` and must not trust the server certificate |
| `BOOKIE_DB_USERNAME` | _(none)_ | `sqlserver` only; a contained database user |

The SQL Server password is read only from the OS secret store, never from the environment: the
macOS Keychain (`security add-generic-password -s com.bookie.sqlserver -a <username> -w`) or Windows
Credential Manager (`cmdkey /generic:com.bookie.sqlserver:<username> /user:<username> /pass`). In `sqlserver` mode intake runs on demand and auto-import runs at startup or from the
Inbox's **Check for new items** button, so the database can pause while the app is idle. Follow the
migration runbook in `docs/architecture/data-lifecycle.md` to move existing data without loss.

Where to set the variables:

- **Terminal** (`npm run dev:tauri`, `./gradlew bootRun`): the backend inherits your shell
  environment, so export them in `~/.zshrc` or the launching shell. If `BOOKIE_DB_VENDOR` is
  missing, Bookie silently starts on the local H2 file instead.
- **IntelliJ**: add them to the `Bookie Backend` run configuration's environment variables, which
  the `Bookie` compound also uses. Enter the URL as one `BOOKIE_DB_URL` value without quotes;
  pasting a whole `KEY=value;...` string splits the JDBC URL at its semicolons into separate,
  broken variables. Keep these edits local: the `.run/` files are committed, so don't commit your
  server hostname with them.
- **Windows, from 1Password**: with the 1Password CLI (`op`) signed in and the settings stored in a
  `Bookie` vault (items `Bookie Azure SQL`, `Bookie Outlook App`, `Bookie Backup Key`, and
  `Bookie Token Cache Key` whose `password` field holds the base64 32-byte token key), run
  `.\scripts\Set-BookieLocalConfig.ps1`. It writes the connection and Outlook settings to
  `.env.local.properties` (readable only by you), sets `BOOKIE_DB_VENDOR` as a user environment
  variable, and stores the SQL password, backup key and Outlook token-cache key in Credential
  Manager.

Backups go to OneDrive inside Bookie's app folder (`Apps/Bookie/backups`, with legacy
`bookie/backups` files still listed read-only when accessible). Across both `h2` and `sqlserver`, Bookie writes an
AES-256-GCM encrypted portable archive (`.bookiebak`, restorable into either vendor) at startup,
once a day while running, and on demand from **Backups**, keeping the newest 30 (older H2 `.sql`
backups remain restorable through shadow restore). The backup key lives in the macOS Keychain or
Windows Credential Manager (`com.bookie.backup-key`, account `default`); use the same key on every
machine that shares the database, and save and confirm it from the **Backups** page before relying
on encrypted backups, because they cannot be restored without it.

## Running

### Backend only

```bash
cd backend
./gradlew bootRun
```

Backend serves APIs at `http://localhost:48763`.

### Frontend (browser dev mode)

```bash
cd frontend
npm install
npm run dev
```

Vite runs at `http://localhost:5173` and proxies `/api` to `http://localhost:48763`.

### Desktop app (Tauri)

```bash
cd frontend
npm install
npm run dev:tauri
```

Tauri starts the backend and Vite dev server, waits for backend readiness, and opens the app window.

In IntelliJ and VS Code, the `Bookie` compound run configuration starts `Bookie Backend` (built and
debuggable from the IDE) alongside `Bookie Tauri Dev` (VS Code: `Tauri Dev`), which runs `npm run dev:tauri:ide`. That script
(`scripts/tauri-dev-ide.mjs`) adds `~/.cargo/bin` (and Homebrew's bin directories on macOS) to the
inherited `PATH`, because IDEs launched outside a login shell often can't find `cargo`. It then
applies `src-tauri/tauri.ide.conf.json` so Tauri starts only Vite and waits for the IDE's backend,
instead of launching a second backend via `gradlew bootRun` that would contend for the H2 file lock
and `build/classes`.

In VS Code, both `Bookie` and `Bookie Web` run Gradle `classes` before launching `Bookie Backend`.
The debugger uses Gradle's classes and resources instead of `bin/main` so Spring can read request
parameter names. Restart the launch after backend changes to recompile them.

### Restoring a backup

The Backups page restores into an isolated shadow database first. It validates the backup with
Flyway and lossless integrity checks, then the packaged Tauri app restarts its managed backend to
atomically activate the candidate while retaining the previous database for rollback. Browser and
development modes cannot own the backend process; when prompted, stop the backend fully and start it
again. Never copy a backup over the live H2 file while Bookie is running.

Encrypted portable archives (`.bookiebak`) restore in place in either vendor, without a restart:
Bookie first takes a safety backup, then replaces all data and validates it. See
`docs/architecture/data-lifecycle.md` for details and the Azure SQL migration runbook.

## Tests

### Backend

```bash
cd backend
./gradlew test       # fast suite (also writes build/reports/jacoco/test/jacocoTestReport.xml)
./gradlew slowTest   # timer/poll-driven integration tests (@Tag("slow"))
./gradlew check      # both, plus formatting checks
./gradlew llmTest    # on-demand real-LLM smoke tests (@Tag("llm"))
./gradlew sqlServerTest  # SQL Server parity tests (@Tag("sqlserver"), needs Docker)
```

The fast suite includes the module-boundary check: `ModuleBoundaryTest` runs Spring Modulith's
`ApplicationModules.verify()` against each module's declared dependencies plus ArchUnit layer rules
(`./gradlew test --tests 'com.bookie.architecture.*'`).

### Frontend

```bash
cd frontend
npm run lint
npm test
npm run typecheck
cd src-tauri && cargo test --lib
```

Released migration checks can be run without a database:

```bash
cd backend
python3 scripts/verify_released_migrations.py
python3 -m unittest scripts/test_verify_released_migrations.py
```

### Documentation

CI rejects Markdown that links to a missing file or heading, or names a source file that does not
exist. To check locally, run from the repository root:

```bash
python3 scripts/check_docs.py
python3 -m unittest scripts/test_check_docs.py
```

## Formatting

CI rejects unformatted code. To fix formatting locally, run from the repository root:

```bash
(cd backend && ./gradlew spotlessApply)       # Java and Gradle (needs JDK 21)
(cd frontend && npm run format)               # JS, TS, CSS, HTML, JSON and YAML, repo-wide
(cd frontend/src-tauri && cargo fmt)          # Rust
uvx ruff@0.17.8 format                        # Python (needs uv)
pwsh scripts/Format-PowerShell.ps1 -InstallAnalyzer  # PowerShell
```

## API Contract

- OpenAPI JSON: `http://localhost:48763/v3/api-docs`
- Swagger UI: `http://localhost:48763/swagger-ui/index.html`
- Error envelope: `{ "code": "...", "message": "...", "details": { ... } }`
- Regenerate `frontend/src/generated/api` offline without a running server:
  ```bash
  cd backend && ./gradlew test --tests com.bookie.architecture.OpenApiSpecExportTest
  cd ../frontend && npm run generate:api:spec
  ```

## Diagrams

- [Architecture](diagrams/architecture.md)
- [Entity relationships](diagrams/erd.md)
- [Major flow sequences](diagrams/sequence-diagrams.md)

## Releasing the Desktop App

Releases are built and published by `.github/workflows/release.yml`, triggered by pushing a
`v*.*.*` tag:

```bash
# 1. Bump the version in frontend/src-tauri/tauri.conf.json, commit it.
# 2. Tag and push:
git tag v0.2.0
git push origin v0.2.0
```

For each OS (macOS, Windows, Linux) the workflow:

1. Builds the backend into a self-contained native app-image via `jpackage` (bundled JRE, no
   system Java required) — see `backend/build.gradle`'s `jpackageImage` task and
   `frontend/scripts/prepare-backend-runtime.mjs`.
2. Builds the Tauri app, bundling that app-image as a resource so the desktop app can start the
   backend without any external dependencies.
3. Signs the update artifact and creates a **draft** GitHub Release with installers for every
   platform plus `latest.json` (used by the in-app updater).

Review the draft release on GitHub and publish it manually — nothing is public until then. Once
published, existing installs find the update when the user clicks **Check for Updates** in Settings,
using the endpoint in `tauri.conf.json`'s `plugins.updater.endpoints`.

Required repo secret: `TAURI_SIGNING_PRIVATE_KEY` (the Tauri updater signing private key;
generate a keypair with `npx tauri signer generate` and set the public key in
`tauri.conf.json`'s `plugins.updater.pubkey`). If the private key has a password, also set
`TAURI_SIGNING_PRIVATE_KEY_PASSWORD`.
