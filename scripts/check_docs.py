#!/usr/bin/env python3
"""Fail when a Markdown file points at a file, folder or heading that does not exist."""

from __future__ import annotations

import posixpath
import re
import subprocess
import sys
from collections.abc import Iterable
from pathlib import Path
from urllib.parse import unquote

FENCE = re.compile(r"^\s*(`{3,}|~{3,})")
INLINE_CODE = re.compile(r"`([^`]+)`")
INLINE_LINK = re.compile(r"\]\(\s*<?([^)\s>]+)>?(?:\s+\"[^\"]*\")?\s*\)")
REFERENCE_LINK = re.compile(r"^\s*\[[^\]]+\]:\s+<?([^\s>]+)>?")
EXTERNAL = re.compile(r"^[a-z][a-z0-9+.-]*:", re.IGNORECASE)
HEADING = re.compile(r"^#{1,6}\s+(.+?)\s*#*\s*$")
# Source files are checked by name alone. Other types need a folder, because docs also name files
# that exist only at runtime, such as `settings.json`.
CODE_PATH = re.compile(
    r"(?:[\w.-]+/)*[\w.-]+\.(?:java|jsx?|mjs|rs|py|ps1|sql)"
    r"|(?:[\w.-]+/)+[\w.-]+\.(?:md|json|toml|ya?ml|gradle|properties|sha256)"
)
GENERATED_FOLDERS = {"build", "dist", "node_modules", "target"}


def visible_lines(text: str) -> Iterable[tuple[int, str]]:
    """Yield numbered lines outside fenced code blocks."""
    fence = None
    for number, line in enumerate(text.splitlines(), start=1):
        match = FENCE.match(line)
        if match is None:
            if fence is None:
                yield number, line
        elif fence is None:
            fence = match.group(1)
        elif match.group(1).startswith(fence):
            fence = None


def heading_anchors(text: str) -> set[str]:
    """Return the anchors GitHub generates for a document's headings."""
    anchors: set[str] = set()
    seen: dict[str, int] = {}
    for _, line in visible_lines(text):
        match = HEADING.match(line)
        if match is None:
            continue
        title = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", match.group(1))
        slug = re.sub(r"[^\w\- ]", "", title.lower()).replace(" ", "-")
        repeats = seen.get(slug, 0)
        seen[slug] = repeats + 1
        anchors.add(f"{slug}-{repeats}" if repeats else slug)
    return anchors


def check(root: Path, files: Iterable[str]) -> list[str]:
    """Check every Markdown file in ``files``, given as POSIX paths relative to ``root``."""
    known = set(files)
    folders = {"."}
    for name in known:
        folder = posixpath.dirname(name)
        while folder:
            folders.add(folder)
            folder = posixpath.dirname(folder)
    suffixes = {name[index:] for name in known for index in _segment_starts(name)}
    texts = {
        name: (root / name).read_text(encoding="utf-8") for name in known if name.endswith(".md")
    }
    anchors = {name: heading_anchors(text) for name, text in texts.items()}

    problems: list[str] = []
    for name in sorted(texts):
        for number, line in visible_lines(texts[name]):
            for target in _links(line):
                problem = _link_problem(name, target, known, folders, anchors)
                if problem:
                    problems.append(f"{name}:{number}: {problem}")
            for code in INLINE_CODE.findall(line):
                if _is_missing_path(code, suffixes):
                    problems.append(f"{name}:{number}: file not found: {code}")
    return problems


def _segment_starts(name: str) -> Iterable[int]:
    yield 0
    for index, character in enumerate(name):
        if character == "/":
            yield index + 1


def _links(line: str) -> list[str]:
    prose = INLINE_CODE.sub("", line)
    return INLINE_LINK.findall(prose) + REFERENCE_LINK.findall(prose)


def _link_problem(
    source: str, target: str, known: set[str], folders: set[str], anchors: dict[str, set[str]]
) -> str | None:
    if EXTERNAL.match(target) or target.startswith("//"):
        return None
    path, _, anchor = unquote(target).partition("#")
    if not path:
        resolved = source
    elif path.startswith("/"):
        resolved = posixpath.normpath(path.lstrip("/") or ".")
    else:
        resolved = posixpath.normpath(posixpath.join(posixpath.dirname(source), path))
    if resolved not in known and resolved not in folders:
        return f"broken link: {target}"
    if anchor and resolved in anchors and anchor not in anchors[resolved]:
        return f"heading not found: {target}"
    return None


def _is_missing_path(code: str, suffixes: set[str]) -> bool:
    """Docs may shorten a path, so any tracked path ending in ``code`` counts as a match."""
    if CODE_PATH.fullmatch(code) is None or code.startswith("."):
        return False
    if GENERATED_FOLDERS.intersection(code.split("/")):
        return False
    return code not in suffixes


def repository_files(root: Path) -> list[str]:
    """List files Git tracks or would track. Names keep their case, even on Windows and macOS."""
    output = subprocess.run(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
        cwd=root,
        check=True,
        capture_output=True,
    ).stdout.decode("utf-8")
    return [name for name in output.split("\0") if name and (root / name).is_file()]


def main() -> int:
    root = Path(__file__).resolve().parents[1]
    files = repository_files(root)
    problems = check(root, files)
    for problem in problems:
        print(problem, file=sys.stderr)
    count = sum(name.endswith(".md") for name in files)
    if problems:
        print(f"{len(problems)} problem(s) in {count} Markdown files", file=sys.stderr)
        return 1
    print(f"{count} Markdown files checked")
    return 0


if __name__ == "__main__":
    sys.exit(main())
