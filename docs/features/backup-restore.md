# Backup and Restore

[← Feature specs](README.md)

**Goal:** keep a recent encrypted copy of all data in the user's own OneDrive, and make restoring one
safe.

## How it works

**Backup** runs once a day while the app is open, when the user asks, before a restore, and before a
database upgrade:

1. Every table is exported from one consistent snapshot and read back to check it.
2. The file is encrypted and uploaded.
3. Bookie downloads it again and compares hashes. A copy that does not match is deleted.
4. All but the newest 30 encrypted backups are removed. Backups made before an upgrade are kept.

Backups are skipped until the user has saved the backup key and connected Outlook. The backup before an
upgrade needs only the key: it waits on disk until it can be uploaded.

**Restore** needs no restart:

1. Bookie decrypts and checks the file, blocks changes, and waits for running jobs to finish.
2. It makes a safety backup.
3. In one transaction, it rebuilds the database as it was when the backup was made, loads the data,
   checks it, and upgrades it to the current version.

See [data lifecycle](../architecture/data-lifecycle.md#restore) for the details.

## Code

| Part | File |
| --- | --- |
| Schedule and entry points | `datalifecycle/backup/BackupService.java` |
| Backup before an upgrade | `datalifecycle/backup/PreMigrationBackup.java` |
| Upload, check, list and remove | `datalifecycle/backup/BackupStorageOperations.java` |
| Restore steps | `datalifecycle/backup/BackupRestoreCoordinator.java` |
| Export and import | `datalifecycle/portable/PortableBackupExporter.java`, `datalifecycle/portable/PortableBackupImporter.java` |
| Rebuilding an older schema | `datalifecycle/portable/SchemaMigrations.java` |
| Page | `pages/Backup.jsx`, `hooks/useRestoreBackup.js`, `hooks/useBackupKey.js` |

## Constraints

- A failed restore must leave the current data unchanged.
- Every backup made at database version 24 or later must stay restorable, so released migrations and
  the way rows are hashed cannot change.
- An upload counts only after it has been read back and matches.
- The key stays in the operating system's secret store, and the user must save it before relying on
  backups.
- Checking whether a backup is due must not wake a paused database.

## Costs and limits

1. **Every backup is complete.** The full file is uploaded and then downloaded, even if nothing has
   changed since the last one.
2. **Export and import hold every row in memory.**
3. **Restore safety copies count towards the 30.**
4. **A failed scheduled backup is only logged.** The next automatic try is a day later, or at the next
   start.
5. **Opening the Backup page lists six folders**, one after another.
6. **Each computer tracks its own last backup**, so two computers in use make two backups a day.
7. **`.sql` backups from the old local database cannot be restored.** They can only be deleted.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Skip a backup when the data has not changed | Fewer transfers, and 30 copies cover more time | Needs a reliable way to detect change, and still needs a periodic full backup |
| Keep daily, weekly and monthly copies | Longer history for the same storage | More complex cleanup rules, which must be tested carefully |
| Write rows to the file as they are read | Lower memory use | Changes how the file is built; the format must stay readable by older versions |
| Show the last successful backup and any failure in the app | Users notice when backups stop | Small change; the time is already stored |

## Decisions

- **2026-12-25: Rebuild old schemas from the released scripts, in one transaction.** Backups used to
  restore only into the exact version that made them, so any upgrade made all of them useless.
  Upgrading a copy first was rejected: the free offer has no spare database to do it in.
- **2026-12-25: Back up before every upgrade, and stop if that fails.** An upgrade is the most likely
  time to need a backup.
- **2026-12-25: Skip the startup backup within a day of the last one.** Each start woke the database
  and read every row.
- **2026-12-25: Drop the restore of `.sql` files** together with the local H2 database.
