import clsx from 'clsx';
import { ArrowUpRight, ChevronRight, Coffee, Download, LifeBuoy, Rocket, ShieldCheck, Sparkles } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { projectApi } from '@/api/endpoints';
import type { FixSolution, ReferenceCoverage, RepoFixPlan, ReviewStepDecision, VerificationKind, VerificationRun } from '@/api/types';
import { useAgentStatus, usePlanReviews, useReferenceCoverage, useStartReview, useStartVerification, useUpgradeImpacts, useVerifications } from '@/hooks/queries';
import { formatNumber, formatPercent } from '@/lib/format';
import { type ImpactIndex, indexImpacts, netImpact, sumNet } from '@/lib/impact';
import { totalOf } from '@/lib/severity';
import { Badge } from '../atoms/Badge';
import { Skeleton } from '../atoms/Skeleton';
import { EmptyState } from '../molecules/EmptyState';
import { EvidenceLadder, type EvidenceRung } from '../molecules/EvidenceLadder';
import { NetDelta } from '../molecules/NetDelta';
import { SeverityStrip } from '../molecules/SeverityStrip';
import { SolutionBadge } from '../molecules/SolutionBadge';
import { VerdictBadge } from '../molecules/VerdictBadge';
import { VersionChange } from '../molecules/VersionChange';
import { DecisionBadge, DecisionCallout, ReviewPanel } from './ReviewPanel';
import { SolutionDetail } from './SolutionDetail';
import { StepProof } from './StepProof';
import styles from './FixPlanView.module.css';

/** The four kinds of proof, and how far this step has got on each. */
function evidenceOf(
  s: FixSolution,
  decision: ReviewStepDecision | undefined,
  twin: VerificationRun | undefined,
  build: VerificationRun | undefined,
  reference?: ReferenceCoverage,
): EvidenceRung[] {
  const v = s.verification;
  const jars = s.group.members.filter((m) => m.toVersion).length;
  const binary: EvidenceRung =
    v.verdict === 'COMPATIBLE'
      ? { label: 'Binary check', state: 'done', detail: `No removed or changed API is linked by your code or other jars (${v.analysedMembers} of ${jars} jar changes checked)` }
      : v.verdict
        ? {
            label: 'Binary check',
            state: 'warn',
            detail: `${v.verdict === 'BREAKING' ? `${v.blockers} blocker(s)` : `${v.majors} warning(s) to review`} in ${v.analysedMembers} of ${jars} jar changes checked`,
          }
        : { label: 'Binary check', state: 'missing', detail: 'Not run yet - runs automatically before a Claude review' };
  const review: EvidenceRung = decision
    ? {
        label: 'Claude code review',
        state: decision.decision === 'ACCEPT' ? 'done' : 'warn',
        detail: decision.decision === 'ACCEPT' ? 'Read how the code uses these libraries: accepted' : `Read the code: ${decision.decision.toLowerCase()}`,
      }
    : { label: 'Claude code review', state: 'missing', detail: 'Not reviewed yet' };
  const fromRun = (run: VerificationRun | undefined, label: string, missing: string): EvidenceRung => {
    if (!run || run.status === 'QUEUED' || run.status === 'RUNNING') {
      return { label, state: 'missing', detail: run ? `Running: ${run.progress ?? 'starting'}` : missing };
    }
    if (run.status === 'FAILED') return { label, state: 'warn', detail: `Could not complete: ${run.error ?? 'error'}` };
    return { label, state: run.verdict === 'PASSED' ? 'done' : 'warn', detail: run.result?.summary ?? run.verdict ?? '' };
  };
  return [
    binary,
    review,
    fromRun(
      build,
      'Build & tests',
      decision?.unverified ? `Not run. Still to prove: ${decision.unverified}` : 'Not run - use "Build a copy" below',
    ),
    !twin && reference?.covered
      ? { label: 'Runtime (reference app)', state: 'done', detail: `${reference.reason} No per-repository twin needed.` }
      : fromRun(twin, 'Runtime (twin app)', reference ? `Not run - ${reference.reason}` : 'Not run - use "Run twin check" below'),
  ];
}

function SolutionCard({ n, s, after, impacts, decision, defaultOpen, twin, build, onProve, proving, canProve, reference }: {
  n: number;
  s: FixSolution;
  after: (id: string) => string | null;
  impacts: ImpactIndex;
  decision: ReviewStepDecision | undefined;
  defaultOpen: boolean;
  twin: VerificationRun | undefined;
  build: VerificationRun | undefined;
  onProve: (kind: VerificationKind) => void;
  proving: boolean;
  canProve: boolean;
  reference: ReferenceCoverage | undefined;
}) {
  const [open, setOpen] = useState(defaultOpen);
  const g = s.group;
  return (
    <li className={clsx(styles.card, open && styles.open)}>
      <button type="button" className={styles.head} onClick={() => setOpen((o) => !o)} aria-expanded={open}>
        <span className={styles.n}>{n}</span>
        <span className={styles.what}>
          <strong>{g.action}</strong>
          <span className={styles.sub}>
            <SolutionBadge type={g.kind} />
            <VersionChange from={g.fromVersion} to={g.toVersion} />
            <small>
              {g.members.length} vulnerable jar{g.members.length === 1 ? '' : 's'}
            </small>
            <NetDelta impact={netImpact(g.members, impacts)} compact />
            {s.verification.verdict && (
              <Link to={`/analyses/${s.verification.analysisId}`} onClick={(e) => e.stopPropagation()} title="Open the compatibility analysis">
                <VerdictBadge status="COMPLETED" verdict={s.verification.verdict} />
              </Link>
            )}
            {decision && <DecisionBadge decision={decision} />}
          </span>
        </span>
        <SeverityStrip counts={g.fixes} />
        <ChevronRight size={16} className={styles.chevron} />
      </button>
      {open && (
        <SolutionDetail
          how={g.how}
          members={g.members}
          notes={g.notes}
          requiredJava={s.requiredJava && s.requiredJava >= 11 ? s.requiredJava : null}
          jakarta={g.jakarta}
          after={g.prerequisite ? after(g.prerequisite) : null}
          impacts={impacts}
          title={`Step ${n}: ${g.action}`}
          extra={
            <>
              <EvidenceLadder rungs={evidenceOf(s, decision, twin, build, reference)} />
              {decision && <DecisionCallout decision={decision} />}
              <StepProof twin={twin} build={build} onStart={onProve} starting={proving} disabled={!canProve} reference={reference} />
            </>
          }
        />
      )}
    </li>
  );
}

function Section({ icon, title, text, aside, children }: { icon: ReactNode; title: string; text: string; aside?: ReactNode; children: ReactNode }) {
  return (
    <section className={styles.section}>
      <header>
        <span className={styles.icon}>{icon}</span>
        <div className={styles.sectionText}>
          <h3>{title}</h3>
          <p>{text}</p>
        </div>
        {aside && <div className={styles.aside}>{aside}</div>}
      </header>
      {children}
    </section>
  );
}

/**
 * A repository's vulnerabilities as an ordered roadmap of grouped changes - current lines first, then the Java
 * migration, next majors, last-resort pins and what has no fix - with the net effect of every change and, once
 * Claude has reviewed the plan against the code, Claude's decision on each step.
 */
export function FixPlanView({ projectId, plan, loading }: { projectId: number; plan: RepoFixPlan | undefined; loading: boolean }) {
  const groups = useMemo(() => {
    const s = plan?.solutions ?? [];
    return {
      now: s.filter((x) => !x.needsNewerJava && x.group.step === 'IN_LINE' && x.group.kind !== 'VERSION_PIN'),
      java: s.filter((x) => x.needsNewerJava),
      majors: s.filter((x) => !x.needsNewerJava && x.group.step === 'NEXT_MAJOR' && x.group.kind !== 'VERSION_PIN'),
      pins: s.filter((x) => !x.needsNewerJava && x.group.kind === 'VERSION_PIN'),
    };
  }, [plan]);
  // Same order (and numbering) as the backend's review prompt.
  const ordered = useMemo(() => [...groups.now, ...groups.java, ...groups.majors, ...groups.pins], [groups]);
  const numberOf = useMemo(() => new Map(ordered.map((s, i) => [s.group.id, i + 1])), [ordered]);
  const after = (id: string) => {
    const n = numberOf.get(id);
    const s = n ? ordered[n - 1] : undefined;
    return s ? `step ${n} - ${s.group.action.split(' - ')[0]}` : null;
  };

  const rows = useMemo(
    () =>
      ordered.flatMap((s) =>
        s.group.members.filter((m) => m.toVersion).map((m) => ({ packageName: m.packageName, fromVersion: m.fromVersion, toVersion: m.toVersion! })),
      ),
    [ordered],
  );
  const impactQuery = useUpgradeImpacts(rows);
  const impacts = useMemo(() => indexImpacts(impactQuery.data), [impactQuery.data]);

  const agent = useAgentStatus();
  const reviews = usePlanReviews(projectId);
  const start = useStartReview(projectId);
  const runs = useVerifications(projectId);
  const references = useReferenceCoverage(projectId);
  const prove = useStartVerification(projectId);
  // Runs come newest first: the first match is the latest for that step and kind.
  const latestRun = (groupId: string, kind: VerificationKind) => runs.data?.find((r) => r.groupId === groupId && r.kind === kind);
  const latest = reviews.data?.find((r) => r.status === 'COMPLETED');
  const decisions = useMemo(() => {
    const m = new Map<string, ReviewStepDecision>();
    const byStep = new Map((latest?.decisions?.steps ?? []).map((d) => [d.step, d]));
    latest?.steps.forEach((st) => {
      const d = byStep.get(st.step);
      if (d) m.set(st.groupId, d);
    });
    return m;
  }, [latest]);

  if (loading || !plan) return <Skeleton height={320} />;
  if (plan.solutions.length === 0 && plan.noFix.length === 0) {
    return <EmptyState icon={<ShieldCheck size={24} />} title="Nothing to fix" body="The latest dependency scan has no open vulnerabilities." />;
  }
  const open = totalOf(plan.openNow);
  const fixable = totalOf(plan.fixable);
  const targetJava = Math.max(0, ...groups.java.map((s) => s.requiredJava ?? 0));
  const net = (list: FixSolution[]) => sumNet(list.map((s) => netImpact(s.group.members, impacts)));
  const cards = (list: FixSolution[]) => (
    <ol className={styles.cards}>
      {list.map((s) => {
        const n = numberOf.get(s.group.id) ?? 0;
        return (
          <SolutionCard
            key={s.group.id}
            n={n}
            s={s}
            after={after}
            impacts={impacts}
            decision={decisions.get(s.group.id)}
            defaultOpen={n === 1}
            twin={latestRun(s.group.id, 'TWIN_APP')}
            build={latestRun(s.group.id, 'REPO_BUILD')}
            onProve={(kind) => prove.mutate({ groupId: s.group.id, kind })}
            proving={prove.isPending && prove.variables?.groupId === s.group.id}
            canProve={!!agent.data?.signedIn}
            reference={references.data?.[s.group.id]}
          />
        );
      })}
    </ol>
  );

  return (
    <div className={styles.view}>
      <div className={styles.summary}>
        <div>
          <strong>
            {formatNumber(plan.solutions.length)} change{plan.solutions.length === 1 ? '' : 's'} fix {formatNumber(fixable)} of {formatNumber(open)} open
            vulnerabilities ({formatPercent(fixable / Math.max(1, open))})
          </strong>
          <span>
            Grouped the way teams ship upgrades: one Spring Boot bump, one version per release train, transitive jars through the dependency that
            pulls them in. Pinning a version is the last resort.
          </span>
          <span className={styles.netLine}>
            Known vulnerabilities of all jars these changes touch: <NetDelta impact={net(ordered)} />
            {impactQuery.isFetching && <small> measuring…</small>}
          </span>
        </div>
        <div className={styles.summaryFacts}>
          <Badge tone="neutral" icon={<Coffee size={11} />} title={plan.javaSource ? `Detected from ${plan.javaSource}` : 'Set it in Settings'}>
            {plan.javaRelease ? `Java ${plan.javaRelease}` : 'Java level unknown'}
          </Badge>
          <a href={projectApi.fixPlanRecipeUrl(plan.projectId, 'CURRENT_LINES')} download className={styles.planLink} title="OpenRewrite recipe for the steps on your current lines (no Java change)">
            <Download size={13} /> rewrite.yml
          </a>
          <a href={projectApi.fixPlanRecipeUrl(plan.projectId, 'ALL')} download className={styles.planLink} title="Including next majors and the Java migration recipes">
            <Download size={13} /> incl. migrations
          </a>
          <Link to={`/plan?projects=${plan.projectId}`} className={styles.planLink}>
            Schedule into phases <ArrowUpRight size={13} />
          </Link>
        </div>
      </div>

      <ReviewPanel
        status={agent.data}
        reviews={reviews.data}
        onStart={(scope) => start.mutate(scope)}
        starting={start.isPending}
        startError={start.error ? (start.error as Error).message : null}
        promptUrl={(scope) => `/api/projects/${projectId}/reviews/prompt?scope=${scope}`}
        stepLabel={(n) => {
          const s = ordered[n - 1];
          return s ? `Step ${n}: ${s.group.action}` : `Step ${n}`;
        }}
      />

      {groups.now.length > 0 && (
        <Section
          icon={<Sparkles size={16} />}
          title="Start here - stay on your current versions"
          text="Low-risk changes on the lines you already use. No Java change."
          aside={<NetDelta impact={net(groups.now)} />}
        >
          {cards(groups.now)}
        </Section>
      )}
      {groups.java.length > 0 && (
        <Section
          icon={<Coffee size={16} />}
          title={`Then move to Java ${targetJava}`}
          text={`These upgrades need Java ${targetJava}${plan.javaRelease ? ` (the repository uses Java ${plan.javaRelease})` : ''}. Plan them as one migration: JDK first, then these in order${groups.java.some((s) => s.group.jakarta) ? ', including the javax → jakarta rename' : ''}.`}
          aside={<NetDelta impact={net(groups.java)} />}
        >
          {cards(groups.java)}
        </Section>
      )}
      {groups.majors.length > 0 && (
        <Section
          icon={<Rocket size={16} />}
          title="Then the next major versions"
          text="What the current lines cannot fix. Each one comes after the step it builds on."
          aside={<NetDelta impact={net(groups.majors)} />}
        >
          {cards(groups.majors)}
        </Section>
      )}
      {groups.pins.length > 0 && (
        <Section
          icon={<LifeBuoy size={16} />}
          title="Last resort - pin a transitive version"
          text="No release of the dependency that pulls these in brings a fixed version yet. Pin in dependencyManagement and remove the pin once the parent catches up."
          aside={<NetDelta impact={net(groups.pins)} />}
        >
          {cards(groups.pins)}
        </Section>
      )}
      {plan.noFix.length > 0 && (
        <Section icon={<ShieldCheck size={16} />} title="No fixed release yet" text="No upgrade removes these. What to do instead:">
          <ul className={styles.nofix}>
            {plan.noFix.map((u) => (
              <li key={`${u.packageName}@${u.installedVersion}`}>
                <div>
                  <strong>{u.packageName.split(':').pop()}</strong> <small>{u.installedVersion}</small>
                  {u.via && <small> · through {u.via.split(':').pop()}</small>}
                </div>
                <span>{u.advice}</span>
                <SeverityStrip counts={u.open} />
              </li>
            ))}
          </ul>
        </Section>
      )}
    </div>
  );
}
