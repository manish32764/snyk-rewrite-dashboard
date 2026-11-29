import clsx from 'clsx';
import {
  AlertTriangle,
  Check,
  CheckCircle2,
  ChevronRight,
  CircleDashed,
  Code2,
  Coffee,
  Cpu,
  Download,
  Layers,
  Leaf,
  Lock,
  Package,
  RotateCcw,
  ShieldCheck,
  XCircle,
} from 'lucide-react';
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { projectApi } from '@/api/endpoints';
import type { BootChoice, FixSolution, JarRisk, JavaChoice, ReferenceCoverage, Scenario, SeverityCounts, VerificationKind, VerificationRun } from '@/api/types';
import {
  useAgentStatus,
  useAnalysisDetail,
  useChangeRisk,
  useReferenceCoverage,
  useRequestAnalysis,
  useScenarioPlan,
  usePlanJava,
  useStartVerification,
  useUpgradeImpacts,
  useUpgradeScenarios,
  useVerifications,
} from '@/hooks/queries';
import { useQueryClient } from '@tanstack/react-query';
import { ThumbsDown, ThumbsUp, Users, Wand2 } from 'lucide-react';
import { type ForcedElsewhere, type StepPeers, upgradeWorkbookUrl } from '@/api/decisions';
import { useCreateChangeSet, useForcedElsewhere, useInventoryStatus, useOverrideEvidence, usePeerEvidence, usePlanBoot, useRecordOutcome, useSimilarRepos } from '@/hooks/decisions';
import { FullscreenDialog } from '../molecules/FullscreenDialog';
import { UnusedDependencies } from './UnusedDependencies';
import { keys } from '@/hooks/queries';
import { frontier, knee, RISK_POINTS, type FrontierPoint } from '@/lib/optimize';
import { type Assurance, assess, binaryChecksOf, jarKey, jarsOf } from '@/lib/assurance';
import { formatNumber, formatPercent } from '@/lib/format';
import { indexImpacts, netImpact } from '@/lib/impact';
import { totalOf } from '@/lib/severity';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { EmptyState } from '../molecules/EmptyState';
import { NetDelta } from '../molecules/NetDelta';
import { SeverityStrip } from '../molecules/SeverityStrip';
import { VersionChange } from '../molecules/VersionChange';
import { SolutionDetail } from './SolutionDetail';
import { StepProof } from './StepProof';
import styles from './UpgradePlanner.module.css';

const ZERO: SeverityCounts = { critical: 0, high: 0, medium: 0, low: 0 };
const plus = (a: SeverityCounts, b: SeverityCounts): SeverityCounts => ({
  critical: a.critical + b.critical,
  high: a.high + b.high,
  medium: a.medium + b.medium,
  low: a.low + b.low,
});
const minus = (a: SeverityCounts, b: SeverityCounts): SeverityCounts => ({
  critical: Math.max(0, a.critical - b.critical),
  high: Math.max(0, a.high - b.high),
  medium: Math.max(0, a.medium - b.medium),
  low: Math.max(0, a.low - b.low),
});
const sum = (list: FixSolution[]) => list.reduce((a, s) => plus(a, s.group.fixes), ZERO);
const short = (action: string) => action.split(' - ')[0] ?? action;
const sameMinor = (a: string, b: string) => a.split('.').slice(0, 2).join('.') === b.split('.').slice(0, 2).join('.');
const signed = (n: number) => (n > 0 ? `+${formatNumber(n)}` : n < 0 ? `−${formatNumber(-n)}` : '±0');

/** Decisions the user turned off, per repository and scenario, kept across visits. */
function useExcluded(key: string) {
  const [set, setSet] = useState<Set<string>>(() => new Set());
  useEffect(() => {
    try {
      setSet(new Set(JSON.parse(localStorage.getItem(key) ?? '[]') as string[]));
    } catch {
      setSet(new Set());
    }
  }, [key]);
  const toggle = (id: string) =>
    setSet((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      localStorage.setItem(key, JSON.stringify([...next]));
      return next;
    });
  const replace = (ids: string[]) => {
    const next = new Set(ids);
    localStorage.setItem(key, JSON.stringify([...next]));
    setSet(next);
  };
  return [set, toggle, replace] as const;
}

// ------------------------------------------------------------------------------------------------- summary

function ImpactBar({ open, boot, patches, libraries, pins, left, known, javaLabel, bootLabel, onWriteCode, writing, extra }: {
  open: SeverityCounts;
  boot: SeverityCounts;
  patches: SeverityCounts;
  libraries: SeverityCounts;
  pins: SeverityCounts;
  left: SeverityCounts;
  known: ReactNode;
  javaLabel: string;
  bootLabel: string | null;
  onWriteCode: () => void;
  writing: boolean;
  extra: ReactNode;
}) {
  const total = Math.max(1, totalOf(open));
  const fixed = totalOf(boot) + totalOf(patches) + totalOf(libraries) + totalOf(pins);
  const parts: { label: string; n: number; cls: string }[] = [
    { label: 'Spring Boot', n: totalOf(boot), cls: styles.segBoot! },
    { label: 'Patches on Boot', n: totalOf(patches), cls: styles.segPatch! },
    { label: 'Other libraries', n: totalOf(libraries), cls: styles.segLib! },
    { label: 'Pins', n: totalOf(pins), cls: styles.segPin! },
  ];
  return (
    <div className={styles.impact}>
      <div className={styles.impactHead}>
        <div className={styles.impactNumbers}>
          <div>
            <span className={styles.kicker}>Open today</span>
            <strong>{formatNumber(totalOf(open))}</strong>
          </div>
          <ChevronRight size={18} className={styles.arrow} />
          <div>
            <span className={styles.kicker}>After your decisions</span>
            <strong className={styles.after}>{formatNumber(totalOf(left))}</strong>
          </div>
          <div className={styles.gain}>
            <span className={styles.kicker}>Net gain</span>
            <strong>−{formatNumber(fixed)}</strong>
            <small>{formatPercent(fixed / total)} fewer</small>
          </div>
        </div>
        <div className={styles.impactSide}>
          <span className={styles.decided}>
            <Coffee size={13} /> {javaLabel}
            {bootLabel && (
              <>
                <span className={styles.dot} />
                <Leaf size={13} /> {bootLabel}
              </>
            )}
          </span>
          <span className={styles.actions}>
            <Button size="sm" variant="primary" icon={<Wand2 size={13} />} loading={writing} onClick={onWriteCode}
              title="Claude applies these decisions to a copy of the repository - build files and code - compiles it and gives you a patch">
              Write the code changes
            </Button>
            {extra}
          </span>
        </div>
      </div>
      <div className={styles.bar} role="img" aria-label={`${fixed} of ${totalOf(open)} fixed`}>
        {parts.map((p) => p.n > 0 && <span key={p.label} className={p.cls} style={{ width: `${(p.n / total) * 100}%` }} title={`${p.label}: ${p.n}`} />)}
      </div>
      <div className={styles.legend}>
        {parts.map((p) => (
          <span key={p.label}>
            <i className={p.cls} /> {p.label} <b>{formatNumber(p.n)}</b>
          </span>
        ))}
        <span>
          <i className={styles.segLeft} /> Left open <b>{formatNumber(totalOf(left))}</b>
        </span>
        <span className={styles.legendRight}>
          Left open: <SeverityStrip counts={left} />
        </span>
      </div>
      <div className={styles.known}>{known}</div>
    </div>
  );
}

// --------------------------------------------------------------------------------------------- decisions

function Step({ n, title, text, children, aside }: { n: number; title: string; text: ReactNode; children: ReactNode; aside?: ReactNode }) {
  return (
    <section className={styles.step}>
      <header className={styles.stepHead}>
        <span className={styles.stepN}>{n}</span>
        <div>
          <h3>{title}</h3>
          <p>{text}</p>
        </div>
        {aside && <div className={styles.stepAside}>{aside}</div>}
      </header>
      {children}
    </section>
  );
}

function Option({ selected, disabled, onSelect, title, value, delta, tags, foot, recommended }: {
  selected: boolean;
  disabled?: boolean;
  onSelect: () => void;
  title: string;
  value: number;
  delta: ReactNode;
  tags?: ReactNode;
  foot?: ReactNode;
  recommended?: boolean;
}) {
  return (
    <button
      type="button"
      className={clsx(styles.option, selected && styles.selected, disabled && styles.disabled)}
      onClick={disabled ? undefined : onSelect}
      aria-pressed={selected}
      aria-disabled={disabled}
    >
      <span className={styles.optionTop}>
        <span className={styles.radio}>{selected ? <Check size={12} /> : disabled ? <Lock size={11} /> : null}</span>
        <strong>{title}</strong>
        {recommended && <Badge tone="brand">recommended</Badge>}
      </span>
      <span className={styles.optionValue}>
        <b>{formatNumber(value)}</b> fixed <span className={styles.delta}>{delta}</span>
      </span>
      {tags && <span className={styles.tags}>{tags}</span>}
      {foot && <span className={styles.foot}>{foot}</span>}
    </button>
  );
}

function javaEffort(from: number, to: number, bootMajorAfter: boolean): string {
  if (from === to) return 'No change to the JDK.';
  if (from < 11) return `JDK ${from} → ${to}: removed JDK modules (JAXB, javax.annotation) and stricter reflection${bootMajorAfter ? '; unlocks Spring Boot 3+' : ''}.`;
  if (from < 17) return `JDK ${from} → ${to}: mostly drop-in; unlocks Spring Boot 3+.`;
  return `JDK ${from} → ${to}: drop-in for most code; mainly build and container images change.`;
}

// ----------------------------------------------------------------------------------------- change rows

const LEVEL: Record<Assurance['level'], { tone: BadgeTone; label: string; icon: ReactNode }> = {
  breaks: { tone: 'bad', label: 'will break', icon: <XCircle size={12} /> },
  proven: { tone: 'ok', label: 'proven safe', icon: <ShieldCheck size={12} /> },
  low: { tone: 'ok', label: 'low risk', icon: <CheckCircle2 size={12} /> },
  check: { tone: 'warn', label: 'prove first', icon: <AlertTriangle size={12} /> },
  unknown: { tone: 'neutral', label: 'checking', icon: <CircleDashed size={12} /> },
};


function DependencyFindings({ analysisId }: { analysisId: number }) {
  const detail = useAnalysisDetail(analysisId);
  const breaking = (detail.data?.findings ?? [])
    .filter((f) => f.severity !== 'INFO' && f.kind !== 'API_REMOVED_UNUSED' && f.kind !== 'MAJOR_VERSION_JUMP' && f.kind !== 'ANALYSIS_LIMITATION')
    .sort((x, y) => (x.severity === 'BLOCKER' ? 0 : 1) - (y.severity === 'BLOCKER' ? 0 : 1));
  if (detail.isLoading) return <Skeleton height={40} />;
  if (breaking.length === 0) return null;
  return (
    <ul className={styles.findings}>
      {breaking.slice(0, 6).map((f) => (
        <li key={f.id}>
          <Badge tone={f.severity === 'BLOCKER' ? 'bad' : 'warn'}>{f.kind.replace(/_/g, ' ').toLowerCase()}</Badge> <code>{f.symbol}</code>
          <small> {f.detail}</small>
        </li>
      ))}
      {breaking.length > 6 && (
        <li>
          <Link to={`/analyses/${analysisId}`}>All {breaking.length} findings</Link>
        </li>
      )}
    </ul>
  );
}

/** Per-jar verdicts of one step: which jars break, which to review, how many are fine. */
function JarChecks({ checks }: { checks: FixSolution['verification']['checks'] }) {
  if (checks.length === 0) return null;
  const by = (v: string) => checks.filter((c) => c.verdict === v);
  const bad = [...by('BREAKING'), ...by('REVIEW')];
  return (
    <div className={styles.jarChecks}>
      <p>
        <b>{by('BREAKING').length}</b> break · <b>{by('REVIEW').length}</b> to review · <b>{by('COMPATIBLE').length}</b> compatible
        {checks.some((c) => c.status === 'QUEUED' || c.status === 'RUNNING') ? ' · still checking…' : ''} - of {checks.length} jars checked
      </p>
      {bad.length > 0 && (
        <ul>
          {bad.slice(0, 14).map((c) => (
            <li key={c.analysisId}>
              <Badge tone={c.verdict === 'BREAKING' ? 'bad' : 'warn'}>{c.verdict === 'BREAKING' ? `${c.blockers} blocker${c.blockers === 1 ? '' : 's'}` : 'review'}</Badge>
              <Link to={`/analyses/${c.analysisId}`}>{c.packageName.split(':').pop()}</Link>
              <small>
                {c.fromVersion} → {c.toVersion}
              </small>
            </li>
          ))}
          {bad.length > 14 && <li>…and {bad.length - 14} more</li>}
        </ul>
      )}
    </div>
  );
}

function Question({ state, q, children }: { state: 'ok' | 'warn' | 'bad' | 'open'; q: string; children: ReactNode }) {
  const icon = { ok: <CheckCircle2 size={15} />, warn: <AlertTriangle size={15} />, bad: <XCircle size={15} />, open: <CircleDashed size={15} /> }[state];
  return (
    <div className={clsx(styles.question, styles[`q_${state}`])}>
      <span className={styles.qIcon}>{icon}</span>
      <div>
        <strong>{q}</strong>
        <div className={styles.answer}>{children}</div>
      </div>
    </div>
  );
}

const NEXT_LABEL: Record<string, string> = {
  BINARY: 'Run the binary check',
  REPO_BUILD: 'Build a copy and run your tests',
  TWIN_APP: 'Start a twin app with your settings',
};

function WillItBreak({ s, a, coverage, onBinary, onRecheck, binaryBusy, onProve, canProve, proving }: {
  s: FixSolution;
  a: Assurance;
  coverage: ReferenceCoverage | undefined;
  onBinary: () => void;
  onRecheck: () => void;
  binaryBusy: boolean;
  onProve: (kind: VerificationKind) => void;
  canProve: boolean;
  proving: boolean;
}) {
  const v = s.verification;
  const next = a.next;
  return (
    <div className={styles.wib}>
      <div className={clsx(styles.verdict, styles[`v_${a.level}`])}>
        {LEVEL[a.level].icon}
        <div>
          <strong>{a.headline}</strong>
          {a.gaps.length > 0 && a.level !== 'proven' && (
            <ul>
              {a.gaps.map((g) => (
                <li key={g}>{g}</li>
              ))}
            </ul>
          )}
        </div>
        {next && (
          <Button
            size="sm"
            variant="primary"
            loading={next === 'BINARY' ? binaryBusy : proving}
            disabled={next !== 'BINARY' && !canProve}
            title={next !== 'BINARY' && !canProve ? 'Needs the Claude CLI signed in (Settings)' : undefined}
            onClick={() => (next === 'BINARY' ? onBinary() : onProve(next))}
          >
            {NEXT_LABEL[next]}
          </Button>
        )}
      </div>

      <div className={styles.questions}>
        <Question
          state={a.code.state === 'used' ? 'warn' : a.code.state === 'unused' ? 'ok' : 'open'}
          q={a.code.state === 'platform' ? 'What does it change in your code?' : 'Does your code use these jars?'}
        >
          {a.code.state === 'platform' ? (
            s.group.step === 'NEXT_MAJOR' ? (
              <>
                A Spring Boot major moves every Spring library at once{s.group.jakarta ? ', renames javax.* to jakarta.*' : ''} and renames or removes
                configuration properties. Download the rewrite.yml above: OpenRewrite applies Spring's own migration recipes.
              </>
            ) : sameMinor(s.group.fromVersion, s.group.toVersion) ? (
              'A patch release on your line: same APIs and properties, bug and security fixes only.'
            ) : (
              <>
                Several minor releases of Spring Boot {s.group.toVersion.split('.')[0]} at once: APIs and properties deprecated along the way may be
                gone. Add <code>spring-boot-properties-migrator</code> for one run - it logs every renamed property your configuration still uses.
              </>
            )
          ) : a.code.state === 'used' ? (
            <>
              Yes - {a.code.files} file{a.code.files === 1 ? '' : 's'} import {a.code.packages.join(', ')}. A changed or removed class there fails
              your compile or your run; the binary check below lists which.
              <ul className={styles.files}>
                {a.code.samples.map((u) => (
                  <li key={`${u.file}:${u.line}`}>
                    <code>
                      {u.file}:{u.line}
                    </code>{' '}
                    <small>{u.evidence}</small>
                  </li>
                ))}
              </ul>
            </>
          ) : a.code.state === 'unused' ? (
            <>No file of yours imports {a.code.packages.length ? a.code.packages.join(', ') : 'them'}: only other jars use them.</>
          ) : a.code.state === 'loading' ? (
            'Scanning your sources…'
          ) : (
            'Unknown - the source code is not on disk. Set its local path in Settings.'
          )}
        </Question>

        <Question
          state={a.binary === 'compatible' ? 'ok' : a.binary === 'breaking' ? 'bad' : a.binary === 'review' ? 'warn' : 'open'}
          q="Will other jars break at run time?"
        >
          {a.binary === 'unchecked' && (
            <>
              Not checked. The binary check compares the old and new jar class by class and finds every jar on your classpath - Spring included - that
              links a class or method the new version no longer has (the NoSuchMethodError / NoClassDefFoundError you would otherwise meet in
              production).{' '}
              <Button size="sm" variant="ghost" onClick={onBinary} loading={binaryBusy}>
                Check now
              </Button>
            </>
          )}
          {a.binary === 'running' && 'Comparing the jars against your classpath…'}
          {a.binary === 'compatible' &&
            `No jar on your classpath links anything the new version removed (${v.analysedMembers} of ${binaryChecksOf(s).length} changes checked).`}
          {(a.binary === 'compatible' || a.binary === 'review' || a.binary === 'breaking') && (
            <div className={styles.recheck}>
              <small>
                Checked {s.group.fromVersion} → {s.group.toVersion} for exactly this step.
              </small>
              <Button size="sm" variant="ghost" icon={<RotateCcw size={12} />} onClick={onRecheck} loading={binaryBusy}>
                Re-run analysis
              </Button>
            </div>
          )}
          {(a.binary === 'review' || a.binary === 'breaking') && (
            <>
              <JarChecks checks={v.checks ?? []} />
              {v.analysisId && (
                <>
                  <small className={styles.worstLabel}>Worst jar in detail:</small>
                  <DependencyFindings analysisId={v.analysisId} />
                </>
              )}
            </>
          )}
        </Question>

        <Question
          state={a.runtime === 'proven' ? 'ok' : a.runtime === 'failed' ? 'bad' : 'open'}
          q="Does a Spring app start and serve with it?"
        >
          {coverage?.covered
            ? `${coverage.reason} That proves the jar combination with Spring defaults.`
            : coverage
              ? `Reference app: ${coverage.reason}`
              : a.runtime === 'proven'
                ? 'Yes - the twin app with your settings built, started and served requests.'
                : 'Not proven yet. A twin app (a small Spring app with your Boot version, starters and settings) can show it.'}
        </Question>

        <Question
          state={a.tests === 'passed' ? 'ok' : a.tests === 'failed' ? 'bad' : a.settings.length > 0 || a.code.state === 'used' || a.offBootLine ? 'warn' : 'open'}
          q="Is it proven for this repository's own settings and code?"
        >
          {a.tests === 'passed' ? (
            'Yes - a copy of the repository with this change built and its tests passed.'
          ) : (
            <>
              {a.settings.length > 0 ? (
                <>
                  Your repository sets {a.settings.length} propert{a.settings.length === 1 ? 'y' : 'ies'} that configure these jars. A reference app
                  runs with defaults, so it cannot prove them:
                  <ul className={styles.settings}>
                    {a.settings.slice(0, 10).map((x) => (
                      <li key={x.key}>
                        <code>{x.key}</code> <small>{x.file}</small>
                      </li>
                    ))}
                    {a.settings.length > 10 && <li>…and {a.settings.length - 10} more</li>}
                  </ul>
                </>
              ) : (
                <>None of your application settings configure these jars. </>
              )}
              {a.offBootLine && <p className={styles.offline}>It also leaves the version line Spring Boot ships - Spring never tested this pair.</p>}
              {a.settings.length > 0 || a.code.state === 'used' || a.offBootLine
                ? 'Only your own build and tests prove this: build a copy below.'
                : 'With no code usage and no settings, a passing reference or twin app carries over to this repository.'}
            </>
          )}
        </Question>
      </div>
    </div>
  );
}

/** One line under a change: what other repositories that took the same step found. */
function PeerLine({ peers }: { peers?: StepPeers }) {
  if (!peers) return null;
  const works = peers.outcomes.filter((o) => o.outcome === 'WORKS').length;
  const breaks = peers.outcomes.filter((o) => o.outcome === 'BREAKS');
  const jarBreaks = peers.jars.filter((j) => j.breaking > 0);
  const jarChecks = peers.jars.reduce((n, j) => n + j.compatible + j.review + j.breaking, 0);
  if (!works && !breaks.length && !jarChecks) return null;
  return (
    <span className={styles.peers} title="What other repositories found with the same change">
      <Users size={11} />
      {breaks.length > 0 && (
        <b className={styles.peerBad}>
          broke in {breaks.length} other repo{breaks.length === 1 ? '' : 's'} ({[...new Set(breaks.map((b) => b.slug))].slice(0, 2).join(', ')})
        </b>
      )}
      {works > 0 && <b className={styles.peerOk}>worked in {works}</b>}
      {!works && !breaks.length && jarChecks > 0 && (
        <span>
          {jarBreaks.length > 0 ? (
            <b className={styles.peerBad}>
              same version breaks APIs in other repos: {jarBreaks.map((j) => j.packageName.split(':')[1]).slice(0, 2).join(', ')} ({jarBreaks[0]!.breakingIn.slice(0, 2).join(', ')})
            </b>
          ) : (
            `same versions: no API break in ${jarChecks} checks in other repos`
          )}
        </span>
      )}
    </span>
  );
}

/** Other repositories' outcomes in full, and the buttons to record this repository's own. */
function PeerPanel({ peers, onOutcome }: { peers?: StepPeers; onOutcome: (o: 'WORKS' | 'BREAKS', detail: string) => void }) {
  const [detail, setDetail] = useState('');
  return (
    <div className={styles.peerPanel}>
      <h4>
        <Users size={14} /> Other repositories with this change
      </h4>
      {peers && peers.outcomes.length > 0 ? (
        <ul>
          {peers.outcomes.slice(0, 8).map((o, i) => (
            <li key={i}>
              <Badge tone={o.outcome === 'WORKS' ? 'ok' : 'bad'}>{o.outcome === 'WORKS' ? 'worked' : 'broke'}</Badge>
              <Link to={`/projects/${o.projectId}`}>{o.slug}</Link>
              <small>{o.source === 'MANUAL' ? 'reported by the team' : o.source === 'REPO_BUILD' ? 'sandbox build + tests' : 'twin app'}</small>
              {o.detail && <span>{o.detail}</span>}
            </li>
          ))}
        </ul>
      ) : (
        <p className={styles.muted}>No repository has reported this change yet.</p>
      )}
      {peers && peers.jars.length > 0 && (
        <p className={styles.muted}>
          Binary API checks of the same jar versions in other repositories:{' '}
          {peers.jars.map((j) => `${j.packageName.split(':')[1]} ${j.toVersion}: ${j.compatible} ok, ${j.review} review, ${j.breaking} breaking${j.breakingIn.length ? ` (${j.breakingIn.join(', ')})` : ''}`).join(' · ')}
        </p>
      )}
      <div className={styles.recordOutcome}>
        <input value={detail} onChange={(e) => setDetail(e.target.value)} placeholder="What happened here? (e.g. NoSuchMethodError at startup in OrderService)" />
        <Button size="sm" variant="ghost" icon={<ThumbsUp size={13} />} onClick={() => { onOutcome('WORKS', detail); setDetail(''); }}>
          Worked here
        </Button>
        <Button size="sm" variant="ghost" icon={<ThumbsDown size={13} />} onClick={() => { onOutcome('BREAKS', detail); setDetail(''); }}>
          Broke here
        </Button>
      </div>
    </div>
  );
}

/** The best plans within the decisions, from the Pareto frontier: safe, the knee, everything. */
function BestPlans({ points, safe, current, total, onApply }: {
  points: FrontierPoint[];
  safe: FrontierPoint | undefined;
  current: string;
  total: (ids: string[]) => { fixed: number; risky: number; breaks: number };
  onApply: (ids: string[]) => void;
}) {
  const balanced = knee(points);
  const max = points[points.length - 1];
  const options = [
    { key: 'safe', label: 'Safe only', hint: 'Only changes proven or low risk', p: safe },
    { key: 'balanced', label: 'Best balance', hint: 'Knee of the risk / reduction curve: beyond it each risk buys little', p: balanced },
    { key: 'max', label: 'Maximum reduction', hint: 'Every optional change', p: max },
  ].filter((o): o is typeof o & { p: FrontierPoint } => !!o.p);
  // Each preset must remove strictly more than the one before it, or it is not a different choice.
  const distinct = options.filter((o, i) => i === 0 || total(o.p.ids).fixed > total(options[i - 1]!.p.ids).fixed);
  if (distinct.length < 2) return null;
  return (
    <div className={styles.bestPlans}>
      <span className={styles.bestLabel}>
        <Wand2 size={14} /> Best plans for these decisions
      </span>
      {distinct.map((o) => {
        const t = total(o.p.ids);
        const active = o.p.ids.slice().sort().join() === current;
        return (
          <button key={o.key} type="button" className={clsx(styles.bestOption, active && styles.bestActive)} onClick={() => onApply(o.p.ids)} title={o.hint}>
            <strong>{o.label}</strong>
            <span>
              <b>−{formatNumber(t.fixed)}</b> · {t.risky === 0 ? 'nothing to prove' : `${t.risky} to prove`}
              {t.breaks > 0 && <em> · {t.breaks} known break{t.breaks === 1 ? '' : 's'}</em>}
            </span>
          </button>
        );
      })}
    </div>
  );
}

/** Repositories like this one: the decisions they took can be taken here too. */
function SimilarRepos({ projectId, onUse }: { projectId: number; onUse: (java: number | null, boot: string | null) => void }) {
  const similar = useSimilarRepos(projectId);
  if (!similar.data?.length) return null;
  return (
    <section className={styles.similar}>
      <header>
        <h3>
          <Users size={16} /> Repositories like this one
        </h3>
        <p>Same vulnerabilities, Spring Boot line and Java mean the same fixes: reuse their decisions and outcomes. <Link to={`/similar?anchor=${projectId}`}>Compare with all, sort and choose →</Link></p>
      </header>
      <ul>
        {similar.data.slice(0, 6).map((r) => (
          <li key={r.projectId}>
            <span className={styles.simScore} title="Similarity (vulnerabilities, jars, platform, code rules)">{Math.round(r.similarity.total * 100)}%</span>
            <div>
              <Link to={`/projects/${r.projectId}`}>
                <strong>{r.slug}</strong>
              </Link>
              {r.sameCohort && <Badge tone="brand">same cohort</Badge>}
              <small>{r.reasons.join(' · ')}</small>
            </div>
            <span className={styles.simDecision}>
              {r.decidedJava || r.decidedBoot ? (
                <>
                  decided: {r.decidedJava ? `Java ${r.decidedJava}` : ''} {r.decidedBoot && r.decidedBoot !== 'current' ? `· Boot ${r.decidedBoot}` : r.decidedBoot ? '· stay on Boot' : ''}
                  <Button size="sm" variant="ghost" onClick={() => onUse(r.decidedJava, r.decidedBoot)}>
                    Use
                  </Button>
                </>
              ) : (
                <small>no decision yet</small>
              )}
            </span>
          </li>
        ))}
      </ul>
    </section>
  );
}

/** What each kind of change is, in plain words: shown on the row and explained in its details. */
const KIND: Record<FixSolution['group']['kind'], { label: string; explain: string }> = {
  SPRING_BOOT: { label: 'Spring Boot', explain: 'Moves Spring Boot - and every library it manages (Spring Framework, Tomcat, Jackson, Netty…) - in one change.' },
  BOOT_PROPERTY: {
    label: 'Patch on Spring Boot',
    explain: 'Spring Boot ships this library at an older patch. One property in your build sets the fixed patch of the same release line; Spring Boot keeps managing everything else.',
  },
  RELEASE_TRAIN: { label: 'Library family', explain: 'Libraries released together under one version move together, with one setting in your build.' },
  DIRECT: { label: 'Your dependency', explain: 'A library your own build file declares. Change its version there.' },
  PARENT_UPGRADE: {
    label: 'Brings in vulnerable jars',
    explain: 'You declare this library and it pulls the vulnerable jars in. Its newer release brings fixed versions of them - you change only this library, not the jars.',
  },
  VERSION_PIN: {
    label: 'Forced version',
    explain: 'No release of the library that brings this jar in has the fix yet, so you force the jar’s version in <dependencyManagement>. That library was built with the older version, so prove it still works - see whether other repositories already run it.',
  },
};
const kindOf = (g: FixSolution['group']) =>
  g.lead.endsWith(':spring-cloud-dependencies')
    ? { label: 'Spring Cloud release', explain: 'Every Spring Cloud starter (Eureka, Config, OpenFeign, Gateway…) moves together to the release built for your Spring Boot version - never starter by starter.' }
    : KIND[g.kind];
const artifact = (coordinate: string) => coordinate.split(':').pop() ?? coordinate;
const isBomLike = (c: string) => /(-bom|-dependencies|-parent)$/.test(c);

/** The vulnerable jars a change fixes, by name: "xstream 1.4.10 · guava 17.0 · +3 more". */
function JarNames({ g }: { g: FixSolution['group'] }) {
  const jars = g.members.filter((m) => !(g.kind === 'DIRECT' && m.packageName === g.lead));
  if (jars.length === 0) return <span className={styles.jarsLine}>its own vulnerabilities</span>;
  const shown = jars.slice(0, 3);
  return (
    <span className={styles.jarsLine} title={jars.map((m) => `${m.packageName} ${m.fromVersion}${m.toVersion ? ` → ${m.toVersion}` : ''}`).join('\n')}>
      {g.kind === 'PARENT_UPGRADE' ? 'brings fixed ' : 'fixes '}
      {shown.map((m, i) => (
        <span key={m.packageName}>
          {i > 0 && ' · '}
          <b>{artifact(m.packageName)}</b> {m.fromVersion}
        </span>
      ))}
      {jars.length > 3 && ` · +${jars.length - 3} more`}
    </span>
  );
}

/** Does this repository's own code use the jars? Said plainly, both ways. */
function CodeUse({ a, compact }: { a: Assurance; compact?: boolean }) {
  if (a.code.state === 'platform') return null;
  if (a.code.state === 'used') {
    return (
      <span className={clsx(styles.codeUse, styles.codeUsed)} title={a.code.samples.map((x) => `${x.file}:${x.line}`).join('\n')}>
        <Code2 size={12} /> {compact ? `used · ${a.code.files} file${a.code.files === 1 ? '' : 's'}` : `Your code uses it in ${a.code.files} file${a.code.files === 1 ? '' : 's'}`}
      </span>
    );
  }
  if (a.code.state === 'unused') {
    return (
      <span className={clsx(styles.codeUse, styles.codeUnused)}>
        <Code2 size={12} /> {compact ? 'not used' : 'Not used by your code'}
      </span>
    );
  }
  return (
    <span className={clsx(styles.codeUse, styles.codeUnknown)}>
      <Code2 size={12} /> {a.code.state === 'loading' ? 'checking…' : 'code unknown'}
    </span>
  );
}

/**
 * For an overridden or upgraded version: is it already running somewhere? Spring Boot releases that ship it
 * themselves, and repositories of this portfolio that run it - with which Spring Boot and under which parent.
 */
function AlreadyRunning({ projectId, g, bootTarget }: { projectId: number; g: FixSolution['group']; bootTarget: string | null }) {
  const jars = useMemo(() => {
    const m = new Map<string, { packageName: string; toVersion: string }>();
    g.members.filter((x) => x.toVersion).forEach((x) => m.set(x.packageName, { packageName: x.packageName, toVersion: x.toVersion! }));
    if (g.kind !== 'SPRING_BOOT' && !isBomLike(g.lead) && g.toVersion && !m.has(g.lead)) m.set(g.lead, { packageName: g.lead, toVersion: g.toVersion });
    return [...m.values()].slice(0, 30);
  }, [g]);
  const evidence = useOverrideEvidence(projectId, jars, true);
  const inventory = useInventoryStatus();
  const line = (v: string | null) => (v ? v.split('.').slice(0, 2).join('.') : null);
  if (jars.length === 0) return null;
  return (
    <section className={styles.dSection}>
      <h4>
        <Users size={14} /> Is this version already running somewhere?
      </h4>
      <p className={styles.muted}>
        A forced or upgraded jar is safest when Spring Boot itself ships that version, or another repository already runs it with the same Spring Boot or the same
        library bringing it in.
        {inventory.data && (
          <>
            {' '}
            Dependency inventory: {inventory.data.done} of {inventory.data.repositories} repositories resolved{inventory.data.running ? ' (still running)' : ''}.
          </>
        )}
      </p>
      {evidence.isLoading && <Skeleton height={60} />}
      <ul className={styles.evidence}>
        {(evidence.data ?? []).map((e) => {
          const sameBoot = e.usages.filter((u) => bootTarget && line(u.bootVersion) === line(bootTarget));
          const sameParent = e.usages.filter((u) => e.here?.parent && u.parent === e.here.parent);
          return (
            <li key={e.packageName}>
              <div className={styles.evHead}>
                <b>{artifact(e.packageName)}</b> {e.toVersion}
                {e.here?.parent && (
                  <small>
                    {' '}
                    · here brought in by {artifact(e.here.parent)} {e.here.parentVersion}
                  </small>
                )}
                {e.here && !e.here.parent && <small> · declared in your build here</small>}
              </div>
              <div className={styles.evFacts}>
                {e.shippedBy.length > 0 ? (
                  <Badge tone="ok" icon={<ShieldCheck size={11} />} title={e.shippedBy.map((b) => `Spring Boot ${b.bootVersion} ships ${b.version}`).join('\n')}>
                    Spring Boot {e.shippedBy[0]!.bootVersion}
                    {e.shippedBy.length > 1 ? ` (+${e.shippedBy.length - 1})` : ''} ships it
                  </Badge>
                ) : (
                  <Badge tone="neutral">no Spring Boot release ships it</Badge>
                )}
                <Badge tone={e.usages.length ? 'ok' : 'neutral'}>
                  runs in {e.usages.length} other repo{e.usages.length === 1 ? '' : 's'}
                </Badge>
                {bootTarget && sameBoot.length > 0 && <Badge tone="ok">{sameBoot.length} with Spring Boot {line(bootTarget)}</Badge>}
                {sameParent.length > 0 && <Badge tone="ok">{sameParent.length} under {artifact(e.here!.parent!)}</Badge>}
              </div>
              {e.usages.length > 0 && (
                <table className={styles.evTable}>
                  <thead>
                    <tr>
                      <th>Repository</th>
                      <th>Runs</th>
                      <th>Spring Boot</th>
                      <th>Brought in by</th>
                    </tr>
                  </thead>
                  <tbody>
                    {[...e.usages]
                      .sort((x, y) => Number(sameBoot.includes(y)) + Number(sameParent.includes(y)) - Number(sameBoot.includes(x)) - Number(sameParent.includes(x)))
                      .slice(0, 8)
                      .map((u) => (
                        <tr key={u.projectId}>
                          <td>
                            <Link to={`/projects/${u.projectId}`}>{u.slug}</Link>
                          </td>
                          <td>{u.version}</td>
                          <td className={clsx(sameBoot.includes(u) && styles.match)}>{u.bootVersion ?? '—'}</td>
                          <td className={clsx(sameParent.includes(u) && styles.match)}>
                            {u.declaredDirectly ? 'declared directly' : `${artifact(u.parent ?? '')} ${u.parentVersion ?? ''}`}
                          </td>
                        </tr>
                      ))}
                  </tbody>
                </table>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

const springLine = (v: string | null) => (v ? v.split('.').slice(0, 2).join('.') : '');

/**
 * Forced versions only: other repositories that already force the same jar version (or the same a.b line) on the same
 * Spring Boot (or the same a.b line). No Spring release ships a forced version, so this is the evidence that it works.
 */
function ForcedLine({ forced }: { forced?: ForcedElsewhere[] }) {
  if (!forced || forced.length === 0) return null;
  const spring = forced[0]!.springName ? `${forced[0]!.springName} ${springLine(forced[0]!.springVersion)}` : 'the same Spring';
  // The closest proof per jar: an exact jar + exact Spring match first, else the nearest same-line one.
  const best = forced
    .map((f) => ({ f, m: f.matches[0] }))
    .filter((x) => x.m)
    .sort((x, y) => Number(y.m!.jarMatch === 'EXACT' && y.m!.springMatch === 'EXACT') - Number(x.m!.jarMatch === 'EXACT' && x.m!.springMatch === 'EXACT'));
  if (best.length === 0) {
    return (
      <span className={styles.forcedNone} title="No other repository forces this jar to this version (or the same a.b line) on the same Spring (or the same a.b line).">
        <Users size={11} /> not forced in any other repo on {spring} yet
      </span>
    );
  }
  const repos = new Set(forced.flatMap((f) => f.matches.map((m) => m.projectId)));
  const { f, m } = best[0]!;
  const exact = m!.jarMatch === 'EXACT' && m!.springMatch === 'EXACT';
  const name = f.packageName.split(':').pop();
  return (
    <span className={exact ? styles.forcedExact : styles.forcedSome} title="Other repositories already run this jar forced to this version (or the same a.b line) on the same Spring (or the same a.b line). Click the row for the full list.">
      <Users size={11} />
      {exact ? (
        <>
          already used in <b>{m!.slug}</b>: {name} <b>{m!.version}</b> on {m!.springName} <b>{m!.springVersion}</b> (exact)
        </>
      ) : (
        <>
          closest elsewhere: {name} <b>{m!.version}</b> on {m!.springName} <b>{m!.springVersion}</b> in {m!.slug} (same line, not exact)
        </>
      )}
      {repos.size > 1 && <> · {repos.size - 1} more repo{repos.size === 2 ? '' : 's'}</>}
    </span>
  );
}

function ForcedPanel({ forced }: { forced?: ForcedElsewhere[] }) {
  if (!forced || forced.length === 0) return null;
  const label = (m: 'EXACT' | 'LINE' | 'OTHER') => (m === 'EXACT' ? 'exact' : 'same line');
  return (
    <section className={styles.dSection}>
      <h4>
        <Users size={14} /> Do other repositories already force this version on the same Spring?
      </h4>
      <p className={styles.muted}>
        No Spring release ships the forced version, so the evidence is other repositories that override the jar the same way. Exact = same a.b.c; same line = the last number
        differs (for the jar and for Spring).
      </p>
      <ul className={styles.evidence}>
        {forced.map((f) => (
          <li key={f.packageName}>
            <div className={styles.evHead}>
              <b>{f.packageName.split(':').pop()}</b> forced to {f.toVersion}
              <small>
                {' '}
                · on {f.springName ?? 'Spring'} {f.springVersion ?? '?'} ·{' '}
                {f.matches.length === 0 ? 'no other repository does this' : `${f.exact} exact, ${f.sameLine} same line`}
              </small>
            </div>
            {f.matches.length > 0 && (
              <table className={styles.evTable}>
                <thead>
                  <tr>
                    <th>Repository</th>
                    <th>Forces it to</th>
                    <th>Its {f.springName ?? 'Spring'}</th>
                    <th>Spring would give it</th>
                    <th>Brought in by</th>
                  </tr>
                </thead>
                <tbody>
                  {f.matches.slice(0, 12).map((m) => (
                    <tr key={m.projectId}>
                      <td>
                        <Link to={`/projects/${m.projectId}`}>{m.slug}</Link>
                      </td>
                      <td className={clsx(m.jarMatch === 'EXACT' && styles.match)}>
                        {m.version} <small>({label(m.jarMatch)})</small>
                      </td>
                      <td className={clsx(m.springMatch === 'EXACT' && styles.match)}>
                        {m.springVersion} <small>({label(m.springMatch)})</small>
                      </td>
                      <td>{m.expected ?? '—'}</td>
                      <td>{m.parent ? `${m.parent.split(':').pop()} ${m.parentVersion ?? ''}` : 'declared directly'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}

function ChangeRow({ projectId, bootTarget, forced, s, included, locked, lockReason, onToggle, a, coverage, twin, build, onBinary, onRecheck, binaryBusy, onProve, canProve, proving, after, peers, onOutcome }: {
  projectId: number;
  bootTarget: string | null;
  forced?: ForcedElsewhere[];
  s: FixSolution;
  included: boolean;
  locked?: boolean;
  lockReason?: string | null;
  onToggle?: () => void;
  a: Assurance;
  coverage: ReferenceCoverage | undefined;
  twin: VerificationRun | undefined;
  build: VerificationRun | undefined;
  onBinary: () => void;
  onRecheck: () => void;
  binaryBusy: boolean;
  onProve: (kind: VerificationKind) => void;
  canProve: boolean;
  proving: boolean;
  after: string | null;
  peers?: StepPeers;
  onOutcome: (outcome: 'WORKS' | 'BREAKS', detail: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const g = s.group;
  const level = LEVEL[a.level];
  const kind = kindOf(g);
  return (
    <li className={clsx(styles.row, !included && styles.excluded)}>
      <div className={styles.rowHead}>
        {onToggle ? (
          <button
            type="button"
            className={clsx(styles.check, included && styles.checked)}
            onClick={onToggle}
            disabled={locked}
            aria-pressed={included}
            title={locked ? lockReason ?? undefined : included ? 'Leave this change out' : 'Include this change'}
          >
            {included && <Check size={12} />}
          </button>
        ) : (
          <span className={clsx(styles.check, styles.checked, styles.fixed)} title="Part of the Spring Boot decision">
            <Check size={12} />
          </span>
        )}
        <button type="button" className={styles.rowMain} onClick={() => setOpen(true)} title="Open the details">
          <span className={styles.rowTitle}>
            <span className={styles.titleLine}>
              <strong className={styles.lib}>{g.kind === 'SPRING_BOOT' ? 'Spring Boot' : artifact(g.lead.endsWith(':spring-cloud-dependencies') ? 'Spring Cloud' : g.lead)}</strong>
              <VersionChange from={g.fromVersion} to={g.toVersion} major={g.step === 'NEXT_MAJOR'} />
              <span className={styles.kind} title={kind.explain}>
                {kind.label}
              </span>
            </span>
            <JarNames g={g} />
            {lockReason && <small className={styles.lock}>{lockReason}</small>}
            <ForcedLine forced={forced} />
            <PeerLine peers={peers} />
          </span>
          <span className={styles.codeCell}>
            <CodeUse a={a} compact />
          </span>
          <span className={styles.level}>
            <Badge tone={level.tone} icon={level.icon}>
              {level.label}
            </Badge>
          </span>
          <span className={styles.fixes} title={`Removes ${totalOf(g.fixes)} vulnerabilities: critical, high, medium, low`}>
            <span className={styles.fixCount}>
              <b>{formatNumber(totalOf(g.fixes))}</b>
              <small>fixed</small>
            </span>
            <SeverityStrip counts={g.fixes} />
          </span>
          <ChevronRight size={16} className={styles.chev} />
        </button>
      </div>
      {open && (
        <FullscreenDialog
          onClose={() => setOpen(false)}
          title={
            <span className={styles.dTitle}>
              <strong>{g.kind === 'SPRING_BOOT' ? 'Spring Boot' : artifact(g.lead)}</strong>
              <VersionChange from={g.fromVersion} to={g.toVersion} major={g.step === 'NEXT_MAJOR'} />
              <span className={styles.kind}>{kind.label}</span>
              <Badge tone={level.tone} icon={level.icon}>
                {level.label}
              </Badge>
            </span>
          }
        >
          <div className={styles.details}>
            <div>
              <section className={styles.dSection}>
                <h4>What this change is</h4>
                <p>{kind.explain}</p>
                <p className={styles.muted}>{g.action}</p>
              </section>
              <section className={styles.dSection}>
                <h4>Vulnerable jars it fixes ({g.members.length})</h4>
                <table className={styles.evTable}>
                  <thead>
                    <tr>
                      <th>Jar</th>
                      <th>Today</th>
                      <th>After</th>
                      <th>How it gets there</th>
                      <th>Fixes</th>
                    </tr>
                  </thead>
                  <tbody>
                    {g.members.map((m) => (
                      <tr key={m.packageName}>
                        <td>
                          <b>{artifact(m.packageName)}</b> <small className={styles.muted}>{m.packageName.split(':')[0]}</small>
                        </td>
                        <td>{m.fromVersion}</td>
                        <td>{m.toVersion ?? <span className={styles.muted}>comes with it</span>}</td>
                        <td>
                          {m.via ? `brought in by ${artifact(m.via)}` : m.direct ? 'declared in your build' : g.kind === 'BOOT_PROPERTY' ? 'Spring Boot property' : 'forced version'}
                        </td>
                        <td>
                          <SeverityStrip counts={m.fixes} compact />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </section>
              <section className={styles.dSection}>
                <h4>Your code</h4>
                <CodeUse a={a} />
                {a.code.state === 'used' && (
                  <ul className={styles.samples}>
                    {a.code.samples.slice(0, 8).map((x) => (
                      <li key={`${x.file}:${x.line}`}>
                        <code>
                          {x.file}:{x.line}
                        </code>
                      </li>
                    ))}
                  </ul>
                )}
                {a.code.state === 'unused' && <p className={styles.muted}>No file of yours imports these jars: only other jars use them, so the risk is in those jars (see below).</p>}
                {a.settings.length > 0 && (
                  <p className={styles.muted}>
                    {a.settings.length} of your application settings configure it: {a.settings.slice(0, 5).map((x) => x.key).join(', ')}
                    {a.settings.length > 5 ? '…' : ''}
                  </p>
                )}
              </section>
              <SolutionDetail
                how={g.how}
                members={g.members}
                notes={g.notes}
                requiredJava={s.requiredJava && s.requiredJava >= 11 ? s.requiredJava : null}
                jakarta={g.jakarta}
                after={after}
                title="How to apply it"
                extra={<StepProof twin={twin} build={build} onStart={onProve} starting={proving} disabled={!canProve} reference={coverage} />}
              />
            </div>
            <div>
              <WillItBreak s={s} a={a} coverage={coverage} onBinary={onBinary} onRecheck={onRecheck} binaryBusy={binaryBusy} onProve={onProve} canProve={canProve} proving={proving} />
              <ForcedPanel forced={forced} />
              <AlreadyRunning projectId={projectId} g={g} bootTarget={bootTarget} />
              <PeerPanel peers={peers} onOutcome={onOutcome} />
            </div>
          </div>
        </FullscreenDialog>
      )}
    </li>
  );
}

// ------------------------------------------------------------------------------------------------ planner

/**
 * The fix plan as the three decisions a team actually takes - which Java, which Spring Boot, which extra
 * library changes - with the net gain of every option shown before it is chosen, and for every library change
 * the answer to "will it break this repository?" and the one proof still missing.
 */
export function UpgradePlanner({ projectId, onOpenRoadmap, onOpenChanges }: { projectId: number; onOpenRoadmap: () => void; onOpenChanges: () => void }) {
  const scenarios = useUpgradeScenarios(projectId);
  // The Java decision is saved on the repository: analyses elsewhere are judged against it too.
  const planJava = usePlanJava(projectId);
  // The Spring Boot decision is saved too, so similar repositories can see and reuse it.
  const planBoot = usePlanBoot(projectId);
  const sc = scenarios.data;
  const bootParam = sc?.bootTarget ?? '';
  const setBoot = (target: string) => planBoot.mutate(target || null);

  const decidedJava = sc?.javaTarget;
  const javaChoice: JavaChoice | undefined =
    sc?.java.find((j) => decidedJava != null && j.release === decidedJava) ?? sc?.java.find((j) => j.current) ?? sc?.java[0];
  const bootChoice: BootChoice | undefined =
    javaChoice?.boot.find((b) => b.target === bootParam && b.allowed) ?? javaChoice?.boot.find((b) => b.target === javaChoice.bestBoot);
  const scenario: Scenario | null = javaChoice ? { java: javaChoice.release, boot: bootChoice?.target ?? null } : null;

  const plan = useScenarioPlan(projectId, scenario);
  const qc = useQueryClient();
  const changeSet = useCreateChangeSet(projectId);
  const recordOutcome = useRecordOutcome(projectId);
  // Every option a click away is fetched ahead, so switching shows the final numbers at once.
  useEffect(() => {
    if (!sc) return;
    const wanted: Scenario[] = [];
    sc.java.forEach((j) => {
      const saved = j.boot.find((b) => b.target === sc.bootTarget && b.allowed)?.target;
      wanted.push({ java: j.release, boot: saved ?? j.bestBoot ?? null });
    });
    javaChoice?.boot.filter((b) => b.allowed).forEach((b) => wanted.push({ java: javaChoice.release, boot: b.target }));
    wanted.forEach((w) =>
      void qc.prefetchQuery({ queryKey: [...keys.project(projectId), 'fix-plan', w], queryFn: () => projectApi.fixPlan(projectId, w), staleTime: 60_000 }),
    );
  }, [sc, javaChoice, projectId, qc]);
  const coverage = useReferenceCoverage(projectId, scenario);
  const runs = useVerifications(projectId);
  const agent = useAgentStatus();
  const prove = useStartVerification(projectId);
  const analyse = useRequestAnalysis(projectId);
  const [busyBinary, setBusyBinary] = useState<string | null>(null);
  const [excluded, toggle, replaceExcluded] = useExcluded(`planner:${projectId}:${scenario?.java}:${scenario?.boot}`);

  const solutions = useMemo(() => plan.data?.solutions ?? [], [plan.data]);
  const byId = useMemo(() => new Map(solutions.map((s) => [s.group.id, s])), [solutions]);
  const javaBlocked = (s: FixSolution) => !!scenario && !!s.requiredJava && s.requiredJava > scenario.java;
  const isIncluded = (s: FixSolution, seen = 0): boolean => {
    if (s.group.kind === 'SPRING_BOOT') return true;
    if (excluded.has(s.group.id) || javaBlocked(s) || seen > 10) return false;
    const pre = s.group.prerequisite ? byId.get(s.group.prerequisite) : undefined;
    return !pre || isIncluded(pre, seen + 1);
  };
  const lockReason = (s: FixSolution) => {
    if (javaBlocked(s)) return `its jars need Java ${s.requiredJava}`;
    const pre = s.group.prerequisite ? byId.get(s.group.prerequisite) : undefined;
    if (pre && pre.group.kind !== 'SPRING_BOOT' && !isIncluded(pre)) return `needs “${short(pre.group.action)}” first`;
    return null;
  };

  const groups = useMemo(
    () => ({
      boot: solutions.filter((s) => s.group.kind === 'SPRING_BOOT'),
      cloud: solutions.filter((s) => s.group.lead.endsWith(':spring-cloud-dependencies')),
      patches: solutions.filter((s) => s.group.kind === 'BOOT_PROPERTY'),
      libraries: solutions.filter((s) => ['RELEASE_TRAIN', 'DIRECT', 'PARENT_UPGRADE'].includes(s.group.kind) && !s.group.lead.endsWith(':spring-cloud-dependencies')),
      pins: solutions.filter((s) => s.group.kind === 'VERSION_PIN'),
    }),
    [solutions],
  );

  const jars = useMemo(() => {
    const m = new Map<string, { packageName: string; version: string }>();
    solutions.filter((s) => s.group.kind !== 'SPRING_BOOT').flatMap(jarsOf).forEach((j) => m.set(jarKey(j.packageName, j.version), j));
    return [...m.values()].sort((a, b) => jarKey(a.packageName, a.version).localeCompare(jarKey(b.packageName, b.version)));
  }, [solutions]);
  const risk = useChangeRisk(projectId, jars);
  const risks = useMemo(
    () => (risk.data ? new Map<string, JarRisk>(risk.data.map((r) => [jarKey(r.packageName, r.version), r])) : jars.length === 0 ? new Map<string, JarRisk>() : undefined),
    [risk.data, jars.length],
  );

  const included = solutions.filter((s) => isIncluded(s));
  const impactRows = useMemo(
    () =>
      included.flatMap((s) => s.group.members.filter((m) => m.toVersion).map((m) => ({ packageName: m.packageName, fromVersion: m.fromVersion, toVersion: m.toVersion! }))),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [included.map((s) => s.group.id).join('|')],
  );
  const impacts = useUpgradeImpacts(impactRows);
  const stepRefs = useMemo(
    () =>
      solutions.map((s) => ({
        action: s.group.action,
        jars: s.group.members.filter((m) => m.toVersion).slice(0, 20).map((m) => ({ packageName: m.packageName, toVersion: m.toVersion! })),
      })),
    [solutions],
  );
  const peerData = usePeerEvidence(projectId, stepRefs);
  // Forced versions (patches on Spring Boot, pins): which other repositories already force them on the same Spring Boot.
  const forcedJars = useMemo(() => {
    const m = new Map<string, { packageName: string; toVersion: string }>();
    solutions
      .filter((s) => s.group.kind === 'BOOT_PROPERTY' || s.group.kind === 'VERSION_PIN')
      .forEach((s) => s.group.members.filter((x) => x.toVersion).forEach((x) => m.set(`${x.packageName}@${x.toVersion}`, { packageName: x.packageName, toVersion: x.toVersion! })));
    return [...m.values()].slice(0, 200);
  }, [solutions]);
  const bootAfter = plan.data?.solutions.find((s) => s.group.kind === 'SPRING_BOOT')?.group.toVersion ?? plan.data?.bootVersion ?? null;
  const forcedData = useForcedElsewhere(projectId, bootAfter, forcedJars);
  const forcedOf = (s: FixSolution) =>
    s.group.kind === 'BOOT_PROPERTY' || s.group.kind === 'VERSION_PIN'
      ? (forcedData.data ?? []).filter((f) => s.group.members.some((m) => m.packageName === f.packageName && m.toVersion === f.toVersion))
      : undefined;
  const peers = useMemo(() => new Map((peerData.data ?? []).map((p) => [p.action, p])), [peerData.data]);
  const impactIndex = useMemo(() => indexImpacts(impacts.data), [impacts.data]);

  if (scenarios.isLoading || (!plan.data && plan.isLoading)) return <Skeleton height={420} />;
  if (scenarios.error) return <EmptyState icon={<AlertTriangle size={24} />} title="Could not plan" body={(scenarios.error as Error).message} />;
  if (!sc || !javaChoice || !scenario) return null;
  if (totalOf(sc.openNow) === 0) {
    return <EmptyState icon={<ShieldCheck size={24} />} title="Nothing to fix" body="The latest dependency scan has no open vulnerabilities." />;
  }

  const open = sc.openNow;
  const count = (list: FixSolution[]) => sum(list.filter((s) => isIncluded(s)));
  const fixedBoot = sum(groups.boot);
  const fixedPatches = count(groups.patches);
  const fixedLibs = plus(count(groups.libraries), count(groups.cloud));
  const fixedPins = count(groups.pins);
  const left = minus(open, plus(plus(fixedBoot, fixedPatches), plus(fixedLibs, fixedPins)));
  const bestGap = totalOf(sc.bestFixable) - (totalOf(open) - totalOf(left));
  const skip = solutions.filter((s) => s.group.kind !== 'SPRING_BOOT' && !isIncluded(s)).map((s) => s.group.id);
  const latestRun = (groupId: string, kind: VerificationKind) => runs.data?.find((r) => r.groupId === groupId && r.kind === kind);
  const canProve = !!agent.data?.signedIn;
  const currentJava = sc.java.find((j) => j.current) ?? sc.java[0]!;
  const stay = javaChoice.boot.find((b) => b.kind === 'STAY');
  const maxFix = Math.max(...sc.java.map((j) => totalOf(j.fixable)));
  const recommendedJava = sc.java.find((j) => totalOf(j.fixable) === maxFix && (j.current || j.unlocks.length > 0))?.release;
  const allowedBoots = javaChoice.boot.filter((b) => b.allowed);
  const bestBootFix = Math.max(0, ...allowedBoots.map((b) => totalOf(b.fixable)));
  const recommendedBoot = allowedBoots.find((b) => totalOf(b.fixable) === bestBootFix)?.target;
  const after = (s: FixSolution) => {
    const pre = s.group.prerequisite ? byId.get(s.group.prerequisite) : undefined;
    return pre ? short(pre.group.action) : null;
  };

  /** Runs the binary check of a step; {@code force} runs it again even when a result exists. */
  const binary = async (s: FixSolution, force = false) => {
    setBusyBinary(s.group.id);
    try {
      for (const c of binaryChecksOf(s)) await analyse.mutateAsync({ ...c, force });
    } finally {
      setBusyBinary(null);
    }
  };
  const row = (s: FixSolution, toggleable: boolean) => {
    const a = assess(s, risks, coverage.data?.[s.group.id], latestRun(s.group.id, 'TWIN_APP'), latestRun(s.group.id, 'REPO_BUILD'));
    const reason = lockReason(s);
    return (
      <ChangeRow
        key={s.group.id}
        projectId={projectId}
        forced={forcedOf(s)}
        bootTarget={bootChoice?.kind === 'STAY' ? sc.bootNow : bootChoice?.target ?? sc.bootNow}
        s={s}
        included={isIncluded(s)}
        locked={!!reason}
        lockReason={reason}
        onToggle={toggleable ? () => toggle(s.group.id) : undefined}
        a={a}
        coverage={coverage.data?.[s.group.id]}
        twin={latestRun(s.group.id, 'TWIN_APP')}
        build={latestRun(s.group.id, 'REPO_BUILD')}
        onBinary={() => void binary(s)}
        onRecheck={() => void binary(s, true)}
        binaryBusy={busyBinary === s.group.id}
        onProve={(kind) => prove.mutate({ groupId: s.group.id, kind, scenario })}
        peers={peers.get(s.group.action)}
        onOutcome={(outcome, detail) => recordOutcome.mutate({ stepAction: s.group.action, outcome, detail: detail || undefined })}
        canProve={canProve}
        proving={prove.isPending && prove.variables?.groupId === s.group.id}
        after={after(s)}
      />
    );
  };
  const changeList = (list: FixSolution[], toggleable = true) => <ol className={styles.rows}>{list.map((s) => row(s, toggleable))}</ol>;
  const unchecked = (list: FixSolution[]) => list.filter((s) => isIncluded(s) && s.verification.verdict == null && s.verification.status == null);
  const checkAll = async (list: FixSolution[], force = false) => {
    for (const s of force ? list.filter((x) => isIncluded(x)) : unchecked(list)) await binary(s, force);
  };
  const stepAside = (list: FixSolution[]) => (
    <>
      <span className={styles.ready}>
        {readyCount(list)} of {list.length} low risk or proven
      </span>
      {unchecked(list).length > 0 ? (
        <Button size="sm" icon={<Cpu size={13} />} loading={!!busyBinary} onClick={() => void checkAll(list)}>
          Check APIs of {unchecked(list).length}
        </Button>
      ) : (
        <Button size="sm" variant="ghost" icon={<RotateCcw size={13} />} loading={!!busyBinary} onClick={() => void checkAll(list, true)}>
          Re-run all checks
        </Button>
      )}
    </>
  );
  const readyCount = (list: FixSolution[]) =>
    list.filter((s) => {
      const lvl = assess(s, risks, coverage.data?.[s.group.id], latestRun(s.group.id, 'TWIN_APP'), latestRun(s.group.id, 'REPO_BUILD')).level;
      return lvl === 'proven' || lvl === 'low';
    }).length;
  // Best plans: grouped 0/1 knapsack over the optional changes (value = weighted fixes, cost = risk points).
  const optional = solutions.filter((s) => s.group.kind !== 'SPRING_BOOT' && !javaBlocked(s));
  const levelOf = (s: FixSolution) =>
    assess(s, risks, coverage.data?.[s.group.id], latestRun(s.group.id, 'TWIN_APP'), latestRun(s.group.id, 'REPO_BUILD')).level;
  const weight = (c: SeverityCounts) => c.critical * 10 + c.high * 5 + c.medium * 2 + c.low;
  const optionalIds = new Set(optional.map((s) => s.group.id));
  const choices = optional.map((s) => ({
    id: s.group.id,
    value: weight(s.group.fixes),
    risk: RISK_POINTS[levelOf(s)],
    needs: s.group.prerequisite && optionalIds.has(s.group.prerequisite) ? s.group.prerequisite : null,
  }));
  const points = frontier(choices);
  const safeIds = optional.filter((s) => ['proven', 'low'].includes(levelOf(s))).map((s) => s.group.id);
  const safePoint: FrontierPoint = { risk: 0, value: 0, ids: safeIds.filter((id) => {
    const pre = byId.get(id)?.group.prerequisite;
    return !pre || !optionalIds.has(pre) || safeIds.includes(pre);
  }) };
  const totalsOf = (ids: string[]) => {
    const picked = optional.filter((s) => ids.includes(s.group.id));
    return {
      fixed: picked.reduce((n2, s) => n2 + totalOf(s.group.fixes), 0) + totalOf(sum(groups.boot)),
      risky: picked.filter((s) => !['proven', 'low'].includes(levelOf(s))).length,
      breaks: picked.filter((s) => levelOf(s) === 'breaks').length,
    };
  };
  const currentIds = optional.filter((s) => isIncluded(s)).map((s) => s.group.id).sort().join();
  const applyPlan = (ids: string[]) => replaceExcluded(optional.filter((s) => !ids.includes(s.group.id)).map((s) => s.group.id));
  const writeCode = () =>
    changeSet.mutate({ kind: 'UPGRADE', scenario, skip }, { onSuccess: () => onOpenChanges() });

  let n = 0;
  const bootName = sc.bootNow ? (bootChoice?.kind === 'STAY' ? `Spring Boot ${sc.bootNow} (stay)` : bootChoice?.label ?? null) : null;

  const fixedTotal = totalOf(open) - totalOf(left);
  return (
    <div className={clsx(styles.planner, plan.isPlaceholderData && styles.updating)} aria-busy={plan.isPlaceholderData}>
      <ImpactBar
        open={open}
        boot={fixedBoot}
        patches={fixedPatches}
        libraries={fixedLibs}
        pins={fixedPins}
        left={left}
        javaLabel={`Java ${scenario.java}${javaChoice.current ? ' (today)' : ''}`}
        bootLabel={bootName}
        onWriteCode={writeCode}
        writing={changeSet.isPending}
        extra={
          <>
          <a className={styles.link} href={upgradeWorkbookUrl(projectId, scenario, skip)} download title="These decisions and ticked changes as an Excel workbook">
            <Download size={13} /> Excel
          </a>
          <button type="button" className={styles.link} onClick={onOpenRoadmap}>
            <Layers size={13} /> Roadmap & Claude review
          </button>
          </>
        }
        known={
          <>
            Known vulnerabilities in the jars you change, today → after: <NetDelta impact={netImpact(included.flatMap((s) => s.group.members), impactIndex)} />
            {impacts.isFetching && <small> measuring…</small>}
            {bestGap > 0 && (
              <span className={styles.more}>
                {formatNumber(bestGap)} more could be fixed with other decisions
                {recommendedJava && recommendedJava !== scenario.java ? ` (Java ${recommendedJava})` : ''}.
              </span>
            )}
          </>
        }
      />

      {changeSet.isError && <p className={styles.error}>{(changeSet.error as Error).message}</p>}
      <BestPlans points={points} safe={safePoint} current={currentIds} total={totalsOf} onApply={applyPlan} />

      <Step
        n={++n}
        title="Which Java will the code run on?"
        text={
          <>
            Today: Java {sc.javaNow}
            {sc.javaAssumed ? ' (assumed - not detected; set it in Settings)' : sc.javaSource ? ` (from ${sc.javaSource})` : ''}. Higher Java releases unlock
            newer Spring and library versions. A newer Java is offered only when a Snyk fix needs it - each option names those fixes.
          </>
        }
      >
        <div className={styles.options}>
          {sc.java.map((j, i) => {
            const prev = sc.java[i - 1];
            const same = prev && totalOf(prev.fixable) === totalOf(j.fixable);
            return (
              <Option
                key={j.release}
                selected={j.release === scenario.java}
                onSelect={() => planJava.mutate(j.current ? null : j.release)}
                title={`Java ${j.release}${j.current ? ' - stay' : ''}`}
                value={totalOf(j.fixable)}
                delta={j.current ? 'today' : signed(totalOf(j.fixable) - totalOf(currentJava.fixable))}
                recommended={!j.current && j.release === recommendedJava}
                tags={same && !j.current ? <Badge>no extra fixes vs Java {prev.release}</Badge> : undefined}
                foot={
                  <>
                    {!j.current && j.unlocks.length > 0 && (
                      <span className={styles.unlocks}>
                        Needed by: {j.unlocks.slice(0, 3).join(' · ')}
                        {j.unlocks.length > 3 ? ` · +${j.unlocks.length - 3} more` : ''}
                      </span>
                    )}
                    {javaEffort(sc.javaNow, j.release, j.boot.some((b) => b.requiredJava > sc.javaNow && b.requiredJava <= j.release))}
                  </>
                }
              />
            );
          })}
        </div>
      </Step>

      {sc.bootNow && (
        <Step
          n={++n}
          title="How far does Spring Boot move?"
          text={`Today: Spring Boot ${sc.bootNow}. One decision moves Spring Framework, Security, Tomcat, Jackson, Netty… together - straight to the release you choose. Options that need a newer Java are locked.`}
          aside={groups.boot.length > 0 ? stepAside(groups.boot) : undefined}
        >
          <div className={styles.options}>
            {javaChoice.boot.map((b) => (
              <Option
                key={b.target}
                selected={b.target === bootChoice?.target}
                disabled={!b.allowed}
                onSelect={() => setBoot(b.target)}
                title={b.kind === 'STAY' ? `Stay on ${sc.bootNow}` : b.label}
                value={totalOf(b.fixable)}
                delta={stay && b.kind !== 'STAY' ? signed(totalOf(b.fixable) - totalOf(stay.fixable)) + ' vs stay' : 'patches only'}
                recommended={b.allowed && b.target === recommendedBoot}
                tags={
                  <>
                    {b.kind !== 'STAY' && <Badge tone="brand">Boot itself −{formatNumber(totalOf(b.byBoot))}</Badge>}
                    {b.kind === 'NEXT_MAJOR' && <Badge tone="warn">major migration</Badge>}
                    {b.jakarta && <Badge tone="warn">javax → jakarta</Badge>}
                    {!b.allowed && <Badge tone="neutral" icon={<Lock size={10} />}>needs Java {b.requiredJava}</Badge>}
                  </>
                }
                foot={`${b.changes} change${b.changes === 1 ? '' : 's'} in total${!b.allowed ? ` - choose Java ${b.requiredJava}+ above to unlock` : ''}`}
              />
            ))}
          </div>
          {groups.boot.length > 0 && <div className={styles.inner}>{changeList(groups.boot, false)}</div>}
          {groups.cloud.length > 0 && (
            <div className={styles.inner}>
              <p className={styles.subNote}>This repository uses Spring Cloud: it moves together with Spring Boot, to the release built for it.</p>
              {changeList(groups.cloud)}
            </div>
          )}
        </Step>
      )}

      {groups.patches.length + groups.libraries.length + groups.pins.length > 0 && (
        <Step
          n={++n}
          title="Library changes on top of that"
          text="What Spring Boot does not fix by itself. Three kinds, safest first - tick or untick any; the totals update. Click a row for the details."
          aside={stepAside([...groups.patches, ...groups.libraries, ...groups.pins])}
        >
          {groups.patches.length > 0 && (
            <div className={styles.kindGroup}>
              <h4>
                <span>Patch a library Spring Boot ships</span>
                <small>Same release line, newer patch - set with one property in your build. Lowest risk.</small>
              </h4>
              {changeList(groups.patches)}
            </div>
          )}
          {groups.libraries.length > 0 && (
            <div className={styles.kindGroup}>
              <h4>
                <span>Upgrade a library you declare</span>
                <small>
                  The library in your build file - either vulnerable itself, or the one that brings vulnerable jars in (its newer release brings fixed ones).
                </small>
              </h4>
              {changeList(groups.libraries)}
            </div>
          )}
          {groups.pins.length > 0 && (
            <div className={styles.kindGroup}>
              <h4>
                <span>Force a version - last resort</span>
                <small>
                  No release of the library that brings the jar in has the fix yet, so the jar&rsquo;s version is forced in &lt;dependencyManagement&gt;. That library was
                  built with the older version: open the row to see whether other repositories already run the forced version.
                </small>
              </h4>
              {changeList(groups.pins)}
            </div>
          )}
        </Step>
      )}

      <Step
        n={++n}
        title="Remove what you do not use"
        text="Declared dependencies your code never uses. Removing one removes its vulnerable jars with no upgrade risk. Maven finds them; the app sorts out the ones needed at run time, and 'Try removing it' proves it with a build and the tests."
      >
        <UnusedDependencies projectId={projectId} />
      </Step>

      {(plan.data?.noFix.length ?? 0) > 0 && (
        <Step n={++n} title="Still open with these decisions" text="No change within your decisions removes these. What to do instead:">
          <ul className={styles.nofix}>
            {plan.data!.noFix.map((u) => (
              <li key={`${u.packageName}@${u.installedVersion}`}>
                <Package size={14} />
                <div>
                  <strong>{u.packageName.split(':').pop()}</strong> <small>{u.installedVersion}</small>
                  {u.via && <small> · through {u.via.split(':').pop()}</small>}
                  <span>{u.advice}</span>
                </div>
                <SeverityStrip counts={u.open} />
              </li>
            ))}
          </ul>
        </Step>
      )}

      <SimilarRepos
        projectId={projectId}
        onUse={(java, boot) => {
          if (java && sc.java.some((j) => j.release === java)) planJava.mutate(java === sc.javaNow ? null : java);
          if (boot) setBoot(boot);
        }}
      />

      <div className={styles.tally} aria-live="polite">
        <span>
          Open <b>{formatNumber(totalOf(open))}</b> → <b className={styles.tallyAfter}>{formatNumber(totalOf(left))}</b>
        </span>
        <span className={styles.tallyGain}>−{formatNumber(fixedTotal)}</span>
        <small>{formatPercent(fixedTotal / Math.max(1, totalOf(open)))} fewer</small>
      </div>
    </div>
  );
}
