# Backup and Restore

[← Feature specs](README.md)

**Goal:** keep a recent encrypted copy of all data in the user's own OneDrive, and make restoring one
safe.

## How it works

**Backup** runs at startup, once a day while the app is open, and when the user asks:

1. Every table is exported from one consistent snapshot and read back to check it.
2. The file is encrypted and uploaded.
3. Bookie downloads it again and compares hashes. A copy that does not match is deleted.
4. All but the newest 30 encrypted backups are removed.

Scheduled backups are skipped until the user has saved the backup key and connected Outlook.

**Restore** of an encrypted backup needs no restart:

1. Bookie decrypts and checks the file, blocks changes, and waits for running jobs to finish.
2. It makes a safety backup, then replaces all data in one transaction.

Older `.sql` backups are restored into a separate database first and need a restart. See
[data lifecycle](../architecture/data-lifecycle.md#backup-restore-safety).

## Code

| Part | File |
| --- | --- |
| Schedule and entry points | `datalifecycle/backup/BackupService.java` |
| Upload, check, list and remove | `datalifecycle/backup/BackupStorageOperations.java` |
| Restore steps | `datalifecycle/backup/BackupRestoreCoordinator.java` |
| Export and import | `datalifecycle/portable/PortableBackupExporter.java`, `datalifecycle/portable/PortableBackupImporter.java` |
| Older `.sql` restore | `datalifecycle/restore/ShadowRestoreService.java`, `datalifecycle/restore/RestoreBootstrap.java` |
| Page | `pages/Backup.jsx`, `hooks/useRestoreBackup.js` |

## Constraints

- A failed restore must leave the current data unchanged.
- Encrypted backups must restore into both H2 and Azure SQL.
- An upload counts only after it has been read back and matches.
- The key stays in the operating system's secret store, and the user must save it before relying on
  backups.
- Checking whether a backup is due must not wake a paused Azure SQL database.

## Costs and limits

1. **Every backup is complete.** The full file is uploaded and then downloaded, even if nothing has
   changed since the last one.
2. **Export holds every row in memory** before writing the file.
3. **Each start makes a backup**, so opening the app often uses up the 30 kept copies faster. Restore
   safety copies count towards the 30 too.
4. **A failed scheduled backup is only logged.** The next automatic try is a day later, or at the next
   start.
5. **Opening the Backup page lists six folders**, one after another.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Skip a backup when the data has not changed | Fewer transfers, and 30 copies cover more time | Needs a reliable way to detect change, and still needs a periodic full backup |
| Keep daily, weekly and monthly copies | Longer history for the same storage | More complex cleanup rules, which must be tested carefully |
| Write rows to the file as they are read | Lower memory use | Changes how the file is built; the format must stay readable by older versions |
| Show the last successful backup and any failure in the app | Users notice when backups stop | Small change; the result needs to be stored |
