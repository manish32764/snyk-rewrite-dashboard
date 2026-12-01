import { http, toQuery } from './httpClient';
import type { Scenario, Severity, SeverityCounts } from './types';

// ----------------------------------------------------------------------------------------- shared outcomes

export type Outcome = 'WORKS' | 'BREAKS';

export interface PeerOutcome {
  outcomeId: number | null;
  projectId: number;
  slug: string;
  /** MANUAL (a person reported it), REPO_BUILD (sandbox build with tests), TWIN_APP */
  source: string;
  outcome: Outcome;
  detail: string | null;
  bootVersion: string | null;
  javaRelease: number | null;
  at: string | null;
}

export interface JarPeers {
  packageName: string;
  toVersion: string;
  compatible: number;
  review: number;
  breaking: number;
  breakingIn: string[];
}

export interface StepPeers {
  action: string;
  outcomes: PeerOutcome[];
  jars: JarPeers[];
}

export interface StepRef {
  action: string;
  jars: { packageName: string; toVersion: string }[];
}

// ------------------------------------------------------------------------------------------- Snyk Code

export interface CodeLine {
  number: number;
  text: string;
  flagged: boolean;
}

export interface CodeIssue {
  id: number;
  severity: Severity;
  file: string;
  line: number | null;
  snippet: CodeLine[];
}

export interface RuleGroup {
  ruleId: string;
  title: string;
  cwe: string | null;
  severity: Severity;
  tests: boolean;
  risk: string | null;
  fix: string | null;
  count: number;
  files: number;
  issues: CodeIssue[];
}

export interface CodeOverview {
  open: number;
  inProduction: number;
  inTests: number;
  bySeverity: Record<Severity, number>;
  rules: RuleGroup[];
  sourcesFound: boolean;
}

// ------------------------------------------------------------------------------------------- change sets

export type ChangeSetVerdict = 'COMPILES' | 'DOES_NOT_COMPILE' | 'NOT_BUILT' | 'NO_CHANGE';

export interface ChangeSet {
  id: number;
  projectId: number;
  kind: 'UPGRADE' | 'CODE_FIX';
  title: string;
  request: Record<string, unknown> | null;
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  verdict: ChangeSetVerdict | null;
  progress: string | null;
  result: {
    summary?: string;
    steps?: string[];
    files?: { file: string; added: number; removed: number }[];
    report?: {
      edits?: { file: string; change: string }[];
      fixes?: { issueId: number; fixed: boolean; file: string; change: string; reason: string }[];
      manualFollowUps?: string[];
      risks?: string[];
    };
    notes?: string;
    build?: { ok: boolean; timedOut: boolean; seconds: number; errors: string[] };
    firstBuildErrors?: string[];
    rounds?: { model: string; turns: number; costUsd: number }[];
  } | null;
  logTail: string | null;
  error: string | null;
  costUsd: number | null;
  requestedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  hasPatch: boolean;
}

// ------------------------------------------------------------------------------------------- cohorts

export interface CohortMember {
  projectId: number;
  slug: string;
  javaNow: number | null;
  bootNow: string | null;
  recJava: number | null;
  recBoot: string | null;
  decidedJava: number | null;
  decidedBoot: string | null;
  open: number;
  fixable: number;
  breaking: number;
  codeOpen: number;
  effort: number;
  similarityToPilot: number;
  pilot: boolean;
}

export interface Cohort {
  rank: number;
  wave: number;
  name: string;
  bootLine: string | null;
  java: number | null;
  pilotId: number;
  pilotSlug: string;
  members: CohortMember[];
  open: number;
  fixable: number;
  value: number;
  effort: number;
  ratio: number;
  cohesion: number;
  sharedAdvisories: number;
  sharedRatio: number;
  sharedJars: string[];
  target: string | null;
  jakarta: boolean;
  cumulativeFixed: number;
  cumulativeShare: number;
}

export interface CohortPortfolio {
  computedAt: string;
  settings: SimilaritySettings;
  repositories: number;
  open: number;
  fixable: number;
  cohorts: Cohort[];
  method: Record<string, string>;
}

export interface SimilarRepo {
  projectId: number;
  slug: string;
  similarity: { total: number; vulnerabilities: number; jars: number; platform: number; code: number };
  bootNow: string | null;
  javaNow: number | null;
  decidedJava: number | null;
  decidedBoot: string | null;
  recJava: number | null;
  recBoot: string | null;
  sharedAdvisories: number;
  reasons: string[];
  sameCohort: boolean;
}

export const decisionsApi = {
  planBoot: (id: number, version: string | null) => http.put<{ version: string | null }>(`/projects/${id}/target-boot`, { version }),
  peers: (id: number, steps: StepRef[]) => http.post<StepPeers[]>(`/projects/${id}/peer-evidence`, { steps, includeSelf: true }),
  recordOutcome: (id: number, body: { stepAction: string; outcome: Outcome; detail?: string; packageName?: string; toVersion?: string }) =>
    http.post<{ id: number }>(`/projects/${id}/outcomes`, body),
  deleteOutcome: (outcomeId: number) => http.delete<void>(`/outcomes/${outcomeId}`),
  codeIssues: (id: number) => http.get<CodeOverview>(`/projects/${id}/code-issues`),
  changeSets: (id: number) => http.get<ChangeSet[]>(`/projects/${id}/change-sets`),
  upgradeChanges: (id: number, scenario: Scenario, skip: string[]) =>
    http.post<ChangeSet>(`/projects/${id}/change-sets`, { kind: 'UPGRADE', java: scenario.java, boot: scenario.boot, skip }),
  fixCode: (id: number, issueIds: number[]) => http.post<ChangeSet>(`/projects/${id}/change-sets`, { kind: 'CODE_FIX', issueIds }),
  patch: (csId: number) => http.get<string>(`/change-sets/${csId}/patch`),
  patchUrl: (csId: number) => `/api/change-sets/${csId}/patch`,
  cohorts: (refresh = false) => http.get<CohortPortfolio>(`/portfolio/cohorts${toQuery({ refresh: refresh || undefined })}`),
  similar: (id: number, limit = 8) => http.get<SimilarRepo[]>(`/projects/${id}/similar${toQuery({ limit })}`),
};

// ------------------------------------------------------------------------------------------- dependency inventory

/** One repository already running the jar at this release line (that version or newer), and what brings it in. */
export interface JarUsage {
  projectId: number;
  slug: string;
  version: string;
  bootVersion: string | null;
  parent: string | null;
  parentVersion: string | null;
  root: string | null;
  rootVersion: string | null;
  declaredDirectly: boolean;
}

export interface OverrideEvidence {
  packageName: string;
  toVersion: string;
  /** Spring Boot releases whose own BOM ships this line at this version or newer: tested by Spring. */
  shippedBy: { bootVersion: string; version: string }[];
  usages: JarUsage[];
  /** What brings the jar into this repository today. */
  here: JarUsage | null;
}

export interface InventoryStatus {
  repositories: number;
  done: number;
  failed: number;
  unsupported: number;
  running: boolean;
  lastResolvedAt: string | null;
}

export const inventoryApi = {
  status: () => http.get<InventoryStatus>('/inventory/status'),
  refresh: (all = false) => http.post<InventoryStatus>(`/inventory/refresh${all ? '?all=true' : ''}`),
  evidence: (id: number, jars: { packageName: string; toVersion: string }[]) =>
    http.post<OverrideEvidence[]>(`/projects/${id}/override-evidence`, { jars }),
};

// ------------------------------------------------------------------------------------------- similarity math

export type JarMatch = 'EXACT' | 'RELEASE_LINE' | 'LIBRARY';
export type JavaRule = 'DISTANCE' | 'BAND' | 'EXACT';

export interface SimilaritySettings {
  weightVulnerabilities: number;
  weightJars: number;
  weightPlatform: number;
  weightCode: number;
  jarMatch: JarMatch;
  includeJava: boolean;
  javaRule: JavaRule;
  bootShare: number;
  bootSameMajor: number;
  cohortThreshold: number;
  separateBootMajors: boolean;
}

export interface SimCell {
  total: number;
  vulnerabilities: number;
  jars: number;
  platform: number;
  code: number;
}

export interface CohortMatrix {
  rank: number;
  name: string;
  members: { projectId: number; slug: string; bootNow: string | null; javaNow: number | null; pilot: boolean }[];
  matrix: (SimCell | null)[][];
  cohesion: number;
  minimum: number;
  maximum: number;
  averageToOthers: number[];
}

export interface SetMath {
  countA: number;
  countB: number;
  shared: number;
  union: number;
  score: number;
}

export interface PairMath {
  a: { projectId: number; slug: string; bootNow: string | null; javaNow: number | null };
  b: { projectId: number; slug: string; bootNow: string | null; javaNow: number | null };
  total: number;
  formula: string;
  settings: SimilaritySettings;
  vulnerabilities: SetMath;
  sharedAdvisories: { id: string; title: string; severity: string; library: string }[];
  onlyA: number;
  onlyB: number;
  jarsExact: SetMath;
  jarsSameLine: SetMath;
  commonJars: { library: string; versionA: string; versionB: string; match: 'exact' | 'same line' | 'different line' }[];
  jarsOnlyA: string[];
  jarsOnlyB: string[];
  libraries: {
    available: boolean;
    note: string;
    totalA: number;
    totalB: number;
    sharedLibraries: number;
    sharedExactVersion: number;
    scoreByLibrary: number;
    sharedNames: string[];
    onlyA: string[];
    onlyB: string[];
  };
  platform: { bootA: string | null; bootB: string | null; bootScore: number; javaA: number | null; javaB: number | null; javaScore: number; score: number };
  codeRules: SetMath;
  sharedRules: string[];
  rulesOnlyA: string[];
  rulesOnlyB: string[];
}

export const similarityApi = {
  settings: () => http.get<SimilaritySettings>('/similarity/settings'),
  saveSettings: (s: SimilaritySettings) => http.put<CohortPortfolio>('/similarity/settings', s),
  cohort: (rank: number) => http.get<CohortMatrix>(`/portfolio/cohorts/${rank}/similarity`),
  pair: (a: number, b: number) => http.get<PairMath>(`/similarity/pair?a=${a}&b=${b}`),
};

/** One repository's upgrade as an Excel workbook (saved decisions unless a scenario and unticked changes are given). */
export const upgradeWorkbookUrl = (id: number, scenario?: Scenario | null, skip?: string[]) => {
  const q = new URLSearchParams();
  if (scenario?.java) q.set('java', String(scenario.java));
  if (scenario?.boot) q.set('boot', scenario.boot);
  if (skip?.length) q.set('skip', skip.join(','));
  const qs = q.toString();
  return `/api/projects/${id}/upgrade.xlsx${qs ? `?${qs}` : ''}`;
};

// ------------------------------------------------------------------------------------------- forced versions, jar search

/** A version of a jar: how many repositories run it, and for how many Snyk recommends upgrading to it. */
export interface JarVersion {
  version: string;
  repositories: number;
  recommendedFor: number;
}

export type Match = 'EXACT' | 'LINE' | 'OTHER';
export type How = 'FORCED' | 'MANAGED' | 'FROM_PARENT' | 'DIRECT';

export interface ForcedMatch {
  projectId: number;
  slug: string;
  version: string;
  jarMatch: Match;
  springName: string | null;
  springVersion: string | null;
  springMatch: Match;
  /** The version Spring Boot (or the jar's parent) would give that repository - it forces another one. */
  expected: string | null;
  parent: string | null;
  parentVersion: string | null;
}

export interface ForcedElsewhere {
  packageName: string;
  toVersion: string;
  springName: string | null;
  springVersion: string | null;
  matches: ForcedMatch[];
  exact: number;
  sameLine: number;
}

export interface JarHit {
  projectId: number;
  slug: string;
  coordinate: string;
  version: string;
  how: How;
  expected: string | null;
  expectedFrom: string | null;
  parent: string | null;
  parentVersion: string | null;
  bootVersion: string | null;
  springVersion: string | null;
  frameworks: { name: string; version: string }[];
  match: Match;
}

export const jarApi = {
  suggest: (q: string) => http.get<{ coordinate: string; repositories: number; versions: number }[]>(`/jars/suggest?q=${encodeURIComponent(q)}`),
  versions: (coordinate: string) => http.get<JarVersion[]>(`/jars/versions?coordinate=${encodeURIComponent(coordinate)}`),
  search: (coordinate: string, version: string, forcedOnly: boolean) =>
    http.get<JarHit[]>(
      `/jars/search?coordinate=${encodeURIComponent(coordinate)}${version ? `&version=${encodeURIComponent(version)}` : ''}${forcedOnly ? '&forcedOnly=true' : ''}`,
    ),
  forcedElsewhere: (id: number, springBoot: string | null, jars: { packageName: string; toVersion: string }[]) =>
    http.post<ForcedElsewhere[]>(`/projects/${id}/forced-elsewhere`, { springBoot, jars }),
};

// ------------------------------------------------------------------------------------------- jar explorer

/** REPORT: open issues in the uploaded Snyk reports; CLEAN: a scanned repository runs it with none; SNYK_DB: Snyk's public database; UNKNOWN: never scanned nor fetched. */
export type VulnSource = 'REPORT' | 'CLEAN' | 'SNYK_DB' | 'UNKNOWN';

export interface Vulns {
  source: VulnSource;
  critical: number;
  high: number;
  medium: number;
  low: number;
  total: number;
}

export const NO_VULNS: Vulns = { source: 'CLEAN', critical: 0, high: 0, medium: 0, low: 0, total: 0 };

export interface JarAdvisory {
  id: string;
  severity: Severity;
  title: string;
}

/** Snyk says: upgrade `via` to `toVersion` (for a transitive jar, `via` is the direct dependency that brings it in). */
export interface JarRecommendation {
  via: string;
  toVersion: string;
  repositories: number;
}

export interface CatalogEntry {
  coordinate: string;
  family: string;
  repositories: number;
  directRepositories: number;
  versions: number;
  vulns: Vulns;
  vulnerableRepositories: number;
  vulnerableVersions: { version: string; vulns: Vulns; repositories: number }[];
  recommended: JarRecommendation[];
  /** Vulnerabilities of the jars this jar brings in (Snyk: introduced through it). */
  brings: Vulns;
  bringsJars: number;
}

export interface TreeNode {
  coordinate: string;
  version: string | null;
  repositories: number;
  directRepositories: number;
  vulns: Vulns;
  vulnerableBelow: number;
  vulnsBelow: number;
  /** Vulnerabilities of every distinct jar version below this node, by severity. */
  below: Vulns;
  /** Own + below: the node's roll-up. */
  rollup: Vulns;
  cycle: boolean;
  truncated: boolean;
  children: TreeNode[];
}

export interface ParentNode {
  coordinate: string;
  version: string;
  repositories: number;
  directRepositories: number;
  vulns: Vulns;
  truncated: boolean;
  parents: ParentNode[];
}

export interface JarTree {
  coordinate: string;
  version: string | null;
  source: 'PORTFOLIO' | 'POM' | 'NONE';
  repositories: number;
  directRepositories: number;
  vulns: Vulns;
  advisories: JarAdvisory[];
  recommended: JarRecommendation[];
  children: TreeNode[];
  broughtBy: ParentNode[];
  below: Vulns;
  vulnerableBelow: number;
  rollup: Vulns;
}

export interface TransitiveDep {
  coordinate: string;
  version: string | null;
  depth: number;
  via: string;
  vulns: Vulns;
}

export interface CompareColumn {
  version: string;
  source: JarTree['source'];
  repositories: number;
  recommendedFor: number;
  own: Vulns;
  advisories: JarAdvisory[];
  transitive: TransitiveDep[];
  transitiveTotal: Vulns;
  vulnerableTransitive: number;
  unknownTransitive: number;
}

export type LandscapePoint = Omit<CompareColumn, 'advisories' | 'transitive'>;

/** One version of a jar, or of a framework (all its jars at that version): own + everything brought in, each jar once. */
export interface RollupVersion {
  version: string;
  repositories: number;
  jars: number;
  own: Vulns;
  transitive: Vulns;
  total: Vulns;
  vulnerableJars: number;
  unknownJars: number;
}

export interface RollupJar {
  coordinate: string;
  version: string;
  own: boolean;
  /** The jar of the version that brings it in. */
  via: string;
  depth: number;
  repositories: number;
  vulns: Vulns;
  advisories: JarAdvisory[];
}

/** A node of one version's breakdown; `vulns` is always the subtotal of the node and everything below it. */
export interface BreakdownNode {
  kind: 'VERSION' | 'JAR' | 'FAMILY';
  name: string;
  coordinate: string | null;
  version: string | null;
  repositories: number;
  vulns: Vulns;
  /** A jar's own share of `vulns`. */
  own: Vulns;
  children: BreakdownNode[];
  advisories: JarAdvisory[];
}

export type RollupScope = { family: string } | { coordinate: string };
const scopeQuery = (s: RollupScope) => ('family' in s ? `family=${encodeURIComponent(s.family)}` : `coordinate=${encodeURIComponent(s.coordinate)}`);

/** Download link of a version's vulnerability tree as JSON (jar-vulnerability-tree/1). */
export const rollupExportUrl = (s: RollupScope, version: string) => `/api/jars/rollup/export?${scopeQuery(s)}&version=${encodeURIComponent(version)}`;

/** Downloads one JSON file per version (spaced out so the browser accepts several downloads). */
export function downloadRollupJson(s: RollupScope, versions: string[]) {
  versions.forEach((v, i) =>
    setTimeout(() => {
      const a = document.createElement('a');
      a.href = rollupExportUrl(s, v);
      a.download = '';
      document.body.appendChild(a);
      a.click();
      a.remove();
    }, i * 400),
  );
}

export const rollupApi = {
  versions: (s: RollupScope) => http.get<RollupVersion[]>(`/jars/rollup?${scopeQuery(s)}`),
  breakdown: (s: RollupScope, version: string) => http.get<BreakdownNode>(`/jars/rollup/breakdown?${scopeQuery(s)}&version=${encodeURIComponent(version)}`),
  detail: (s: RollupScope, version: string) => http.get<RollupJar[]>(`/jars/rollup/detail?${scopeQuery(s)}&version=${encodeURIComponent(version)}`),
};

export const explorerApi = {
  /** The server leaves out empty lists and "none reported" counts; filled back in here. */
  catalog: () =>
    http.get<Partial<CatalogEntry>[]>('/jars/catalog').then((list) =>
      list.map(
        (e): CatalogEntry => ({
          coordinate: e.coordinate!,
          family: e.family ?? 'Other',
          repositories: e.repositories ?? 0,
          directRepositories: e.directRepositories ?? 0,
          versions: e.versions ?? 0,
          vulns: e.vulns ?? NO_VULNS,
          vulnerableRepositories: e.vulnerableRepositories ?? 0,
          vulnerableVersions: e.vulnerableVersions ?? [],
          recommended: e.recommended ?? [],
          brings: e.brings ?? NO_VULNS,
          bringsJars: e.bringsJars ?? 0,
        }),
      ),
    ),
  tree: (coordinate: string, version: string | null) =>
    http.get<JarTree>(`/jars/tree?coordinate=${encodeURIComponent(coordinate)}${version ? `&version=${encodeURIComponent(version)}` : ''}`),
  landscape: (coordinate: string) => http.get<LandscapePoint[]>(`/jars/landscape?coordinate=${encodeURIComponent(coordinate)}`),
  compare: (coordinate: string, versions: string[]) => http.post<CompareColumn[]>('/jars/compare', { coordinate, versions }),
  fetchMissing: (jars: { packageName: string; toVersion: string }[]) => http.post<{ fetched: number }>('/jars/snyk/fetch-missing', { jars }),
};

// ------------------------------------------------------------------------------------------- Snyk per version

export interface SnykVuln {
  id: string;
  severity: 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';
  title: string;
}

export interface VersionVulns {
  version: string;
  status: 'OK' | 'NOT_FOUND' | 'FAILED' | 'NOT_FETCHED';
  critical: number;
  high: number;
  medium: number;
  low: number;
  total: number;
  vulns: SnykVuln[];
  fetchedAt: string | null;
  url: string;
  error: string | null;
}

export const snykVersionsApi = {
  stored: (coordinate: string, versions: string[]) => http.post<VersionVulns[]>('/jars/snyk', { coordinate, versions }),
  refresh: (coordinate: string, versions: string[]) => http.post<VersionVulns[]>('/jars/snyk/refresh', { coordinate, versions }),
};

// ------------------------------------------------------------------------------------------- unused dependencies

export type UsageVerdict = 'REMOVE' | 'CHECK' | 'KEEP' | 'KEEP_CHANGE_SCOPE' | 'DECLARE';

export interface DependencyFinding {
  id: number;
  module: string;
  coordinate: string;
  version: string | null;
  scope: string | null;
  finding: 'UNUSED_DECLARED' | 'USED_UNDECLARED';
  category: string;
  verdict: UsageVerdict;
  reason: string;
  removesJars: string[];
  removesVulns: SeverityCounts;
  proofStatus: 'QUEUED' | 'RUNNING' | 'REMOVABLE' | 'NEEDED' | 'INCONCLUSIVE' | 'FAILED' | null;
  proof: { summary?: string; removedFrom?: string[]; build?: { errors?: string[] } } | null;
}

export interface DependencyAnalysis {
  projectId: number;
  status: 'NOT_RUN' | 'RUNNING' | 'DONE' | 'FAILED' | 'UNSUPPORTED';
  error: string | null;
  modules: number;
  startedAt: string | null;
  finishedAt: string | null;
  findings: DependencyFinding[];
  running: boolean;
}

export const usageApi = {
  get: (id: number) => http.get<DependencyAnalysis>(`/projects/${id}/unused-dependencies`),
  run: (id: number) => http.post<DependencyAnalysis>(`/projects/${id}/unused-dependencies/run`),
  prove: (findingId: number) => http.post<{ status: string }>(`/dependency-findings/${findingId}/prove`),
};

// ------------------------------------------------------------------------------------------- repository imports

export type ImportStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED';

export interface ImportJob {
  id: number;
  source: 'FOLDER' | 'GIT';
  slug: string;
  sourceUrl: string | null;
  localPath: string | null;
  status: ImportStatus;
  step: string | null;
  notes: string | null;
  error: string | null;
  projectId: number | null;
  createdAt: string;
  finishedAt: string | null;
}

export interface ImportTooling {
  git: boolean;
  snyk: boolean;
  snykNote: string | null;
  reposRoot: string;
}

export interface DataSummary {
  schemaVersion: string;
  exportedAt: string;
  projects: number;
  tables: { table: string; rows: number }[];
}

export const importApi = {
  list: () => http.get<ImportJob[]>('/imports'),
  tooling: () => http.get<ImportTooling>('/imports/tooling'),
  folder: (folder: string) => http.post<ImportJob[]>('/imports/folder', { folder }),
  /** The token is sent once for the clone; the server does not store it. */
  urls: (urls: string[], token: string) => http.post<ImportJob[]>('/imports/urls', { urls, token: token || null }),
  sheet: (file: File, token: string) => {
    const form = new FormData();
    form.append('file', file);
    if (token) form.append('token', token);
    return http.upload<ImportJob[]>('/imports/sheet', form);
  },
  retry: (id: number) => http.post<ImportJob>(`/imports/${id}/retry`, {}),
  exportUrl: '/api/data/export',
  load: (file: File) => {
    const form = new FormData();
    form.append('file', file);
    return http.upload<DataSummary>('/data/import', form);
  },
};
