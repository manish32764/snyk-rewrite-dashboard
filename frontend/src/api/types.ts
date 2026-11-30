/** Wire types mirroring the backend DTOs. Kept in one place so a contract change is one diff. */

export type Severity = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';
export type BuildTool = 'MAVEN' | 'GRADLE' | 'UNKNOWN';
export type Verdict = 'COMPATIBLE' | 'REVIEW' | 'BREAKING';
export type AnalysisStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
export type IssueStatus = 'OPEN' | 'RESOLVED' | 'IGNORED';
export type IssueType = 'DEPENDENCY' | 'CODE';

export interface SeverityCounts {
  critical: number;
  high: number;
  medium: number;
  low: number;
}

export interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

export interface PortfolioFilter {
  search?: string;
  projectIds?: number[];
  buildTool?: BuildTool;
  minSeverity?: Severity;
}

export interface PortfolioSummary {
  projects: number;
  projectsWithCritical: number;
  open: SeverityCounts;
  openDependency: number;
  openCode: number;
  resolved: number;
  resolutionRate: number;
  vulnerablePackages: number;
  upgradeCandidates: number;
  lastScannedAt: string | null;
}

export interface ProjectRow {
  id: number;
  slug: string;
  displayName: string;
  buildTool: BuildTool;
  javaRelease: number | null;
  open: SeverityCounts;
  openDependency: number;
  openCode: number;
  resolved: number;
  tracked: number;
  resolutionRate: number;
  riskScore: number;
  lastScannedAt: string | null;
}

export interface TrendPoint {
  day: string;
  open: SeverityCounts;
  resolvedThatDay: number;
  newThatDay: number;
}

export interface PackageHotspot {
  packageId: number;
  ecosystem: string;
  packageName: string;
  open: SeverityCounts;
  projectsAffected: number;
  advisories: number;
  versionsInUse: string[];
  upgradeLines: { line: string; target: string | null; majorJump: boolean; projects: number }[];
  fixEffort: { sameMajor: number; major: number; noFix: number };
}

export interface ProjectDetail {
  summary: ProjectRow;
  sourceUrl: string | null;
  localPath: string | null;
  resolvedWorkspace: string | null;
  /** Java release decided in the Upgrade planner; null = not decided. */
  targetJavaRelease: number | null;
}

export interface IssueView {
  id: number;
  type: IssueType;
  status: IssueStatus;
  severity: Severity;
  title: string;
  module: string;
  packageName: string | null;
  installedVersion: string | null;
  recommendedVersion: string | null;
  fixedVersions: string[];
  direct: boolean | null;
  introducedThrough: string | null;
  advisoryId: string | null;
  advisoryUrl: string | null;
  cves: string[];
  cvss: number | null;
  ruleId: string | null;
  filePath: string | null;
  line: number | null;
  firstSeenAt: string;
  lastSeenAt: string;
  resolvedAt: string | null;
}

export interface SnapshotView {
  id: number;
  uploadId: number;
  fileName: string;
  scannedAt: string;
  observed: SeverityCounts;
  newIssues: number;
  reopened: number;
  resolved: number;
  dependencies: boolean;
  code: boolean;
}

export interface UpgradePlanRow {
  id: number;
  module: string;
  ecosystem: string;
  packageName: string;
  currentVersion: string;
  targetVersion: string | null;
  direct: boolean | null;
  introducedThrough: string | null;
  fixes: SeverityCounts;
  majorVersionJump: boolean;
  analysisId: number | null;
  analysisStatus: AnalysisStatus | null;
  verdict: Verdict | null;
  requiredJavaRelease: number | null;
  projectJavaRelease: number | null;
}

export type IntelligenceSource = 'SNYK' | 'OSV' | 'UPLOADED_REPORTS';

export interface UpgradeImpact {
  packageName: string;
  purlFrom: string;
  purlTo: string;
  fromVersion: string;
  toVersion: string;
  source: IntelligenceSource | null;
  current: SeverityCounts | null;
  target: SeverityCounts | null;
  delta: SeverityCounts | null;
  fixed: string[];
  introduced: string[];
  riskReduction: number;
  net: 'NET_GAIN' | 'NET_LOSS' | 'NEUTRAL' | 'UNKNOWN';
  majorJump: boolean;
}

export interface VersionCandidate {
  version: string;
  sameMajor: boolean;
  counts: SeverityCounts;
  source: IntelligenceSource;
  riskReduction: number;
  clean: boolean;
}

export interface AnalysisView {
  id: number;
  projectId: number;
  packageName: string;
  fromVersion: string;
  toVersion: string;
  status: AnalysisStatus;
  verdict: Verdict | null;
  confidence: 'HIGH' | 'MEDIUM' | 'LOW' | null;
  projectJavaRelease: number | null;
  requiredJavaRelease: number | null;
  findingsBySeverity: Partial<Record<FindingSeverity, number>>;
  requestedAt: string;
  completedAt: string | null;
  errorMessage: string | null;
  /** The Java the verdict is judged against: the planned target if one is decided, else today's release. */
  plannedJavaRelease: number | null;
}

export type FindingSeverity = 'BLOCKER' | 'MAJOR' | 'MINOR' | 'INFO';

export interface CompatibilityFinding {
  id: number;
  kind: string;
  severity: FindingSeverity;
  symbol: string;
  detail: string;
  location: string | null;
  evidence: Record<string, unknown>;
}

export interface AnalysisDetail {
  analysis: AnalysisView;
  summary: Record<string, unknown>;
  findings: CompatibilityFinding[];
}

export interface UploadView {
  id: number;
  fileName: string;
  sizeBytes: number;
  format: string | null;
  status: 'RECEIVED' | 'PARSING' | 'COMPLETED' | 'FAILED';
  projectHint: string | null;
  findingsParsed: number;
  projectsAffected: number;
  warnings: string[];
  errorMessage: string | null;
  uploadedAt: string;
  completedAt: string | null;
  duplicate: boolean;
}

export interface SourceSnippet {
  path: string;
  startLine: number;
  highlightLine: number;
  totalLines: number;
  lines: string[];
}

/** A place in the project's own sources, as recorded by the source scanner. */
export interface SourceUsage {
  file: string;
  line: number;
  evidence?: string;
}

export interface ProblemDetail {
  title?: string;
  detail?: string;
  status?: number;
}

// ---- Remediation planning

export type PlanStrategy = 'BALANCED' | 'CRITICAL_FIRST' | 'QUICK_WINS';

export interface PlanRequest {
  projectIds: number[];
  strategy: PlanStrategy;
  capacity: number;
  maxPhases: number;
  includeCode: boolean;
  deferBreaking: boolean;
}

/** How a grouped upgrade is delivered, most preferred first. */
export type SolutionType =
  | 'SPRING_BOOT'
  | 'BOOT_PROPERTY'
  | 'RELEASE_TRAIN'
  | 'DIRECT'
  | 'PARENT_UPGRADE'
  | 'VERSION_PIN'
  | 'JAVA_MIGRATION';

/** A vulnerable jar fixed by a solution; toVersion is null when it moves with the parent that pulls it in. */
export interface SolutionMember {
  packageName: string;
  fromVersion: string;
  toVersion: string | null;
  direct: boolean;
  via: string | null;
  fixes: SeverityCounts;
}

export interface Solution {
  type: SolutionType | null;
  step: 'IN_LINE' | 'NEXT_MAJOR' | null;
  how: string | null;
  members: SolutionMember[];
  notes: string[];
  requiredJava: number | null;
  jakarta: boolean;
  issueIds: number[];
}

export interface WorkItem {
  id: string;
  projectId: number;
  projectSlug: string;
  kind: 'UPGRADE' | 'CODE_FIX';
  title: string;
  packageName: string | null;
  fromVersion: string | null;
  toVersion: string | null;
  modules: number;
  fixes: SeverityCounts;
  cost: number;
  verdict: Verdict | null;
  analysisId: number | null;
  reasons: string[];
  solution: Solution;
  prerequisites: string[];
}

export interface PlanPhase {
  number: number;
  cost: number;
  value: number;
  fixes: SeverityCounts;
  remainingAfter: SeverityCounts;
  remainingRiskAfter: number;
  reposCompleted: string[];
  items: WorkItem[];
}

export interface PlanRepo {
  projectId: number;
  slug: string;
  openNow: SeverityCounts;
  plannedFixes: SeverityCounts;
  residual: SeverityCounts;
  items: number;
  cost: number;
  completedInPhase: number | null;
}

export interface PlanView {
  request: PlanRequest;
  totals: {
    openNow: SeverityCounts;
    plannedFixes: SeverityCounts;
    residual: SeverityCounts;
    riskNow: number;
    riskAfter: number;
    items: number;
    cost: number;
    phases: number;
    repos: number;
    reposCleared: number;
    unscheduled: number;
  };
  phases: PlanPhase[];
  repositories: PlanRepo[];
  unscheduled: WorkItem[];
  assumptions: string[];
}

// ---- Tracked plans

export type ItemStatus = 'PLANNED' | 'IN_PROGRESS' | 'DONE' | 'SKIPPED';

export interface TrackedPlanSummary {
  id: number;
  name: string;
  status: 'ACTIVE' | 'ARCHIVED';
  strategy: PlanStrategy;
  capacity: number;
  projectIds: number[];
  includeCode: boolean;
  deferBreaking: boolean;
  createdAt: string;
  lastReconciledAt: string | null;
  replacedById: number | null;
  phases: number;
  currentPhase: number;
  itemsDone: number;
  itemsSkipped: number;
  itemsTotal: number;
  pointsDone: number;
  pointsTotal: number;
  baseline: SeverityCounts;
  baselineRisk: number;
  openNow: SeverityCounts;
  riskNow: number;
  plannedRiskNow: number;
  onTrack: boolean;
}

export interface TrackedItem {
  id: number;
  itemKey: string;
  phase: number;
  projectId: number;
  projectSlug: string;
  kind: 'UPGRADE' | 'CODE_FIX';
  title: string;
  packageName: string | null;
  fromVersion: string | null;
  toVersion: string | null;
  fixes: SeverityCounts;
  cost: number;
  verdict: Verdict | null;
  analysisId: number | null;
  reasons: string[];
  status: ItemStatus;
  resolvedByScan: boolean;
  statusChangedAt: string;
  solution: Solution;
  prerequisites: string[];
}

export interface TrackedPhase {
  number: number;
  itemsDone: number;
  itemsTotal: number;
  pointsDone: number;
  pointsTotal: number;
  plannedRiskAfter: number;
  items: TrackedItem[];
}

export interface ProgressPoint {
  recordedAt: string;
  trigger: 'CREATED' | 'SCAN' | 'MANUAL' | 'REFRESH';
  itemsDone: number;
  itemsTotal: number;
  pointsDone: number;
  pointsTotal: number;
  open: SeverityCounts;
  openRisk: number;
}

export interface TrackedPlanDetail {
  summary: TrackedPlanSummary;
  phases: TrackedPhase[];
  progress: ProgressPoint[];
}

/** One grouped fix for one repository, as computed by the upgrade grouper. */
export interface FixGroup {
  id: string;
  kind: Exclude<SolutionType, 'JAVA_MIGRATION'>;
  step: 'IN_LINE' | 'NEXT_MAJOR';
  lead: string;
  fromVersion: string;
  toVersion: string;
  action: string;
  how: string;
  members: SolutionMember[];
  fixes: SeverityCounts;
  prerequisite: string | null;
  requiredJava: number | null;
  jakarta: boolean;
  notes: string[];
  issueIds: number[];
}

export interface FixSolution {
  group: FixGroup;
  verification: {
    analysisId: number | null;
    status: string | null;
    verdict: Verdict | null;
    blockers: number;
    majors: number;
    requiredJava: number | null;
    analysedMembers: number;
    /** Every jar of the step that has a binary check, worst first. */
    checks: { packageName: string; fromVersion: string; toVersion: string; analysisId: number; status: string; verdict: Verdict | null; blockers: number; majors: number }[];
  };
  requiredJava: number | null;
  needsNewerJava: boolean;
}

export interface UnfixedJar {
  packageName: string;
  installedVersion: string;
  direct: boolean;
  via: string | null;
  open: SeverityCounts;
  advice: string;
}

export interface RepoFixPlan {
  projectId: number;
  slug: string;
  javaRelease: number | null;
  javaSource: string | null;
  bootVersion: string | null;
  solutions: FixSolution[];
  noFix: UnfixedJar[];
  openNow: SeverityCounts;
  fixable: SeverityCounts;
}

/** The decisions a team takes for one repository: Java release and Spring Boot target ('current' = stay). */
export interface Scenario {
  java: number;
  boot: string | null;
}

export interface BootChoice {
  target: string;
  label: string;
  kind: 'STAY' | 'IN_LINE' | 'NEXT_MAJOR';
  requiredJava: number;
  allowed: boolean;
  jakarta: boolean;
  fixable: SeverityCounts;
  byBoot: SeverityCounts;
  changes: number;
}

export interface JavaChoice {
  release: number;
  current: boolean;
  fixable: SeverityCounts;
  bestBoot: string | null;
  boot: BootChoice[];
  /** The fixes that need this Java release - the only reason it is offered. */
  unlocks: string[];
}

export interface UpgradeScenarios {
  projectId: number;
  slug: string;
  javaNow: number;
  javaAssumed: boolean;
  javaSource: string | null;
  javaTarget: number | null;
  bootTarget: string | null;
  bootNow: string | null;
  openNow: SeverityCounts;
  bestFixable: SeverityCounts;
  java: JavaChoice[];
}

export interface JarRisk {
  packageName: string;
  version: string;
  usage: 'USED' | 'NOT_USED' | 'NO_SOURCES';
  files: number;
  samples: { file: string; line: number; evidence: string }[];
  packages: string[];
  settings: { key: string; file: string }[];
  jarRead: boolean;
}

/** Readiness of the local AI coding agent (Claude Code CLI). */
export interface AgentStatus {
  installed: boolean;
  executable: string | null;
  version: string | null;
  signedIn: boolean;
  authMethod: string | null;
  setupHint: string | null;
}

export type ReviewScope = 'CURRENT_LINES' | 'ALL';
export type ReviewDecisionKind = 'ACCEPT' | 'ADJUST' | 'DEFER' | 'REJECT';

export interface ReviewStepDecision {
  step: number;
  decision: ReviewDecisionKind;
  targetVersion?: string | null;
  reason: string;
  /** What the review could not prove, and how to prove it. */
  unverified?: string;
  codeChanges?: { file: string; line?: number | null; change: string }[];
  tests?: string[];
}

export interface ReviewDecisions {
  summary?: string;
  overallRisk?: 'LOW' | 'MEDIUM' | 'HIGH';
  steps?: ReviewStepDecision[];
  finalOrder?: number[];
  additionalSteps?: { title: string; why: string }[];
}

/** A Claude review of a repository's fix plan. */
export interface PlanReview {
  id: number;
  projectId: number;
  scope: ReviewScope;
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  model: string | null;
  steps: { step: number; groupId: string; action: string }[];
  reportMarkdown: string | null;
  decisions: ReviewDecisions | null;
  costUsd: number | null;
  durationMs: number | null;
  turns: number | null;
  error: string | null;
  requestedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  /** What the review is doing right now. */
  progress: string | null;
  /** Binary compatibility evidence gathered before Claude ran. */
  evidence: { requested: number; completed: number; failed: number; verdicts: Record<string, number> } | null;
}

export type VerificationKind = 'TWIN_APP' | 'REPO_BUILD';

/** One attempt to prove a fix-plan step: a twin app check or a sandbox build. */
export interface VerificationRun {
  id: number;
  projectId: number;
  groupId: string;
  stepAction: string;
  kind: VerificationKind;
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  verdict: 'PASSED' | 'FAILED' | 'INCONCLUSIVE' | null;
  progress: string | null;
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  result: Record<string, any> | null;
  logTail: string | null;
  error: string | null;
  costUsd: number | null;
  requestedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
}

/** A repository the team is working on right now (light form, used to flag it anywhere). */
export interface InProgressMark {
  projectId: number;
  slug: string;
  note: string | null;
  startedAt: string;
}

/** Monitoring card of an in-progress repository. */
export interface InProgressCard {
  projectId: number;
  slug: string;
  note: string | null;
  startedAt: string;
  buildTool: string;
  javaRelease: number | null;
  /** Open vulnerabilities when work started. */
  baseline: SeverityCounts;
  open: SeverityCounts;
  fixedSince: number;
  newSince: number;
  lastScannedAt: string | null;
  review: { id: number; status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'; risk: string | null; accepted: number; adjusted: number; other: number; requestedAt: string } | null;
  proofs: { passed: number; failed: number; inconclusive: number; running: number };
  plan: { done: number; total: number } | null;
}

/** One run of a portfolio reference app. */
export interface ReferenceRun {
  id: number;
  key: string;
  bootVersion: string;
  container: string;
  spec: { overrides: Record<string, string>; pins: Record<string, string>; starters: string[]; repositories: number };
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  verdict: 'PASSED' | 'FAILED' | 'INCONCLUSIVE' | null;
  progress: string | null;
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  result: Record<string, any> | null;
  logTail: string | null;
  error: string | null;
  requestedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
}

/** A Spring Boot target x web server combination that occurs in the portfolio. */
export interface ReferenceCombination {
  key: string;
  bootVersion: string;
  container: string;
  overrides: { key: string; property: boolean; version: string; requested: Record<string, number> }[];
  starters: string[];
  repos: { projectId: number; slug: string; groupIds: string[]; steps: number; starters: string[] }[];
  steps: number;
  /** Of those changes, how many a passed run of this app proves. */
  stepsProven: number;
  /** Why this combination cannot run at all (e.g. Boot 4 without Undertow), or null. */
  blocked: string | null;
  latest: ReferenceRun | null;
  lastPassed: ReferenceRun | null;
}

export interface ReferenceMatrix {
  summary: { references: number; repositories: number; steps: number; stepsProven: number; uncoveredSteps: number };
  references: ReferenceCombination[];
  uncovered: { projectId: number; slug: string; groupId: string; action: string; reason: string }[];
  computedAt: string;
}

/** Whether a repository step is already proven by a reference app. */
export interface ReferenceCoverage {
  groupId: string;
  referenceKey: string | null;
  covered: boolean;
  reason: string;
  runId: number | null;
  verdict: string | null;
  provenAt: string | null;
}
