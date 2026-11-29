import clsx from 'clsx';
import { CalendarRange, ClipboardCheck, Download, Flag, Gauge, ShieldCheck, Sigma } from 'lucide-react';
import { useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useTrackedPlanActions } from '@/hooks/queries';
import type { PlanRepo, PlanStrategy, PlanView } from '@/api/types';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Skeleton } from '@/components/atoms/Skeleton';
import { DataTable } from '@/components/molecules/DataTable';
import { ProjectPicker } from '@/components/molecules/ProjectPicker';
import { SeverityHeader, SeverityStrip } from '@/components/molecules/SeverityStrip';
import { StatTile } from '@/components/molecules/StatTile';
import { BurndownChart } from '@/components/organisms/BurndownChart';
import { PlanPhaseList } from '@/components/organisms/PlanPhaseList';
import { MultiRepoSteps } from '@/components/organisms/MultiRepoSteps';
import { Tabs } from '@/components/molecules/Tabs';
import { Columns3, ListOrdered } from 'lucide-react';
import { PageLayout } from '@/components/templates/PageLayout';
import { useProjectDirectory, useRemediationPlan } from '@/hooks/queries';
import { formatNumber, formatPercent } from '@/lib/format';
import styles from './PlanPage.module.css';

const STRATEGIES: { id: PlanStrategy; title: string; text: string }[] = [
  { id: 'BALANCED', title: 'Most risk per phase', text: 'Each phase picks the fixes that remove the most weighted risk within its capacity.' },
  { id: 'CRITICAL_FIRST', title: 'Criticals first', text: 'Clears critical vulnerabilities before anything else, then highs.' },
  { id: 'QUICK_WINS', title: 'Quick wins', text: 'Best value per effort point first: fastest visible progress.' },
];

const CAPACITY_PRESETS = [
  { label: '1 developer', points: 10 },
  { label: 'Small team', points: 30 },
  { label: 'Team', points: 60 },
  { label: 'Large team', points: 150 },
];

function exportCsv(plan: PlanView) {
  const rows = [['phase', 'repository', 'kind', 'item', 'from', 'to', 'critical', 'high', 'medium', 'low', 'effort_points', 'verdict', 'why_this_effort']];
  plan.phases.forEach((p) =>
    p.items.forEach((w) =>
      rows.push([String(p.number), w.projectSlug, w.kind, w.packageName ?? w.title, w.fromVersion ?? '', w.toVersion ?? '',
        String(w.fixes.critical), String(w.fixes.high), String(w.fixes.medium), String(w.fixes.low), String(w.cost),
        w.verdict ?? '', w.reasons.join('; ')]),
    ),
  );
  const csv = rows.map((r) => r.map((c) => `"${c.replaceAll('"', '""')}"`).join(',')).join('\n');
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv' }));
  const a = Object.assign(document.createElement('a'), { href: url, download: 'remediation-plan.csv' });
  a.click();
  URL.revokeObjectURL(url);
}

/**
 * Remediation planner: turns the current findings, upgrade plans and compatibility verdicts into a phased,
 * capacity-bounded schedule, and shows when the portfolio (and every repository) gets clean.
 */
export function PlanPage() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const directory = useProjectDirectory();
  const initialProjects = (params.get('projects') ?? '').split(',').map(Number).filter((n) => n > 0);
  const [projectIds, setProjectIds] = useState<number[]>(initialProjects);
  const [strategy, setStrategy] = useState<PlanStrategy>('BALANCED');
  const [capacity, setCapacity] = useState(initialProjects.length === 1 ? 10 : 60);
  const [includeCode, setIncludeCode] = useState(false);
  const [deferBreaking, setDeferBreaking] = useState(true);
  // With repositories chosen, their upgrade steps side by side come first; the phased schedule is the second view.
  const [view, setView] = useState<'steps' | 'schedule'>(initialProjects.length > 0 ? 'steps' : 'schedule');

  const request = useMemo(
    () => ({ projectIds, strategy, capacity, maxPhases: 200, includeCode, deferBreaking }),
    [projectIds, strategy, capacity, includeCode, deferBreaking],
  );
  const plan = useRemediationPlan(request);
  const { save } = useTrackedPlanActions();
  const scopeName = projectIds.length === 0
    ? 'Portfolio'
    : projectIds.length === 1
      ? (directory.data?.find((d) => d.id === projectIds[0])?.slug.split('/').pop() ?? 'Repository')
      : `${projectIds.length} repositories`;
  const track = () =>
    save.mutate(
      { name: `${scopeName} plan - ${new Date().toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' })}`, request },
      { onSuccess: (saved) => navigate(`/plans/${saved.id}`) },
    );
  const p = plan.data;
  const reduced = p && p.totals.riskNow ? 1 - p.totals.riskAfter / p.totals.riskNow : 0;
  const firstPhaseShare = p && p.phases[0] && p.totals.riskNow ? 1 - p.phases[0].remainingRiskAfter / p.totals.riskNow : 0;

  return (
    <PageLayout
      trail={[{ label: 'Remediation plan' }]}
      title="Remediation plan"
      description="The chosen repositories' upgrade steps side by side - Java, Spring Boot, then each library change lined up across them - and a phased schedule your team can deliver."
      actions={
        p && view === 'schedule' && (
          <>
            <Button icon={<Download size={15} />} onClick={() => exportCsv(p)}>
              Export CSV
            </Button>
            <Button variant="primary" icon={<ClipboardCheck size={15} />} loading={save.isPending} onClick={track} title="Save this plan and follow its progress">
              Track this plan
            </Button>
          </>
        )
      }
    >
      <Card padded>
        <div className={styles.controls}>
          <div className={styles.control}>
            <span className={styles.label}>Repositories</span>
            <ProjectPicker projects={directory.data ?? []} selected={projectIds} onChange={setProjectIds} />
          </div>
        </div>
      </Card>

      <Tabs<'steps' | 'schedule'>
        items={[
          { key: 'steps', label: 'Upgrade steps side by side', icon: <Columns3 size={15} />, count: projectIds.length || undefined },
          { key: 'schedule', label: 'Phased schedule', icon: <ListOrdered size={15} /> },
        ]}
        active={view}
        onChange={setView}
      />

      {view === 'steps' && (
        projectIds.length === 0 ? (
          <Card padded>
            <p className={styles.hint}>
              Choose repositories above (or from Similar repositories / Migration waves) to see their steps side by side: each column is a repository, each row a decision or
              library change, lined up so a change needed in several repositories is decided once.
            </p>
          </Card>
        ) : (
          <MultiRepoSteps projectIds={projectIds} />
        )
      )}

      {view === 'schedule' && (
      <>
      <Card padded>
        <div className={styles.controls}>
          <div className={styles.control}>
            <span className={styles.label}>Effort per phase (points)</span>
            <div className={styles.capacity}>
              <input
                type="number"
                min={1}
                max={2000}
                value={capacity}
                onChange={(e) => setCapacity(Math.max(1, Number(e.target.value) || 1))}
                aria-label="Effort points per phase"
              />
              {CAPACITY_PRESETS.map((c) => (
                <button
                  key={c.points}
                  type="button"
                  className={clsx(styles.chip, capacity === c.points && styles.chipOn)}
                  onClick={() => setCapacity(c.points)}
                >
                  {c.label}
                </button>
              ))}
            </div>
          </div>
          <div className={styles.control}>
            <span className={styles.label}>Options</span>
            <label className={styles.toggle}>
              <input type="checkbox" checked={deferBreaking} onChange={(e) => setDeferBreaking(e.target.checked)} />
              Schedule breaking upgrades last
            </label>
            <label className={styles.toggle}>
              <input type="checkbox" checked={includeCode} onChange={(e) => setIncludeCode(e.target.checked)} />
              Include source-code findings
            </label>
          </div>
        </div>
        <div className={styles.strategies} role="radiogroup" aria-label="Prioritisation strategy">
          {STRATEGIES.map((s) => (
            <button
              key={s.id}
              type="button"
              role="radio"
              aria-checked={strategy === s.id}
              className={clsx(styles.strategy, strategy === s.id && styles.strategyOn)}
              onClick={() => setStrategy(s.id)}
            >
              <strong>{s.title}</strong>
              <span>{s.text}</span>
            </button>
          ))}
        </div>
      </Card>

      <div className="grid-4">
        <StatTile
          label="Phases to finish"
          icon={<CalendarRange size={16} />}
          loading={!p}
          value={p && formatNumber(p.totals.phases)}
          hint={p && `${formatNumber(p.totals.items)} work items · ${formatNumber(p.totals.cost)} effort points`}
        />
        <StatTile
          label="Risk removed by the plan"
          icon={<Gauge size={16} />}
          loading={!p}
          value={p && formatPercent(reduced)}
          hint={p && `Phase 1 alone removes ${formatPercent(firstPhaseShare)}`}
        />
        <StatTile
          label="Repositories fully remediated"
          icon={<Flag size={16} />}
          loading={!p}
          value={p && `${p.totals.reposCleared} / ${p.totals.repos}`}
          hint="every fixable finding scheduled"
        />
        <StatTile
          label="Left after the plan"
          icon={<ShieldCheck size={16} />}
          loading={!p}
          value={p && formatNumber(p.totals.residual.critical + p.totals.residual.high)}
          hint={p && `critical + high with no fix available yet${includeCode ? '' : ' or in source code'}`}
        />
      </div>

      <Card title="Projected burn-down" subtitle="Open issues left after each phase, if the plan is followed">
        {p ? <BurndownChart plan={p} /> : <Skeleton height={260} />}
      </Card>

      <Card
        title="Phases"
        subtitle="Click a phase to see its work. Hover the effort points to see how each estimate was made."
        padded={false}
      >
        {p ? <PlanPhaseList key={JSON.stringify(request)} phases={p.phases} capacity={capacity} riskNow={p.totals.riskNow} /> : <Skeleton height={200} />}
      </Card>

      <Card title="When each repository is done" subtitle="Sorted by the phase in which its last fix is scheduled" padded={false}>
        <DataTable<PlanRepo>
          rows={p?.repositories}
          loading={!p}
          rowKey={(r) => r.projectId}
          onRowClick={(r) => navigate(`/projects/${r.projectId}`)}
          columns={[
            { key: 'repo', header: 'Repository', render: (r) => <strong>{r.slug}</strong> },
            { key: 'now', header: <SeverityHeader label="Open now" />, render: (r) => <SeverityStrip counts={r.openNow} /> },
            { key: 'left', header: <SeverityHeader label="Left after plan" />, render: (r) => <SeverityStrip counts={r.residual} /> },
            { key: 'work', header: 'Work', align: 'right', render: (r) => `${r.items} items · ${r.cost} pt` },
            {
              key: 'done',
              header: 'Done in',
              align: 'right',
              render: (r) => (r.completedInPhase ? <strong>Phase {r.completedInPhase}</strong> : r.items ? 'beyond plan' : 'nothing to do'),
            },
          ]}
        />
      </Card>

      {p && (
        <Card title="How this plan is calculated" subtitle="Every number above can be traced back to these rules">
          <ul className={styles.assumptions}>
            {p.assumptions.map((a) => (
              <li key={a}>
                <Sigma size={14} />
                {a}
              </li>
            ))}
          </ul>
        </Card>
      )}
      </>
      )}
    </PageLayout>
  );
}
