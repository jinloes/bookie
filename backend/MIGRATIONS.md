# Migration Safety

Released Flyway migrations never change. A user's database has already run them, and restoring an
older backup rebuilds its schema from the same scripts.

All migrations are in `src/main/resources/db/migration-sqlserver`, starting at the
`V24__sqlserver_baseline.sql` baseline. CI runs:

```bash
python3 scripts/verify_released_migrations.py
python3 -m unittest scripts/test_verify_released_migrations.py
./gradlew test sqlServerTest spotlessCheck
```

The guard checks two things:

- Every migration in `src/main/resources/db/migration-checksums.sha256` (currently V24) must match its
  checksum. New migrations are added to that file as part of a release.
- Every migration that exists in the pull request's or push's base commit must be unchanged, even if
  somebody edits the checksum file in the same branch. So a migration cannot change once it is merged,
  whether or not it has a checksum yet.

## Adding a migration

1. Leave every released migration byte-identical.
2. Add the next unused `V{n}__description.sql`. Put `GO` alone on a line between batches; nothing else
   in a script may be a line that says only `GO`.
3. Do not start or commit a transaction in the script. Restore runs it inside its own transaction and
   relies on rolling it back.
4. Check your assumptions in the script. Run every check before the first change, and `THROW` if one
   fails.
5. Make the same change in the unit-test schema, `src/test/resources/db/h2-test`, including any system
   rows the migration adds or changes. `SqlServerSchemaParityTest` fails if the two differ.
6. If the migration drops a table or rewrites a column, register it in `MigrationReconciler`
   (`RETIRED_TABLES`, or `REWRITTEN_COLUMNS` under its version). Otherwise restoring an older backup
   fails, because the data looks lost. Registering a column means only the migration's own checks
   protect it.
7. Add a backup made at the previous version to `src/test/resources/fixtures/backups`, and its version
   to `PortableBackupImporterTest`, so restoring across the new migration is tested.
8. Run `./gradlew test sqlServerTest`.

Never repair a checksum merely to get past Flyway validation. That needs a separate, reviewed recovery
that checks the schema.

## Integrity manifests

`MigrationIntegrityVerifier` reads every application table and produces a checksummed manifest with:

- row counts per table;
- row counts and `BigDecimal` totals by direction, year, activity and category;
- counts of import and attachment references;
- uniqueness and foreign-key orphan checks; and
- SHA-256 hashes of each row and each column, instead of their values.

The same data always gives the same manifest. `FLYWAY_SCHEMA_HISTORY` is left out. Every backup carries
one, so changing how values are hashed would make existing backups unrestorable.

A restore compares manifests twice:

- **After loading the rows**, every row hash and total must match exactly.
- **After upgrading an older backup**, every table, row and column from before must still be there and
  unchanged. New tables and columns are allowed. The only exceptions are what `MigrationReconciler`
  lists: the tables V25 and V27 drop, and the columns V25, V26 and V27 rewrite or drop. Totals are
  compared by direction and year.

Any difference fails the restore and rolls it back.
