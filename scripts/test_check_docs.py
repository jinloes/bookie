from __future__ import annotations

import importlib.util
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("check_docs.py")
SPEC = importlib.util.spec_from_file_location("check_docs", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)


class CheckDocsTest(unittest.TestCase):
    def check(self, files: dict[str, str]) -> list[str]:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name, text in files.items():
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                (root / name).write_text(text, encoding="utf-8")
            return MODULE.check(root, files)

    def test_valid_links_anchors_and_paths_pass(self) -> None:
        problems = self.check(
            {
                "README.md": "[a](docs/a.md#two-words) [dir](docs/) [root](/docs/a.md) [web](https://x.y/z.md)",
                "docs/a.md": "# Title\n## Two words\n[up](../README.md) [here](#title) `app/Foo.java` `Foo.java`",
                "backend/src/app/Foo.java": "",
            }
        )
        self.assertEqual([], problems)

    def test_reports_file_and_line_of_broken_link(self) -> None:
        self.assertEqual(
            ["docs/a.md:3: broken link: gone.md"],
            self.check({"docs/a.md": "# A\n\n[x](gone.md)"}),
        )

    def test_reports_broken_image_and_reference_link(self) -> None:
        problems = self.check({"a.md": "![x](gone.png)\n[ref]: gone.md"})
        self.assertEqual(
            ["a.md:1: broken link: gone.png", "a.md:2: broken link: gone.md"], problems
        )

    def test_link_with_wrong_case_fails(self) -> None:
        self.assertEqual(
            ["a.md:1: broken link: readme.md"],
            self.check({"a.md": "[x](readme.md)", "README.md": ""}),
        )

    def test_reports_missing_heading(self) -> None:
        problems = self.check({"a.md": "# One\n[x](#two) [y](b.md#gone)", "b.md": "# Here"})
        self.assertEqual(
            ["a.md:2: heading not found: #two", "a.md:2: heading not found: b.md#gone"], problems
        )

    def test_anchors_match_github_rules(self) -> None:
        text = "# `code` & more!\n## Same\n## Same\n```\n# not a heading\n```\n## [Link](x) text"
        self.assertEqual(
            {"code--more", "same", "same-1", "link-text"}, MODULE.heading_anchors(text)
        )

    def test_reports_missing_source_path(self) -> None:
        problems = self.check({"a.md": "`app/Gone.java` and `Gone.jsx`", "src/app/Here.java": ""})
        self.assertEqual(
            ["a.md:1: file not found: app/Gone.java", "a.md:1: file not found: Gone.jsx"], problems
        )

    def test_partial_file_name_is_not_a_match(self) -> None:
        self.assertEqual(
            ["a.md:1: file not found: Service.java"],
            self.check({"a.md": "`Service.java`", "src/UserService.java": ""}),
        )

    def test_ignores_code_blocks_patterns_and_runtime_files(self) -> None:
        text = (
            "```\n[x](gone.md) `Gone.java`\n```\n"
            "`docs/*.md` `V{n}__name.sql` `settings.json` `backend/build/openapi/openapi.json`"
        )
        self.assertEqual([], self.check({"a.md": text}))


if __name__ == "__main__":
    unittest.main()
