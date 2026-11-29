import type { FixSolution, JarRisk, ReferenceCoverage, VerificationRun } from '@/api/types';

/** Coordinates that are BOMs or parents, not jars: nothing to analyse or import. */
const isBom = (coordinate: string) => /(-bom|-dependencies|-parent)$/.test(coordinate);

export const jarKey = (packageName: string, version: string) => `${packageName}@${version}`;

/** The installed jars a change touches - what the repository's code and settings could depend on today. */
export function jarsOf(s: FixSolution): { packageName: string; version: string }[] {
  const out = s.group.members.map((m) => ({ packageName: m.packageName, version: m.fromVersion }));
  if (s.group.kind === 'PARENT_UPGRADE' || s.group.kind === 'DIRECT') {
    out.push({ packageName: s.group.lead, version: s.group.fromVersion });
  }
  return out.filter((j) => !isBom(j.packageName));
}

/** The version changes a binary compatibility check compares. */
export function binaryChecksOf(s: FixSolution): { packageName: string; fromVersion: string; toVersion: string }[] {
  // An override patches what Spring Boot ships (the group's from-version), not what is installed before Boot moves.
  const from = (installed: string) => (s.group.kind === 'BOOT_PROPERTY' ? s.group.fromVersion : installed);
  const out = s.group.members
    .filter((m) => m.toVersion && m.toVersion !== from(m.fromVersion))
    .map((m) => ({ packageName: m.packageName, fromVersion: from(m.fromVersion), toVersion: m.toVersion! }));
  if (!isBom(s.group.lead) && s.group.fromVersion !== s.group.toVersion && !out.some((c) => c.packageName === s.group.lead)) {
    out.push({ packageName: s.group.lead, fromVersion: s.group.fromVersion, toVersion: s.group.toVersion });
  }
  return out.slice(0, 60);
}

export type AssuranceLevel = 'breaks' | 'proven' | 'low' | 'check' | 'unknown';
export type NextProof = 'BINARY' | 'REPO_BUILD' | 'TWIN_APP';

export interface Assurance {
  level: AssuranceLevel;
  headline: string;
  /** What is still unproven, in the order it matters. */
  gaps: string[];
  next: NextProof | null;
  code: { state: 'used' | 'unused' | 'unknown' | 'loading' | 'platform'; files: number; samples: JarRisk['samples']; packages: string[] };
  settings: JarRisk['settings'];
  binary: 'compatible' | 'review' | 'breaking' | 'running' | 'unchecked';
  runtime: 'proven' | 'failed' | 'running' | 'unproven';
  tests: 'passed' | 'failed' | 'running' | 'unrun';
  offBootLine: boolean;
}

const runState = (run: VerificationRun | undefined, pass: string, fail: string, none: string) => {
  if (!run) return none;
  if (run.status === 'QUEUED' || run.status === 'RUNNING') return 'running';
  if (run.status === 'COMPLETED' && run.verdict === 'PASSED') return pass;
  if (run.verdict === 'FAILED') return fail;
  return none;
};

/**
 * How sure we can be that a change will not break this repository, from four independent questions: does the
 * repository's code use the jar, does any other jar link API the new version removed, does a Spring app start
 * with it, and do the repository's own settings and tests pass with it. A reference app only answers the third
 * for Spring defaults, so code usage or settings that configure the jar always call for the repository's own build.
 */
export function assess(
  s: FixSolution,
  risks: Map<string, JarRisk> | undefined,
  coverage: ReferenceCoverage | undefined,
  twin: VerificationRun | undefined,
  build: VerificationRun | undefined,
): Assurance {
  const platform = s.group.kind === 'SPRING_BOOT';
  const jars = platform ? [] : jarsOf(s);
  const found = jars.map((j) => risks?.get(jarKey(j.packageName, j.version))).filter((r): r is JarRisk => !!r);
  const used = found.filter((r) => r.usage === 'USED');
  const samples = used.flatMap((r) => r.samples).slice(0, 6);
  const files = used.reduce((a, r) => a + r.files, 0);
  const codeState: Assurance['code']['state'] = platform
    ? 'platform'
    : !risks
    ? 'loading'
    : jars.length === 0
      ? 'unused'
      : found.length === 0 || found.every((r) => r.usage === 'NO_SOURCES')
        ? 'unknown'
        : used.length > 0
          ? 'used'
          : 'unused';
  const settings = Array.from(new Map(found.flatMap((r) => r.settings).map((x) => [x.key, x])).values());

  const v = s.verification;
  const binary: Assurance['binary'] =
    v.status === 'QUEUED' || v.status === 'RUNNING'
      ? 'running'
      : v.verdict === 'COMPATIBLE'
        ? 'compatible'
        : v.verdict === 'BREAKING'
          ? 'breaking'
          : v.verdict
            ? 'review'
            : 'unchecked';
  const twinState = runState(twin, 'proven', 'failed', 'unproven') as Assurance['runtime'];
  const runtime: Assurance['runtime'] = twinState === 'unproven' && coverage?.covered ? 'proven' : twinState;
  const tests = runState(build, 'passed', 'failed', 'unrun') as Assurance['tests'];
  const offBootLine = s.group.notes.some((n) => n.startsWith('Leaves the line Spring Boot ships'));

  const gaps: string[] = [];
  if (binary === 'unchecked') gaps.push('Binary check not run: nobody has compared the old and new jar yet.');
  if (binary === 'review') gaps.push(`The binary check found ${v.majors} change(s) to review.`);
  // The binary check also scans the repository's own sources and classes: once it passes, what the code uses did not
  // change. A patch on the same line keeps how settings bind; a new line may rename or drop them.
  const lineOf = (v: string | null) => (v ?? '').split(/[.-]/).slice(0, 2).join('.');
  const patchLine =
    s.group.kind === 'BOOT_PROPERTY' ||
    lineOf(s.group.fromVersion) === lineOf(s.group.toVersion) &&
    s.group.members.every((m) => !m.toVersion || lineOf(m.fromVersion) === lineOf(m.toVersion));
  const codeRisk = (codeState === 'used' && binary !== 'compatible') || codeState === 'unknown';
  const settingsRisk = settings.length > 0 && !patchLine;
  if (codeState === 'used')
    gaps.push(
      binary === 'compatible'
        ? `Your code imports it in ${files} file(s); the binary check found nothing it uses changed.`
        : `Your code imports it in ${files} file(s): the binary check tells whether anything it uses changed.`,
    );
  if (codeState === 'unknown') gaps.push('The source code is not on disk, so usage by your code is unknown.');
  if (settings.length > 0)
    gaps.push(
      patchLine
        ? `${settings.length} of your settings configure it; a patch on the same line keeps how they bind.`
        : `${settings.length} of your settings configure it on a new version line: a reference app runs with Spring defaults.`,
    );
  if (offBootLine) gaps.push('It leaves the version line Spring Boot ships, which Spring itself did not test.');
  if (runtime === 'unproven' && tests !== 'passed') gaps.push('Not started with it yet: no reference app, twin app or build has run it.');

  const migration = platform && s.group.step === 'NEXT_MAJOR';
  if (migration) gaps.unshift('A Spring Boot major changes APIs and properties your code and configuration use: only your build and tests prove it.');
  const repoSpecific = migration || codeRisk || settingsRisk || offBootLine || binary === 'review';
  let level: AssuranceLevel;
  let headline: string;
  if (binary === 'breaking' || tests === 'failed' || runtime === 'failed') {
    level = 'breaks';
    headline =
      binary === 'breaking'
        ? (() => {
            const broken = (v.checks ?? []).filter((c) => c.verdict === 'BREAKING').length;
            return broken > 1
              ? `Breaks: ${broken} of ${v.checks.length} checked jars still link API the new versions removed`
              : `Breaks: ${v.blockers} removed API(s) still linked`;
          })()
        : tests === 'failed'
          ? 'Breaks: your build or tests failed with it'
          : 'Breaks: the app did not start or serve with it';
  } else if (tests === 'passed') {
    level = 'proven';
    headline = 'Proven in this repository: build and tests pass';
  } else if (binary === 'compatible' && runtime === 'proven' && !repoSpecific) {
    level = 'proven';
    headline = 'Proven: the reference proof applies - your code and settings do not touch it';
  } else if (binary === 'compatible' && !repoSpecific) {
    level = 'low';
    headline = 'Low risk: compatible and not used by your code or settings';
  } else if (codeState === 'loading' && binary === 'unchecked') {
    level = 'unknown';
    headline = 'Checking…';
  } else {
    level = 'check';
    headline = repoSpecific ? 'Prove it in this repository' : 'Run the binary check';
  }

  let next: NextProof | null = null;
  if (level !== 'breaks' && tests !== 'passed') {
    if (binary === 'unchecked') next = 'BINARY';
    else if (repoSpecific) next = tests === 'running' ? null : 'REPO_BUILD';
    else if (runtime === 'unproven') next = 'TWIN_APP';
  }
  return {
    level,
    headline,
    gaps,
    next,
    code: { state: codeState, files, samples, packages: Array.from(new Set(found.flatMap((r) => r.packages))).slice(0, 6) },
    settings,
    binary,
    runtime,
    tests,
    offBootLine,
  };
}
