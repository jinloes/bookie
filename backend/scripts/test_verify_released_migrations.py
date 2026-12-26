from __future__ import annotations

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("verify_released_migrations.py")
SPEC = importlib.util.spec_from_file_location("verify_released_migrations", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)

BASELINE = "migration-sqlserver/V24__sqlserver_baseline.sql"


class ReleasedMigrationVerificationTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp_dir = tempfile.TemporaryDirectory()
        self.resources = Path(self.temp_dir.name) / "db"
        source = SCRIPT.parents[1] / "src/main/resources/db"
        shutil.copytree(source, self.resources)
        self.manifest = self.resources / "migration-checksums.sha256"

    def tearDown(self) -> None:
        self.temp_dir.cleanup()

    def test_unchanged_released_migrations_pass(self) -> None:
        entries = MODULE.verify_files(self.resources, self.manifest)
        self.assertEqual(len(MODULE.load_manifest(self.manifest)), len(entries))
        self.assertIn(Path(BASELINE), entries)

    def test_changed_released_migration_fails(self) -> None:
        migration = self.resources / BASELINE
        migration.write_text(migration.read_text(encoding="utf-8") + "\n", encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "released migration changed"):
            MODULE.verify_files(self.resources, self.manifest)

    def test_deleted_released_migration_fails(self) -> None:
        (self.resources / BASELINE).unlink()

        with self.assertRaisesRegex(ValueError, "released migration is missing"):
            MODULE.verify_files(self.resources, self.manifest)

    def _write(self, version: int) -> None:
        (self.resources / f"{MODULE.LOCATION}/V{version}__example.sql").write_text(
            "CREATE TABLE example(id BIGINT);\n", encoding="utf-8"
        )

    def test_new_higher_migration_is_allowed(self) -> None:
        self._write(9999)

        MODULE.verify_files(self.resources, self.manifest)

    def test_unfrozen_migration_at_a_released_version_fails(self) -> None:
        self._write(
            max(
                int(MODULE.MIGRATION_NAME.fullmatch(path.name).group(1))
                for path in MODULE.load_manifest(self.manifest)
            )
        )

        with self.assertRaisesRegex(ValueError, "is not frozen in the checksum manifest"):
            MODULE.verify_files(self.resources, self.manifest)

    def test_manifest_rejects_unknown_location(self) -> None:
        self.manifest.write_text(f"{'0' * 64}  migration-other/V1__init.sql\n", encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "invalid checksum manifest line"):
            MODULE.load_manifest(self.manifest)

    def test_base_diff_detects_edit_delete_and_rename(self) -> None:
        diff = "\n".join(
            [
                "M\tbackend/src/main/resources/db/migration-sqlserver/V1__init.sql",
                "D\tbackend/src/main/resources/db/migration-sqlserver/V2__backfill_history_versions.sql",
                "R100\tbackend/src/main/resources/db/migration-sqlserver/V3__income_payer_and_venmo.sql"
                "\tbackend/src/main/resources/db/migration-sqlserver/V3__renamed.sql",
                "A\tbackend/src/main/resources/db/migration-sqlserver/V9999__additive.sql",
            ]
        )
        frozen = {
            "migration-sqlserver/V1__init.sql",
            "migration-sqlserver/V2__backfill_history_versions.sql",
            "migration-sqlserver/V3__income_payer_and_venmo.sql",
        }

        changed = MODULE.released_paths_changed(diff, frozen)

        self.assertEqual(3, len(changed))
        self.assertFalse(any("V9999" in item for item in changed))

    def test_base_tree_path_stays_frozen_if_manifest_entry_is_removed(self) -> None:
        frozen = MODULE.frozen_paths_from_base_tree(
            "backend/src/main/resources/db/migration-sqlserver/V10__released.sql"
        )
        changed = MODULE.released_paths_changed(
            "M\tbackend/src/main/resources/db/migration-sqlserver/V10__released.sql",
            frozen,
        )

        self.assertEqual(
            ["M: backend/src/main/resources/db/migration-sqlserver/V10__released.sql"], changed
        )

    def test_migrations_first_added_after_base_are_not_treated_as_modified(self) -> None:
        frozen = MODULE.frozen_paths_from_base_tree(
            "\n".join(
                [
                    "backend/src/main/resources/db/migration-sqlserver/V1__init.sql",
                    "backend/src/main/resources/db/migration-sqlserver/V6__released.sql",
                ]
            )
        )
        diff = "\n".join(
            [
                "A\tbackend/src/main/resources/db/migration-sqlserver/V7__new.sql",
                "A\tbackend/src/main/resources/db/migration-sqlserver/V10__new.sql",
            ]
        )

        self.assertEqual([], MODULE.released_paths_changed(diff, frozen))


if __name__ == "__main__":
    unittest.main()
