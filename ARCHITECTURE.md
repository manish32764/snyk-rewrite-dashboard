# Architecture

## Backend — vertical slices, ports & adapters

```
com.snykrewrite.dashboard
├── shared        Value objects (Severity, SeverityCounts, PackageCoordinate, ArtifactVersion), errors (RFC 9457)
├── project       Project aggregate, ProjectSlug value object, workspace location
├── ingestion     Upload use case, ReportParser strategies, ReportUpload aggregate
├── catalog       Set-based get-or-create of packages and advisories
├── findings      Snapshot reconciliation (issue lifecycle), issue queries, triage
├── portfolio     Dashboard read models (SQL projections) + composable filter
├── upgrade       Recommendation planner, upgrade grouping (fix plan), Spring Boot BOM, vulnerability intelligence, impact, OpenRewrite export
├── worklist      Repositories in progress: baseline at start, monitoring board
├── advisor       Claude review of fix plans: CodeAgent port, Claude Code CLI adapter, prompt builder, background review jobs
├── verification  Proving a step: StepState, twin app (Claude spec -> fixed templates -> build -> start -> probes), sandbox build (copy -> Claude edit -> mvn verify -> baseline)
├── planning      Effort model, phased 0/1-knapsack planner (pure domain), tracked plans + scan reconciliation
└── compatibility Analysis aggregate, engine + checks, bytecode/workspace/artifact adapters
```

Each slice is `domain` (entities, value objects, ports) → `application` (use cases) → `api` (controllers) with
infrastructure adapters behind interfaces. Slices talk through application services or ports, never through
each other's tables.

### Patterns, and why each is there

| Pattern | Where | Why |
|---|---|---|
| **Strategy + Chain of Responsibility** | `ReportParser` beans, `ReportParserRegistry` | "Format can be anything": adding a format is adding a bean (Open/Closed). Parsers sniff cheaply, the registry picks the first that accepts. |
| **Template Method** | `TabularReportParser` → `ExcelReportParser`, `CsvReportParser` | Subclasses only read cells; column recognition, sheet classification and attribution are shared. |
| **Anti-corruption layer** | `NormalizedFinding` | One internal shape no matter which vendor format came in. |
| **Builder** | `NormalizedFinding.Builder`, `AnalysisContext.Builder` | Many optional attributes, filled incrementally. |
| **Aggregate + state machine** | `ReportUpload`, `CompatibilityAnalysis`, `Project` | Invariants (status transitions) enforced in one place via intention-revealing methods; optimistic locking (`row_version`). |
| **Ports & adapters** | `VulnerabilityIntelligence`, `ArtifactRepository`, `ClasspathResolver`, `SnapshotWriter` | Snyk/OSV/Maven Central/JDK tools are replaceable and testable. |
| **Composite + Decorator** | `CompositeVulnerabilityIntelligence` + `RiskProfileCache` | Ordered fallback across sources; durable TTL cache in front of remote calls. Both versions of a comparison come from the **same** source. |
| **Pipeline of strategies** | `CompatibilityEngine` over `CompatibilityCheck` beans | Each check answers one question, failures are isolated (a broken step lowers confidence, never aborts). New checks = new beans. |
| **Lazy memoised context** | `AnalysisContext` / `Lazy` | API surfaces, diff, classpath and source index are expensive; computed once, on first use, by whichever check needs them. |
| **Factory** | `AnalysisContextFactory` | Wires the lazy suppliers to real adapters; tests can wire fakes. |
| **Dynamic programming** | `PhasePlanner` | Each phase is an exact 0/1 knapsack (value = weighted risk, weight = effort points), solved in O(n·capacity); a greedy ratio strategy is kept for quick wins. Unit-tested against a case where greedy is suboptimal. |
| **Layered rule engine (Chain of Responsibility over issues)** | `UpgradeGrouper` | Every open vulnerability is claimed by exactly one solution, in order of preference: Spring Boot BOM (current line, then patch overrides, then one step per Boot major) → release train / direct dependency → parent upgrade (scanner upgrade path) → version pin. A layer only sees what earlier layers left. Pure domain, unit-tested. |
| **Port + memoised adapter** | `PlatformBom` ← `SpringBootBom` | "Which version of every jar does Boot X manage?" comes from `spring-boot-dependencies` and its imported BOMs (resolved concurrently, cached on disk and in memory, warmed at startup). Offline, grouping falls back to release trains. |
| **Port + adapter for the AI agent** | `CodeAgent` ← `ClaudeCodeCli` | The use case (`FixPlanReviewService`) only knows "run this prompt read-only in this repository". The adapter finds the CLI, checks sign-in (`claude auth status`), and runs `claude -p` with read-only tools, no MCP servers, no session persistence, a turn limit and a timeout; the prompt goes over stdin. Another agent or the API can replace it. |
| **Proposal / decision split** | `FixPlanReviewPrompt`, `ReviewReport` | Deterministic rules propose; the agent decides with the code in front of it. The prompt carries the evidence and a strict answer format (Markdown report + one JSON block); steps are numbered in roadmap order and stored with the review, so each decision maps back to its solution. |
| **Spec, not code, from the model** | `TwinApp.spec` | Claude decides *what* the twin contains (dependencies, settings, excluded auto-configurations, probes); a validator drops anything unsafe (secrets, URLs, hosts, oversized probes); the code that runs comes from fixed templates. In the sandbox, Claude may edit only inside the disposable copy. |
| **Test once, reuse everywhere** | `ReferenceMatrixService` | Steps are grouped by (Boot target, web server); a reference run stores the exact snapshot it tested (overrides, pins, starters). A repository step is proven when that snapshot covers it: same Boot target and server, each override at the same or a newer patch of its line, all of the repository's starters present. Per-repo twins and reference apps share `TwinRunner`. |
| **Baseline comparison** | `VerificationService.sandbox` | A failing build is re-run on the unchanged copy: only failures that the step introduces count against it. |
| **Observer (domain events)** | `ReportIngestedEvent` -> `PlanScanListener` | Ingestion knows nothing about planning; a finished upload publishes an event and active plans reconcile themselves. A failing listener never fails the upload. |
| **CQRS-lite** | JPA for aggregates; `JdbcClient` SQL projections for dashboards; set-based JDBC for ingestion | Writes keep invariants, reads stay fast. A 26k-finding upload is a handful of statements via a transaction-scoped staging table, not 26k ORM round trips. |

SOLID in practice: single-purpose classes (e.g. `IssueFingerprint`, `FixVersionSelector`, `Verdict.from`);
open/closed via bean lists; Liskov-safe strategy interfaces; small ports (interface segregation); constructor
injection of abstractions everywhere (dependency inversion).

### Upgrade grouping (fix plan)

A repository's open dependency issues (with their fixed-in versions, introducing dependency and upgrade path)
become `UpgradeGroup`s:

| Solution | When | Version choice |
|---|---|---|
| Spring Boot | the repo uses Boot and its BOM manages the jar (directly or transitively) | the Boot release on the current line removing the most weighted risk; then one step per later major |
| Boot property override | a Boot release still ships a vulnerable library | patch on the *shipped* release line only (bigger moves wait for the next Boot major) |
| Release train / direct | the repo declares the jar (or a train member pulls the vulnerable jar in) | one version for the whole train (`ReleaseTrainCatalog`, or inferred: same groupId + same version) |
| Parent upgrade | transitive jar, the scanner knows which version of the direct dependency fixes it | lowest parent version that fixes the most |
| Version pin | transitive jar, no parent release fixes it | last resort, `dependencyManagement` |

Fix coverage respects maintained lines: fixed-in `5.7.13, 5.8.15, 6.2.7` means 6.0.x is **not** fixed.
Each solution records the issue ids it fixes; tracked plans use them to detect completion exactly.
`JavaBaselines` knows the Java floor of library lines (Spring 6 / Boot 3 → 17, Tomcat 10.1 → 11 ...) and the
javax → jakarta boundaries; the planner folds the first solutions needing a newer Java into one Java-migration
item, and later steps (e.g. Boot 4) follow it.

### Issue lifecycle (how "resolved" is computed)

`issue.fingerprint` = sha256 of the **version-independent** identity (module + advisory + package for
dependencies; module + rule + file + line for code). On every snapshot, inside one transaction per project:

1. findings → `stage_finding` temp table (batched)
2. `INSERT … ON CONFLICT (project_id, fingerprint) DO UPDATE` — new issues inserted, seen issues refreshed / reopened
3. observations appended (`issue_observation`, fact table)
4. open issues of a **covered type** not in the stage and last seen *before* this scan → `RESOLVED`
5. roll-ups written to `scan_snapshot`

Out-of-order uploads are safe (older scans never overwrite newer state); `IGNORED` survives re-scans; a
dependency-only JSON never resolves code findings.

## Database

Flyway-owned (`ddl-auto: none`), schema `dashboard`, see `backend/src/main/resources/db/migration`.

- Surrogate `BIGINT IDENTITY` keys; natural keys protected by `UNIQUE` (`project.slug`, `report_upload.sha256`, `(ecosystem, namespace, name)`, `advisory.external_id`, `(project_id, fingerprint)`).
- Closed vocabularies are `TEXT + CHECK` (cheaper to evolve than PG enums); cross-column rules as `CHECK` (`status = RESOLVED ⇔ resolved_at IS NOT NULL`, dependency issue ⇒ package).
- Every FK indexed; partial indexes for hot predicates (`WHERE status = 'OPEN'`); GIN on `advisory.cve_ids`.
- `TIMESTAMPTZ` everywhere; `row_version` on mutable aggregates.
- Upload bytes in `report_upload_content` (kept off the hot table; enables re-parse after parser upgrades).
- `project_risk_summary` view is the portfolio read model.
- V2 adds `remediation_plan` (scope, settings, risk baseline), `remediation_plan_item` (phase, status, `resolved_by_scan`) and `remediation_plan_progress` (history for plan-versus-actual).
- V8 adds `reference_run` (combination key, tested snapshot, verdict, result).
- V7 adds `repository_in_progress` (note, started_at, open counts at start).
- V6 adds `verification_run` (step, kind TWIN_APP / REPO_BUILD, verdict, progress, result JSON, log tail).
- V5 adds review progress and the binary evidence gathered before Claude runs.
- V4 adds `advisor_review` (scope, status, prompt, steps sent, Markdown report, JSON decisions, cost / duration / turns).
- V3 adds to `remediation_plan_item` the grouped `solution` (JSONB: type, build change, member jars, notes), `prerequisites` (step order) and `issue_ids` (done = all of them resolved).

## Frontend — atomic design

```
src/
├── api/          typed HTTP client (ProblemDetail-aware), endpoint modules, wire types
├── hooks/        React Query hooks (centralised keys, polling while work is in flight), URL-backed filter
├── lib/          pure helpers (format, severity)
├── design/       tokens.css (single source of visual truth), global.css
└── components/
    ├── atoms/      Button, Badge, Card, Field, Spinner, Skeleton, ProgressBar
    ├── molecules/  StatusChip, JdkRequirement, CallHierarchy, VersionChange, SeverityStrip, StatTile, VerdictBadge, NetImpactBadge,
    │               DataTable (columns-as-strategies), Pagination, Tabs, ProjectPicker, FileDropzone, EmptyState
    ├── organisms/  PortfolioFilterBar, SeverityTrendChart, SeverityBreakdown, ProjectTable, HotspotTable,
    │               UpgradePlanTable, IssueTable, UploadHistoryTable, UpgradeImpactPanel, VersionExplorer,
    │               CompatibilityReport, CommandPalette, ActionBuckets, AnalysisPager, PriorityList
    ├── templates/  AppShell, PageLayout
└── pages/        Dashboard, Repositories, ProjectDetail, Analysis, Uploads, PackageExplorer
```

Rules: pages compose organisms and own no fetching logic beyond hooks; organisms never call `fetch`;
all colour comes from tokens; severity colour is always paired with a text label; light theme only.
