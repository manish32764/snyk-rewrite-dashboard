import type { AnalysisView, CompatibilityFinding, FindingSeverity } from '@/api/types';
import { prettySymbol } from './jvm';

/** IDE vocabulary for severities (IntelliJ: Error / Warning / Weak Warning / Info). */
export const severityName: Record<FindingSeverity, string> = {
  BLOCKER: 'Error',
  MAJOR: 'Warning',
  MINOR: 'Weak warning',
  INFO: 'Info',
};

export type FailureMoment = 'compile' | 'runtime' | 'startup' | 'maybe' | 'never';

export const momentText: Record<FailureMoment, string> = {
  compile: 'Fails at compile time',
  runtime: 'Fails at runtime, when this code path runs',
  startup: 'Fails at compile time and at class loading',
  maybe: 'May fail at runtime',
  never: 'Does not fail',
};

interface KindInfo {
  group: string;
  moment: FailureMoment;
  why: (f: CompatibilityFinding, a: AnalysisView) => string;
  fix: (f: CompatibilityFinding, a: AnalysisView) => string[];
}

const ev = (f: CompatibilityFinding, key: string) => f.evidence[key];
const artifact = (a: AnalysisView) => a.packageName.split(':')[1] ?? a.packageName;
const member = (f: CompatibilityFinding) => prettySymbol(String(ev(f, 'apiSymbol') ?? f.symbol)).text;
const consumerName = (f: CompatibilityFinding) => String(ev(f, 'consumer') ?? 'another dependency');

export const kinds: Record<string, KindInfo> = {
  REMOVED_MEMBER_USED_BY_DEPENDENCY: {
    group: 'Removed API called by a dependency',
    moment: 'runtime',
    why: (f, a) =>
      `${consumerName(f)} was compiled against an older ${artifact(a)}. Its bytecode contains a direct call to ${member(f)}, ` +
      `which ${artifact(a)} ${a.toVersion} no longer has. The JVM links method calls lazily, so the application builds and starts ` +
      `normally, then throws NoSuchMethodError the first time this code path executes.`,
    fix: (f, a) => [
      `Upgrade ${consumerName(f).split(':').slice(0, 2).join(':')} to a release built against ${artifact(a)} ${a.toVersion} (check its release notes).`,
      `Or choose a target version of ${artifact(a)} that still contains ${prettySymbol(String(ev(f, 'apiSymbol') ?? f.symbol)).member ?? 'this member'} (use “Versions” in the upgrade plan).`,
      `If the calling feature is unused, exclude or replace that dependency.`,
    ],
  },
  REMOVED_CLASS_USED_BY_DEPENDENCY: {
    group: 'Removed class used by a dependency',
    moment: 'runtime',
    why: (f, a) =>
      `${consumerName(f)} references ${member(f)}, a class that ${artifact(a)} ${a.toVersion} removed. ` +
      `Nothing fails until a class that needs it is loaded; then the JVM throws NoClassDefFoundError.`,
    fix: (f, a) => [
      `Upgrade ${consumerName(f).split(':').slice(0, 2).join(':')} to a version compatible with ${artifact(a)} ${a.toVersion}.`,
      `Or stay on a ${artifact(a)} version that still ships ${member(f)}.`,
    ],
  },
  REMOVED_CLASS_USED_BY_SOURCE: {
    group: 'Removed class used by your code',
    moment: 'compile',
    why: (f, a) => `Your code imports or references ${member(f)}, which does not exist in ${artifact(a)} ${a.toVersion}. The build fails with “cannot find symbol”.`,
    fix: (f) => [`Replace ${member(f)} with its successor (see the library's migration guide), then rebuild.`],
  },
  REMOVED_MEMBER_USED_BY_SOURCE: {
    group: 'Removed method or field used by your code',
    moment: 'compile',
    why: (f, a) =>
      `${member(f)} was removed or its signature changed in ${artifact(a)} ${a.toVersion}, and your code appears to call it. ` +
      (ev(f, 'confirmedByBytecode') ? 'Confirmed in your compiled classes.' : 'Detected from source text; compile once for a certain answer.'),
    fix: (f) => [`Update the call sites listed below to the new API of ${prettySymbol(String(ev(f, 'apiSymbol') ?? f.symbol)).className}.`],
  },
  JDK_LEVEL_TOO_HIGH: {
    group: 'Java version',
    moment: 'startup',
    why: (f, a) =>
      f.severity === 'BLOCKER'
        ? `${artifact(a)} ${a.toVersion} is compiled for Java ${ev(f, 'requiredRelease')}, but the project targets Java ${ev(f, 'projectRelease')}. javac rejects the class files and older JVMs throw UnsupportedClassVersionError.`
        : ev(f, 'plannedRelease')
          ? `${artifact(a)} ${a.toVersion} needs Java ${ev(f, 'requiredRelease')}. The repository builds with Java ${ev(f, 'projectRelease')} today, but your upgrade plan moves it to Java ${ev(f, 'plannedRelease')}, so this is covered - land the JDK upgrade first.`
          : `The minimum Java version rises from ${ev(f, 'previousRequiredRelease')} to ${ev(f, 'requiredRelease')}; the project still meets it.`,
    fix: (f, a) =>
      f.severity === 'BLOCKER'
        ? [`Pick the newest fixed ${artifact(a)} release still built for Java ${ev(f, 'projectRelease')}.`, `Or move the project to Java ${ev(f, 'requiredRelease')} first.`]
        : [],
  },
  MISSING_TRANSITIVE_CLASS: {
    group: 'Missing transitive classes',
    moment: 'maybe',
    why: (f, a) =>
      `${artifact(a)} ${a.toVersion} needs classes in ${f.symbol} that nothing on the project's classpath provides (the old version did not need them). ` +
      `If they belong to a required dependency, the build is missing it; if optional, only the features that use them will fail with NoClassDefFoundError.`,
    fix: () => [`Add (or upgrade) the dependency that provides this package, or confirm the using classes are never loaded.`],
  },
  DEPENDENCY_VERSION_CONFLICT: {
    group: 'Dependency versions',
    moment: 'maybe',
    why: (f, a) =>
      ev(f, 'resolved')
        ? `${artifact(a)} ${a.toVersion} was built and tested against ${f.symbol.split(' ')[0]} ${ev(f, 'required')}, but the project resolves ${ev(f, 'resolved')}. Calls into newer APIs can throw NoSuchMethodError.`
        : `${artifact(a)} ${a.toVersion} brings in a new dependency the build will download.`,
    fix: (f) => (ev(f, 'resolved') ? [`Manage ${f.symbol.split(' ')[0]} at ${ev(f, 'required')} or later (dependencyManagement / BOM property).`] : []),
  },
  API_REMOVED_UNUSED: {
    group: 'Removed API nobody uses',
    moment: 'never',
    why: () => 'These classes and members disappeared in the new version, but neither your code nor any other dependency references them.',
    fix: () => [],
  },
  MAJOR_VERSION_JUMP: {
    group: 'Major version change',
    moment: 'maybe',
    why: () => 'Behavioural changes (defaults, configuration keys, javax → jakarta) are invisible to linkage checks.',
    fix: () => ['Read the release notes / migration guide; an OpenRewrite migration recipe may exist.'],
  },
  ANALYSIS_LIMITATION: {
    group: 'Analysis notes',
    moment: 'never',
    why: (f) => f.detail,
    fix: () => [],
  },
};

/** When a finding fails: an informational finding (e.g. a Java requirement the plan already meets) does not fail. */
export const momentOf = (f: CompatibilityFinding): FailureMoment => (f.severity === 'INFO' ? 'never' : kindInfo(f.kind).moment);

export const kindInfo = (kind: string): KindInfo =>
  kinds[kind] ?? { group: kind, moment: 'maybe', why: (f) => f.detail, fix: () => [] };
