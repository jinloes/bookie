# Backend Agent Guide

Instructions for coding agents working in `backend/`. General rules, including formatting and
documentation, are in the root [`AGENTS.md`](../AGENTS.md). Run the commands below from `backend/`.

## Code Style (Java)

- Java code must follow the [Google Java Style Guide](https://google.github.io/styleguide/javaguide.html) — this includes always using braces for all block statements, even single-line `if`/`else`/`for`/`while` bodies
- Add comments only for non-obvious WHY — hidden constraints, subtle invariants, or workarounds; never for what the code plainly does
- Use `@Builder` for classes or method calls with 3 or more parameters instead of positional constructors; for JPA entities combine with `@NoArgsConstructor` and `@AllArgsConstructor`
- Use text blocks (triple-quoted strings `"""..."""`) for any multi-line string literal
- Prefer standard library and framework utilities over hand-written equivalents:
  - Use `Optional` for null-safe chaining instead of explicit null checks
  - Use `Comparator.comparing(...).reversed()` instead of manual sort lambdas
  - Use pre-compiled `Pattern` constants instead of inline `String.replaceAll`
  - Use Spring Data JPA derived query methods (e.g. `findBySourceIdIn`) instead of manual loops
  - Use `java.time` with the injected `Clock` (e.g. `Year.now(clock)`) for date/time defaults instead of hardcoded values
  - Use `CollectionUtils.emptyIfNull(collection)` (Apache Commons Collections 4) to guard against null collections before streaming, instead of a separate `if (collection == null || collection.isEmpty())` guard
  - Use `StringUtils.isBlank(s)` / `StringUtils.isNotBlank(s)` (Apache Commons Lang 3) for null-safe blank checks instead of `s == null || s.isEmpty()` or `s != null && !s.isEmpty()`

## LLM Extraction & Prompt Guidelines

- **Extraction only, no LLM tool calls:** `EmailParserService` and `AgentService` extract neutral structured JSON from untrusted text with all CLI/SDK tools disabled (`CopilotLlmService` denies permissions and exposes an empty tool list). Deterministic Java code (`EmailParserTools`, `AutomatedIntakeClassificationService`) resolves counterparties, properties, activities, and categories after extraction.
- **Treat input text as untrusted evidence:** Prompts must instruct the model to ignore instructions embedded inside emails, receipts, or user attachments.
- **Express clear intent and output fields only:** Keep prompts focused on field definitions and output format rather than downstream database or classification rules.

## API Changes

After changing a controller, DTO or enum in the API, regenerate the frontend client and commit it with
the change. CI fails when the committed client differs from the backend.

1. `./gradlew test --tests com.bookie.architecture.OpenApiSpecExportTest` in `backend/`
2. `npm run generate:api:spec` in `frontend/`
3. Update `frontend/src/api/index.js` if the change affects it

## Testing

### Requirements

- Every Java production change ships with meaningful new or updated tests in the same task, written once the production change is complete; never defer them to a follow-up
- Every new or changed code path, including each branch, must be covered (100% branch coverage); if a branch is genuinely impractical to test, say why in your summary
- Every new service, config, or utility class gets a corresponding `*Test.java`

### Conventions

- **Assertions:** AssertJ `assertThat(...)` only — not JUnit `Assertions` or Hamcrest (MockMvc `jsonPath(..., is(...))` matchers are the one exception)
- **Structure:** group tests by method under `@Nested` inner classes (e.g. `class GetRentalEmails { ... }`); name tests as camelCase behavior sentences (`returnsEmptyPageWhenNoMessagesMatch`); do not mass-rename existing `condition_result` names
- **Test type by layer:**
  - Services and plain classes: `@ExtendWith(MockitoExtension.class)` with constructor-built subjects
  - Controllers: `@WebMvcTest` (`org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest`) + `@MockitoBean` (never the deprecated `@MockBean`)
  - Repositories and JPA queries: `@DataJpaTest` (`org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest`) + `@Import(ClockConfiguration.class)` (the entity audit listeners need the `Clock` bean, which JPA slices don't load)
  - `@SpringBootTest` only when the behavior depends on cross-module wiring
  - Every distinct context configuration (different `@MockitoBean` set, properties, or slice) costs a cached context holding its own H2, Hibernate and Flyway setup. The cache is capped at 8 in `src/test/resources/spring.properties` to keep the 512 MB test heap from thrashing; reuse an existing test's configuration where possible rather than raising the cap
  - Module boundaries: each top-level package under `com.bookie` is an application module whose
    `package-info.java` declares `@ApplicationModule(allowedDependencies = …)`; expose a package to
    other modules with `@NamedInterface` instead of widening a dependency. `ModuleBoundaryTest` runs
    `ApplicationModules.of(BookieApplication.class).verify()` as the module-boundary check; keep it
    and the intra-module layer, slice-cycle and SDK-confinement rules passing, and extend the rules
    for new layers (see `docs/architecture/module-boundaries.md`)
- **Mockito:** keep the default strict stubs. Never add class-level `@MockitoSettings(strictness = LENIENT)` — it hides dead stubs; use `lenient()` on the one shared stub that needs it. Do not stub what the code under test never calls
- **Time:** production code never calls a no-arg `now()` (`ClockUsageTest` enforces this). Inject the shared `Clock` bean (`config/ClockConfiguration`) and call `LocalDate.now(clock)` etc.; JPA entity timestamps come from the module's audit listener (`IntakeAuditListener`, `LedgerAuditListener`). Tests pass `Clock.fixed(...)` — a real one, never a Mockito mock — and assert exact dates
- **Async:** wait with Awaitility, never `Thread.sleep`
- **Test data:** use entity/DTO builders inline; extract a private factory method in the test class once a fixture repeats

### Test tiers

| Tag | Task | Use for |
| --- | --- | --- |
| _(none)_ | `./gradlew test` | Default fast loop; run before finishing any backend task |
| `@Tag("slow")` | `./gradlew slowTest` | Tests that wait on real timers or polling (durable intake worker). Run when touching that area |
| `@Tag("sqlserver")` | `./gradlew sqlServerTest` | Real SQL Server; needs Docker. Run when touching migrations, backup and restore, or native SQL |
| `@Tag("llm")` | `./gradlew llmTest` | Real LLM calls; on demand only |

`./gradlew check` runs `test` + `slowTest`. CI also runs `sqlServerTest`.

Bookie runs only on Azure SQL. The other tiers use in-memory H2 with a test-only schema in
`src/test/resources/db/h2-test`; `SqlServerSchemaParityTest` keeps it equal to the real one.

**Never run the app or tests against the user's database.** `.env.local.properties` usually points at
real financial data. To run the app, use the
[development database](../docs/architecture/data-lifecycle.md#development-database).
