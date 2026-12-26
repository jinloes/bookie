# Data Lifecycle

[← Architecture index](../../ARCHITECTURE.md)

Bookie keeps all data in one Azure SQL database. Unit tests use in-memory H2 with a test-only schema;
the app itself cannot run on it.

## Database Migrations

[Flyway](https://flywaydb.org) owns the schema. `spring.jpa.hibernate.ddl-auto=validate` only checks
that the entities match it.

- Scripts live in `backend/src/main/resources/db/migration-sqlserver/`, named
  `V{n}__{description}.sql`, and start at the `V24__sqlserver_baseline.sql` baseline.
  `baseline-on-migrate` is off, so a new database must be empty.
- Released scripts never change. CI rejects editing, deleting or renaming one, and allows new ones.
  Restore depends on this too: it rebuilds old schemas from these scripts. Never bypass a mismatch
  with `flyway repair` or by editing history. See
  [`backend/MIGRATIONS.md`](../../backend/MIGRATIONS.md) for the rules and how to add one.
- `backend/src/test/resources/db/h2-test/` holds the unit-test schema: the end state of all
  migrations. `SqlServerSchemaParityTest` fails if its tables or system rows differ from SQL Server's.

| Version | What it does |
| --- | --- |
| V24 | Creates the whole schema and its system rows: household, activities, categories, tax rules, ledger, inbox, jobs and settings |
| V25 | Moves inbox items and keyword history from the old category table to `neutral_categories`, merges duplicate keyword rows, then drops the old category and history tables, the `background_jobs.execution_*` columns and the `jobrunr_*` tables. Leased jobs become available again |
| V26 | Fills in the tax form lines for the built-in Schedule C and W-2 categories |
| V27 | Drops the dated tax treatments (`activity_reporting_profile_assignments`), the second copy of learned property keywords (`email_keyword_property_history`) and the unused `inbox_items.legacy_source_type`. Stops if a current dated treatment differs from its activity |

V1 to V23 belonged to the local H2 database that Bookie used before. Its file, `bookiedb.mv.db` in
the data directory, is left alone but no longer read.

Do not write `ApplicationRunner` or `CommandLineRunner` beans to fix up the schema.

### Backup before an upgrade

`PreMigrationBackup` runs in place of Flyway's normal start. When a database already has a schema and
scripts are pending, it first writes an encrypted backup to
`<data dir>/pre-migration/bookie-before-v<new version>-<time>.bookiebak`. Outlook tokens cannot be
read this early, so `BackupService` uploads the file once the app has started, checks the upload, and
then deletes the local copy.

- If the backup fails, the upgrade does not run and Bookie does not start.
- If the backup key has not been confirmed yet, Bookie logs a warning and upgrades without a backup,
  because the user could not decrypt one.

## Backups

A **portable archive** is a versioned ZIP of every application table, read from one snapshot, then
read back and checked. It carries an integrity manifest: row counts, a hash of every row and column,
financial totals, and uniqueness and orphan checks. It is encrypted with AES-256-GCM (`.bookiebak`).

The key is in the OS secret store under service `com.bookie.backup-key`, account `default` (base64 of
32 bytes; on Windows the Credential Manager target `com.bookie.backup-key:default`). If none is
stored, the first backup creates one, so install the shared key before the first backup on another
machine. The Backup page shows the key once. Confirming it writes `backup-key-confirmed` in the data
directory, and no backup is made before that.

Backups run once a day while the app is open, when the user asks, before a restore and before an
upgrade. The time of the last one is kept in `<data dir>/last-backup`, so starting Bookie again within
24 hours neither reads the database nor uploads anything. A failed scheduled backup is retried after a
day, or at the next start.

OneDrive layout under `bookie/backups` in Bookie's app folder:

| Location | Contents | Pruning |
| --- | --- | --- |
| root | Daily and on-demand `bookie-*.bookiebak`; copies made before a restore, `bookie-safety-*.bookiebak`; `.sql` scripts of the old local database | Newest 30 `.bookiebak` kept; `.sql` never pruned |
| `pre-migration/` | Backups made before an upgrade, and from the move to Azure SQL | Never |
| `rollback/` | Old copies from switching databases | Never |

The `.sql` files are listed so they can be deleted. Bookie can no longer restore them.

## Restore

`POST /api/backup/restore/{fileId}` restores any `.bookiebak` made at V24 or later, including ones
written while Bookie used H2. It needs no restart:

1. Bookie downloads, decrypts and checks the archive. It refuses one that is damaged, older than V24,
   or from a newer version of Bookie.
2. It blocks changes: every request except `GET`, `HEAD` and `OPTIONS` gets 423 until the restore
   ends. It then waits for running jobs (`bookie.backup.drain-timeout`, five minutes).
3. It uploads a safety backup of the current data.
4. In **one transaction**, `PortableBackupImporter` drops the tables, rebuilds them at the archive's
   version with that version's scripts, loads the rows, and compares every row hash and total with
   the manifest. If the archive is older, it applies the later scripts and checks again that nothing
   was lost. The result must have exactly the tables this version of Bookie uses.
5. New rows get IDs above any used before the restore, and leased jobs become available again.

SQL Server rolls back table changes, so if any step fails, or Bookie stops halfway, the database is
exactly as it was. The block is held in memory and does not survive a restart. Restore does not touch
Flyway's history table, because the schema version is the same before and after.

## Database Connection

`database.properties` holds the Azure SQL settings, and `application.properties` imports it.

- `DatabaseConnectionPolicy` requires `encrypt=true`, rejects `trustServerCertificate=true` and sets
  `hostNameInCertificate=*.database.windows.net`.
- The password comes only from the OS secret store (`util.SecretStore`): Keychain service
  `com.bookie.sqlserver`, account = `BOOKIE_DB_USERNAME` on macOS, or the Credential Manager generic
  credential `com.bookie.sqlserver:<BOOKIE_DB_USERNAME>` (UTF-16LE secret) on Windows.
- The connection pool keeps no idle connections, so the database can pause. Connecting may take up to
  two minutes, so a paused database has time to resume.

### Keeping within the free allowance

The free offer gives 100,000 vCore-seconds a month. An awake database uses at least about 0.7 a second,
so that is about 40 hours. It pauses 15 minutes after the last query, so **every wake costs at least 15
minutes**. That is why nothing may query on a timer or on window focus unless work is unfinished:

- Jobs run only while there is work. See
  [automated intake](automated-intake.md#outbox-polling-leases-and-lifecycle).
- The hourly backup check reads only a local file.
- The app does not refetch on window focus, except for unfinished imports or an Outlook sign-in.

### Development database

`backend/dev-db/` has a throwaway SQL Server for development, so you never test against real data:

```bash
docker compose -f backend/dev-db/compose.yaml up -d
SPRING_PROFILES_ACTIVE=dev npm run dev:tauri   # from frontend/, or ./gradlew bootRun from backend/
```

The `dev` profile overrides the URL, user and data directory, whatever `.env.local.properties` says. It
also turns Outlook off, so test data cannot reach your real mail or backups. Without this profile,
Bookie uses your real database.

## Azure SQL Setup Runbook

**1. Create the database.**

- Create an Azure SQL Database with the **free offer** (General Purpose serverless), behaviour
  "auto-pause the database until next month" when the free allowance runs out, and collation
  `Latin1_General_100_CS_AS_SC` (case-sensitive; the tests use it too). Keep the admin login in a
  password manager; Bookie never uses it.
- Networking: public access only for **selected networks**, one firewall rule for your current home
  IPv4 address, **Allow Azure services and resources** off, minimum TLS **1.2**.
- In the Bookie database, as the admin, create the app's contained user with only these roles:

  ```sql
  ALTER DATABASE CURRENT SET ALLOW_SNAPSHOT_ISOLATION ON;
  CREATE USER bookie_app WITH PASSWORD = '<long generated password>';
  ALTER ROLE db_datareader ADD MEMBER bookie_app;
  ALTER ROLE db_datawriter ADD MEMBER bookie_app;
  ALTER ROLE db_ddladmin ADD MEMBER bookie_app;
  ```

**2. Connect Bookie.** Store the password and set the two variables as described in the
[README](../../README.md#database). The URL looks like
`jdbc:sqlserver://<server>.database.windows.net:1433;database=<db>;encrypt=true;loginTimeout=120`.
Bookie creates its tables at the first start.

**3. Turn on backups.** Connect Outlook, open **Backup**, choose **Show backup key**, save the key in
your password manager, and confirm it.

**Home IP changed.** Bookie fails to connect. Replace the firewall rule's address with the new IP in
the Azure portal; never widen it to a range or enable Azure services access.

**New computer.** Install the backup key (on macOS,
`security add-generic-password -s com.bookie.backup-key -a default -w`) and the database password
first, then confirm the key on **Backup**.

**Lost database.** Create a new one as in step 1 and connect it. The Outlook sign-in is stored in the
database, so connect Outlook again, install the backup key and confirm it, then restore the newest
backup. Azure's own point-in-time restore keeps seven days, but cannot restore into a free database.
