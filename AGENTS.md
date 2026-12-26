# Bookie Agent Guide

General rules for coding agents. This file is always loaded, so it holds only what every task needs.

## Hard Rules

- **Never commit unless asked.** Do not run `git commit` (or otherwise create a commit) unless the user explicitly asks in that turn. Making code changes does not imply permission to commit them.
- **No Copilot trailer.** Do not add `Co-authored-by: Copilot ...` to commit messages unless the user explicitly asks for it.
- **This repository is public.** Never put details of an unfixed security issue in docs, commits, issues or PRs. See [Issue Tracking](#issue-tracking).
- **Finish the job.** Work is done only when [Before You Finish](#before-you-finish) is complete.

## What to Read First

Read only the rows that match the task, before editing:

| Working on | Read |
| --- | --- |
| Anything in `backend/` | `backend/AGENTS.md` |
| Anything in `frontend/`, including Tauri and Rust | `frontend/AGENTS.md` |
| Anything visible in the UI | [`DESIGN.md`](DESIGN.md) for visual, interaction and accessibility standards |
| User-facing behavior or scope | `PRODUCT.md` |
| How a feature works, or a better way to build it | Its spec in [`docs/features/`](docs/features/README.md) |
| Module boundaries, data model, jobs or integrations | `ARCHITECTURE.md` (an index), then only the matching `docs/architecture/*.md` |
| Flyway migrations or the schema | `backend/MIGRATIONS.md` |
| Runtime flows or table relationships | The matching file in `diagrams/` |

## Context Window Budget (264k)

The repository is several times larger than a 264k token context window, so keep the working set small:

- **Load docs progressively:** Do not bulk-read docs or packages upfront.
- **Keep files under ~20 KB (~500 lines):** This covers docs, Java classes, React pages/components,
  Rust modules and test classes, so each fits in a single `view` read without truncation. Split
  growing files into cohesive collaborators, hooks/subcomponents, or focused `*Test` classes rather
  than extending monoliths. Use ranged reads (`view_range`) for existing larger files.
- **Preserve module and client seams:** Keep backend work inside Spring Modulith `@NamedInterface`
  boundaries (`ModuleBoundaryTest`) and route frontend API usage through `frontend/src/api/index.js`,
  so a typical task touches one vertical slice (~15k–45k tokens).
- **Skip generated, frozen, and noisy artifacts:** Never hand-read or edit
  `frontend/src/generated/api/**`; inspect `frontend/src/api/index.js` or backend DTOs/controllers.
  Avoid reading historical `db/migration*` SQL unless working on migrations. Keep lockfiles,
  generated API clients and binary asset folders excluded from ripgrep in `.ignore`.
- **Scope searches and test runs:** Narrow `grep`/`glob` to the target module or directory. Iterate
  with targeted, quiet test runs (e.g. `./gradlew test --tests com.bookie...FooTest -q`,
  `npx vitest run src/.../Foo.test.jsx`), reserving full suite runs for final verification.

## Before You Finish

Do these for every change, in order, without being asked:

1. **Docs:** follow [Documentation](#documentation).
2. **Format:** follow [Formatting](#formatting).
3. **Test:** run the checks in the backend or frontend guide for the code you touched.
4. **Report:** say which docs you updated, or that you checked and none needed it. Name anything you
   could not run.

## Formatting

Formatting is part of every code change, not a separate request. After your last edit and before
final tests, always run the formatter for each language you touched, without being asked. Never
report a task as done or commit with unformatted files; CI fails on them. If a formatter cannot run,
say so in your summary.

- **Java, Gradle:** `./gradlew spotlessApply` in `backend/` under JDK 21 (google-java-format fails on newer JDKs)
- **JS, TS, CSS, HTML, JSON, YAML (repo-wide):** `npm run format` in `frontend/`
- **Rust:** `cargo fmt` in `frontend/src-tauri/`
- **Python:** `uvx ruff@0.17.8 format` from the repo root
- **PowerShell:** `./scripts/Format-PowerShell.ps1` (add `-InstallAnalyzer` on first use)

Markdown and SQL are not auto-formatted; released migrations must stay byte-identical.

## Documentation

Documentation is part of every change, not a separate request. A change that leaves a doc wrong is
not done.

1. **Search for what you changed.** Look in every Markdown file for the old and new names of classes,
   endpoints, settings, tables, limits and screen labels, e.g. `git grep -n "OldName" -- "*.md"`. Fix
   every hit that is no longer true.
2. **Update every row that matches:**

| If you changed | Update |
| --- | --- |
| What users can do, a workflow, scope, a trust invariant or a non-goal | `PRODUCT.md` (current state only: no roadmaps, changelogs, or schema/API internals) |
| How a feature works, where its code lives, or its limits | Its `docs/features/*.md` spec. Delete costs the change fixed and record the choice under **Decisions**. A new feature needs a new spec and an index row |
| Module boundaries, data model, endpoints, jobs, integrations, backups or database vendors | The matching `docs/architecture/*.md` |
| Packages or folders | `docs/architecture/project-structure.md`, plus the `README.md` layout for top-level folders |
| A table, column, key or relationship | `diagrams/erd.md`, and the migration list in `docs/architecture/data-lifecycle.md` |
| Migration rules, frozen versions, or retired or rewritten tables and columns | `backend/MIGRATIONS.md` |
| A module boundary, runtime component, controller/service responsibility, external integration or major end-to-end flow | `diagrams/architecture.md`, and the affected sequence in `diagrams/sequence-diagrams.md` |
| An environment variable or its default | `.env.example`, and the table in `README.md` or `ARCHITECTURE.md` that covers its group |
| Setup, run, test or release steps | `README.md` |
| The tech stack or a major version | `README.md`, `ARCHITECTURE.md` and `diagrams/architecture.md` |
| A shared UI pattern, color or component | `DESIGN.md` and the affected gallery examples |
| A build, test, format or CI command, or a convention agents must follow | The matching `AGENTS.md` |

3. **Check new text against the code**, not against another doc.
4. **Fix stale text you find** if it concerns what you are changing. Otherwise mention it in your
   summary.
5. **Run `python scripts/check_docs.py`** from the repo root (`python3` on macOS and Linux) after
   changing docs, or moving, renaming or deleting files. CI fails on broken links, headings and file
   paths. It cannot tell whether the text is true, so steps 1–4 still matter.

Keep docs easy to maintain:

- State each fact in one place and link to it from elsewhere.
- Keep `AGENTS.md`, `backend/AGENTS.md`, `frontend/AGENTS.md`, `PRODUCT.md` and `ARCHITECTURE.md` under 12 KB each.
- Keep `ARCHITECTURE.md` a short index. Add a new topic doc and index row rather than growing one past ~20 KB.
- In feature specs, list only costs the code confirms.

## Issue Tracking

- This repository is public. Security-sensitive work (vulnerabilities, hardening, data-exposure risks) is tracked in the private repo `jinloes/bookie-private`, not in this repo's issues.
- When planning or picking up work, check both `jinloes/bookie` and `jinloes/bookie-private` issues (e.g. `gh issue list --repo jinloes/bookie-private`).
- File new security-sensitive issues in `jinloes/bookie-private`, and never copy their details into public issues, PRs, commit messages, or docs in this repo until the fix has shipped.
