# Snyk Rewrite Dashboard

Portfolio dashboard for remediating Snyk findings across ~200 Java repositories, with an **up-front
compatibility check** for every recommended dependency upgrade.

| | |
|---|---|
| **Portfolio home** | KPIs, open-issue trend, severity mix, package hotspots, repository table. One URL-backed filter (search, one-or-more projects, severity, build tool) drives every panel, so selecting repositories turns the home page into the multi-project view. |
| **Report intake** | Upload Excel / CSV / TSV / `snyk test --json` / SARIF. Columns are recognised by name, not position. Each upload becomes a snapshot per repository; issues missing from a newer scan are marked **resolved**. |
| **Fix plan** (per repo) | The repository's vulnerabilities as a short, ordered list of **solutions** - the way teams really upgrade: one Spring Boot bump for every jar Boot manages, one version per release train (Spring, Netty, Jackson...), transitive jars fixed by upgrading the direct dependency that pulls them in, and pinning only as a last resort. Steps stay on the current lines first; next majors and the **Java 8 → 17 migration** (with the javax → jakarta rename) come as dependent steps. Every card shows the exact build change, the jars it fixes and how they arrive; jars without any fix get replacement advice. Exports as one OpenRewrite `rewrite.yml`. |
| **Net effect of every change** | Each jar a change touches shows its known vulnerabilities now and after the upgrade (same intelligence source for both) and the net gain or loss; every change, section and the whole plan carry the total ("120 → 84, 36 fewer"). Targets that *introduce* new CVEs are visible. The jar table scrolls horizontally, has a column picker (remembered) and a full-screen view. |
| **Claude review** (per repo) | The computed plan is a proposal; Claude makes the final call. The dashboard runs the local **Claude Code CLI** inside the repository (read-only tools: Read, Grep, Glob - no shell, no edits, no web) with the plan and all evidence: jars and how they arrive, vulnerability counts before / after, compatibility findings with source locations, Java level, build files. Claude checks the build files and how the code really uses each library, then decides per step (accept / adjust / defer / reject), lists code changes with file:line and tests, and writes the final ordered approach. Decisions appear on each step; "See what Claude receives" shows the exact prompt. |
| **Prove a step** | Each step shows *how sure we are* on four rungs: binary check (javap/jdeps), Claude code review, build & tests, runtime. Two buttons produce the last two: **Twin app check** - Claude (Sonnet) designs a minimal Spring Boot app with the repository's libraries and settings after the step; the dashboard generates it from fixed templates, builds it, starts it and sends real requests (uploads near the configured limit, many parameters, JSON). **Sandbox build** - a throwaway copy of the repository, the step applied by Claude inside the copy, `mvn verify` with tests enabled; on failure the unchanged copy is built too, so pre-existing breakage is not blamed on the step. Every run shows what changed, what ran and the log. |
| **Compatibility matrix** | Every Spring Boot related step of every repository (Boot bumps and Boot-property overrides) reduced to the few combinations that occur - *Spring Boot target × web server* - each with the newest override patch of its line and the union of Boot starters its repositories declare. One **reference app** per combination (built, started and probed like a twin app; no Claude, no tokens) proves every step it covers. Repository steps then say *Already proven for the portfolio*, and the per-repository twin becomes optional. |
| **In progress** | Mark the repositories you are working on (play button in the list, or on the repository page), with a note. A separate **In progress** page and a *Working on* list in the sidebar show only those: open vulnerabilities now against the day you started, fixed and newly found since then, Claude review result, proofs passed / failed, and tracked-plan progress. Every page has a breadcrumb trail; *Repositories* returns to your filtered, sorted list. |
| **Per-jar upgrades** (per repo) | Renovate-style table: package, `from → to`, what the report says it fixes, **net vulnerability gain/loss** (current vs target version, per severity), required JDK, and a **compatibility verdict**. |
| **Compatibility analysis** | `javap` API diff + `jdeps` + constant-pool scan + source import index + resolved Maven classpath → *will it compile, and will it crash at runtime?* |
| **Remediation plan** | Turns the grouped solutions (and optionally source-code findings) into phases your team can deliver. Each phase is an exact 0/1 knapsack (dynamic programming) over effort points: the set of fixes that removes the most weighted risk within capacity. Shows a projected burn-down, when each repository is done, and what no upgrade can fix. Strategies: most risk per phase, criticals first, quick wins. Step order is respected (Boot 2.7 before Boot 3, the Java migration before what needs it). CSV export. |
| **Tracked plans** | Save a plan and follow it: each item is Planned / Doing / Done / Skipped. Every new Snyk upload re-checks active plans and marks items **Done (scan)** when the exact issues they were planned to fix are gone - and reopens them if they come back. Plan-versus-actual chart, on-track indicator, progress history, and "Re-plan remaining" (archives the old plan, links the new one). |
| **Package explorer** | Any `group:artifact`: vulnerability counts for every newer release, so you can pick the least risky reachable version. |
| **OpenRewrite export** | Fix plan as `rewrite.yml` (current lines only, or including migrations), or per-jar upgrades verified compatible. |

## Quick start with Docker (new laptop)

Needs only Docker Desktop. One command builds everything, creates the database and schema, and loads the
analysis of all 130 repositories from `data/snyk-dashboard-data.zip`:

```powershell
docker compose up -d --build
```

Open <http://localhost:3000>. The first build takes a few minutes; later starts take seconds.

- **Database**: PostgreSQL runs in the `db` container. `docker/db/init.sql` creates the database and schema on first
  start, and the backend creates every table (Flyway migrations). From the laptop it is on port 5433
  (user/password `dashboard`).
- **Data**: when the database has no repositories yet, the backend loads `data/snyk-dashboard-data.zip`. Later
  starts keep the database volume. To start fresh: `docker compose down -v`, then `up` again.
- **Settings**: copy `.env.example` to `.env` to change ports, set `SNYK_TOKEN` (needed to scan repositories
  you import) or `REPOS_DIR` (the laptop folder mounted at `/repos`, where clones go).
- **Sources**: the zip holds the analysis, not the source code. Pages that read the code (code usage, unused
  dependencies, sandbox builds) need the repository checked out: import its URL again (it clones to `/repos`), or
  put checkouts into `REPOS_DIR`.

## Import repositories and move data between machines

**Import** (sidebar, Evidence) adds repositories three ways:

| Source | What happens |
|---|---|
| GitHub URLs (one per line) | Cloned into the repositories folder (`--depth 1`). For private repositories, enter a personal access token: it is used for that clone only, through git environment variables, and is never stored in the database, the checkout's `.git/config` or the logs. |
| Excel / CSV | Every URL in any cell of any sheet, then as above. |
| Local folder | Every sub-folder (two levels deep) with a `pom.xml`, `build.gradle` or `.git` is read in place. Its name comes from the Git remote (`owner/name`). In Docker, use a path under `/repos`. |

Each repository is then analysed in the background: Snyk Open Source and Snyk Code scan (when the Snyk CLI is
installed and signed in), dependency inventory (`mvn dependency:tree`), and unused-dependency analysis. The page
shows each step. The repository then appears in plans, waves, similarity and jar search.

**Move the analysis to another machine**, on the same page: *Download data zip* saves every table as CSV in one zip
(about 16 MB for 130 repositories). *Load data zip* replaces all data on the target machine in one transaction
(all or nothing). It accepts zips from the same or an older app version, and keeps ids, so links stay valid. Folders
that do not exist on the new machine fall back to `<repos-root>/<owner>__<name>`.

## Run it (without Docker)

Prerequisites: **JDK 21+ (a JDK, not a JRE — `javap`/`jdeps` run in-process)**, Node 20+, PostgreSQL 14+.
The defaults match the local PostgreSQL in `C:\1____MY_DATA\Claude_Agent\database` (Windows integrated login).

```powershell
# one-time: create the database (schema is created by Flyway on first start)
C:\1____MY_DATA\Claude_Agent\tools\postgresql19\pgsql\bin\psql.exe -h localhost -U $env:USERNAME -d postgres -c "CREATE DATABASE snyk_dashboard"
```

```powershell
cd C:\1____MY_DATA\Snyk_Rewrite_Dashboard\backend; C:\1____MY_DATA\Claude_Agent\tools\apache-maven-3.9.16\bin\mvn.cmd -q package; java -jar target\snyk-rewrite-dashboard-1.0.0-SNAPSHOT.jar
```

```powershell
cd C:\1____MY_DATA\Snyk_Rewrite_Dashboard\frontend; npm install; npm run dev
```

Open <http://localhost:5173>. API docs: <http://localhost:8080/swagger-ui.html>.

### Claude review setup

The review uses the Claude Code CLI on this machine: `claude` on PATH, `~/.local/bin/claude`, the CLI bundled with the
Claude desktop app, or `CLAUDE_CLI=<path>`. Sign it in once from a terminal (`claude auth login`), or start the backend
with `ANTHROPIC_API_KEY` set. Optional: `CLAUDE_MODEL`, `CLAUDE_MAX_BUDGET_USD`. The repository page shows the
readiness and the exact command when something is missing.

### Proving steps

Twin checks and sandbox builds run Maven and Java on this machine (one at a time) with the smallest JDK from
`VERIFY_JDK_HOMES` at or above the project's Java level; work happens under `VERIFY_WORK_DIR` and is deleted after
each run. A sandbox build runs the repository's own build: use it on repositories you trust.

### Configuration (environment variables)

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/snyk_dashboard?gsslib=sspi`, Windows user | Database |
| `SNYK_TOKEN` + `SNYK_ORG_ID` | empty | Enables the Snyk REST API as the first vulnerability source. Without it, OSV.dev is used. |
| `REPOS_ROOT` | `C:/1____MY_DATA/Claude_Agent/spring-vulnerable-repos` | Where sources live: `<root>/<owner>__<repo>`. Can be overridden per project in its Settings tab. |
| `MAVEN_CMD` | the Maven in `Claude_Agent/tools` | Used to resolve each project's real runtime classpath. |
| `ARTIFACT_CACHE` | `~/.snyk-rewrite-dashboard/artifacts` | Downloaded jars/POMs (`~/.m2` is checked first). |

## Repository page: four places, one job each

| Tab | Job |
|---|---|
| **Decide & plan** | Java → Spring Boot → library changes, net gain on every option, best-plan presets, peer outcomes, similar repositories, "Write the code changes" |
| **Snyk findings** | *Code* (Snyk Code issues by rule, Snyk's risk + fix guidance, flagged lines, "Fix with Claude"), *Snyk's jar upgrades* (Snyk's own per-jar recommendation), *All issues* |
| **Code changes** | Patches Claude wrote, whether they compile, follow-ups, coloured diff, `.patch` download |
| **Evidence** | Compatibility checks, dependency impact, roadmap & Claude review, scan history |

### Decide & plan

1. **Java** - today's release, plus only the releases a Snyk fix actually needs (each option names those fixes, e.g. "Needed by: Spring Boot 4.2.0 (267 fixed)"). A release that fixes nothing more than the one below it is not offered.
2. **Spring Boot** - stay (patches only) or move straight to a chosen release; saved on the repository (`target_boot_version`) like the Java target, so similar repositories can reuse it. Spring Boot's own jars move **only** with this decision: no later step offers "Upgrade Spring Boot", and Boot jars left vulnerable by "stay" are listed as "fixed only by moving Spring Boot (step 2)".
3. **Library changes** within those decisions - patches on what Boot ships, other libraries, last-resort pins.

**Best plans** (above step 1): the optional changes form a grouped 0/1 knapsack - value = severity-weighted fixes (critical 10, high 5, medium 2, low 1), cost = risk points from the evidence (proven/low 0, prove-first 3, unknown 4, known break 12), dependants bundled with their prerequisite. Dynamic programming over every risk budget gives the Pareto frontier; the page offers *Safe only*, *Best balance* (the knee of the frontier) and *Maximum reduction*, shown only when each removes more than the previous one.

**Other repositories with this change**: every row shows what other repositories found - sandbox builds and twin apps of the same step (matched by its action text), team-reported outcomes ("Worked here" / "Broke here" with a note, table `upgrade_outcome`), and binary API checks of the same jar versions elsewhere. A step that broke repository A is flagged in repository B before anyone applies it.

**Write the code changes** (replaces OpenRewrite): Claude Code (edit tools confined to a disposable copy, no shell) applies the decisions - build files and source (javax→jakarta, removed APIs found by the bytecode checks, Spring Boot migration items); the dashboard compiles the copy with `mvn test-compile` on the planned JDK, gives Claude one repair round with the compiler errors, and stores the `git diff` (table `change_set`). Apply with `git apply change-set-N.patch`.

### Planning rules: no duplicate or conflicting changes

- **One library, one version.** Every change that sets the same jar (an upgrade of a library you declare and of the same library as the parent of other jars; a Boot-property patch and a pin of the same jar; a fix on today's line and a later major) is merged into one change at the highest version, which fixes everything the lower ones fix.
- **Spring Boot's own jars move only with the Spring Boot decision** (step 2).
- **Spring Cloud moves as one release train with Spring Boot.** The plan uses the Spring Cloud release built for the Spring Boot version you chose (read from Maven Central: `spring-cloud-dependencies` → `spring-cloud-build`'s `spring-boot.version`, e.g. Boot 3.5 → 2025.0.x, Boot 4.0 → 2025.1.x, Boot 4.2 → 2026.0.x). No Spring Cloud starter is upgraded on its own.
- **Only published versions**, spelled as Maven Central publishes them.

Library changes are one step with three kinds, safest first: *patch a library Spring Boot ships* (same line, one property), *upgrade a library you declare* (vulnerable itself, or the one that brings vulnerable jars in), *force a version - last resort* (`<dependencyManagement>` pin). Each row names the vulnerable jars and says plainly whether your code uses them; clicking it opens the details: what it changes, will it break, how to apply and prove it, and **whether the version already runs elsewhere** - Spring Boot releases that ship it, and repositories of the portfolio that run it (with their Spring Boot version and the library that brings it in).

That last answer comes from the **dependency inventory**: `mvn dependency:tree` of every repository (tables `repo_inventory`, `repo_dependency`), built in the background - `POST /api/inventory/refresh` (only missing repositories; `?all=true` for all), `GET /api/inventory/status`, `POST /api/projects/{id}/override-evidence`.

## Migration waves (portfolio)

`/waves` splits the portfolio into cohorts that share the same upgrade problem and orders them:

- **Similarity** (defaults) = 0.40 Jaccard(open Snyk advisories) + 0.20 Jaccard(vulnerable jars, same release line: 2.13.3 = 2.13.5) + 0.30 platform (Spring Boot line 0.6, Java 0.4) + 0.10 Jaccard(Snyk Code rules). Everything is configurable for the whole team in **How similarity is calculated** (Similar repositories and Migration waves pages; table app_setting, GET/PUT /api/similarity/settings): the four weights, jar matching (exact version / release line / any version), whether Java counts and how (distance, below-17 vs 17+ band, exact), Spring Boot share and same-major score, cohort threshold, and whether Boot majors may share a cohort. Saving recomputes every score and cohort.
- **The math, shown**: a cohort's similarity matrix (every member against every other, GET /api/portfolio/cohorts/{rank}/similarity) and, for any pair, every count and list behind its score - shared vulnerabilities, common and distinct jars by exact version and by release line, all libraries from the dependency inventory, platform and code rules (GET /api/similarity/pair?a=&b=).
- **Cohorts**: average-linkage agglomerative clustering (UPGMA), never across Spring Boot majors, stopped at similarity 0.42. The **pilot** is the medoid (most similar to the rest): migrate it first; the others reuse its decisions, code changes and outcomes.
- **Effort** (≈ engineer-days): 1 + 0.5 × known API breaks (max 20) + 3 for javax→jakarta + 1.5 per Boot major + 1 for a Java upgrade; followers × (1 − 0.6 × similarity to the pilot).
- **Order**: Smith's rule (weighted shortest processing time) - value / effort descending minimises total weighted exposure over time. Waves cut the order at 50% and 80% of the reachable reduction.

`/similar` (Similar repositories) lists every repository with its cohort, Java, Spring Boot, recommended and decided targets, open / fixable vulnerabilities, known API breaks, code issues and effort; every column sorts both ways. Choose an anchor repository to add similarity to it (total, vulnerabilities, jars, platform, shared vulnerabilities, reasons), filter by cohort, Spring Boot line or minimum similarity, tick repositories, then *Plan them together* (remediation plan), *Use the anchor's decisions* (saves its Java and Boot targets on each), or *Mark in progress*.

API: `GET /api/portfolio/cohorts`, `GET /api/projects/{id}/similar`, `POST /api/projects/{id}/peer-evidence`, `POST /api/projects/{id}/outcomes`, `PUT /api/projects/{id}/target-boot`, `GET /api/projects/{id}/code-issues`, `POST|GET /api/projects/{id}/change-sets`, `GET /api/change-sets/{id}/patch`, plus `GET /api/projects/{id}/upgrade-scenarios`, `GET /api/projects/{id}/fix-plan?java=&boot=` (`boot=current` = stay).

Compatibility checks are fed to the 4-thread analysis pool by a pump (every 20 s, at most 400 in memory), so thousands can stay QUEUED in the table and survive restarts.

## Forced versions and jar search

A patch or pin **forces** a jar version that no Spring release ships. The evidence that it works is another repository that already forces the same version on the same Spring. From the dependency inventory the app knows, per repository and jar, whether the version is *forced* (differs from what its Spring Boot release - or the jar that brings it in - would give it), *from Spring Boot*, *from a library* or *declared*. Matching: exact a.b.c first, else the same a.b line (last number ignored), for the jar and for Spring (Spring Boot, else Spring Framework). Every patch / pin row says it in one line ("also forced in 5 other repos on Spring Boot 2.7 (1 exact match)" / "no other repo forces this version"); the popup lists them (POST /api/projects/{id}/forced-elsewhere).

**Jar search** (/jars): type a jar and optionally a version or a.b line; every repository that runs it, how it gets that version, its Spring Boot and Spring Framework and its other frameworks (Spring Cloud, Security, Data, Hibernate, MyBatis(-Plus), Dubbo, Struts, Quarkus, Micronaut - libraries such as Netty, Jackson or Tomcat are not frameworks). GET /api/jars/suggest, /api/jars/versions, /api/jars/search.

## Remediation plan

With repositories chosen, **Upgrade steps side by side** shows one column per repository and the planner's steps as rows - Java, Spring Boot, Spring Cloud, then every library change lined up across the repositories ("in 3 of 5", "same target everywhere") and the result. **Phased schedule** is the capacity-bounded schedule, burn-down and tracking.

## How package versions are identified

Every package version is a **Package URL** — `pkg:maven/com.fasterxml.jackson.core/jackson-databind@2.13.5`.
It maps one-to-one to Maven/Gradle `group:artifact:version`, and it is the key both the Snyk REST API
(`/orgs/{org}/packages/{purl}/issues`) and OSV.dev accept. Net gain/loss always compares both versions with
the **same** source, cached for 7 days in `version_risk_profile`.

## What the compatibility analysis checks

| Check | Tooling | Catches |
|---|---|---|
| JDK level | class-file major version of the new jar vs the project's lowest `release/source/target` | `UnsupportedClassVersionError`, "class file has wrong version" |
| API diff | `javap -protected -s` on old and new jar → removed classes, removed / re-signatured members (inherited members resolved through the supertype graph) | the raw list of what disappeared |
| Your source | import / usage index over every module (`.java`, `.kt`, `.groovy`); sibling modules count as first-party | compile errors |
| Your bytecode | if `target/classes` exists: `jdeps` + `javap -v` constant pool → exact member references | certain `NoSuchMethodError` |
| Other dependencies | every jar on the resolved runtime classpath (`mvn dependency:list`), `jdeps` then constant-pool scan | runtime `NoClassDefFoundError` / `NoSuchMethodError` in *transitive* code paths |
| Missing classes | `jdeps -cp <classpath>` on old and new jar; only **newly** unresolved classes reported | the new version needs something nobody provides |
| Convergence | new version's effective POM vs resolved classpath versions | built against jackson-core 2.18, project still resolves 2.13 |
| Semver | major jump | behavioural changes linkage checks can't see |

Verdict: any blocker → **BREAKING**, any major → **REVIEW**, else **COMPATIBLE**. Confidence drops when the
classpath had to be approximated or sources weren't found.

Real example from this portfolio — `1024-lab/smart-admin`, jackson-databind 2.13.5 → 2.18.12: **BREAKING**,
because `log4j-core 2.17.2` calls `DeserializationContext.mappingException(Class, JsonToken)` and
`swagger-core` calls `BeanDescription.findJsonValueMethod()`, both removed. Neither shows up at compile time.

## Repository layout

```
backend/    Spring Boot 4.2 (Java 21), PostgreSQL + Flyway       -> see ARCHITECTURE.md
frontend/   React 19 + Vite + TypeScript, atomic design            -> see ARCHITECTURE.md
```

## Known limitations

- Source usage of removed *members* is lexical (no type resolution); it is confirmed exactly only when compiled classes exist. Build the project once (`mvn compile`) for HIGH confidence.
- Running `mvn dependency:list` executes the project's Maven build model (plugins/extensions) — only point it at repositories you trust.
- Gradle projects get source + JDK + API checks; their classpath is not yet resolved (a `ClasspathResolver` for Gradle is the extension point).
- Behavioural changes (defaults, config keys, `javax` → `jakarta`) are outside what linkage analysis can see; major jumps are flagged for that reason.
