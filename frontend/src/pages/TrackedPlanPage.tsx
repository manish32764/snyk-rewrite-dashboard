import { Archive, CalendarRange, CheckCheck, Gauge, RefreshCw, Route, Target } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Skeleton } from '@/components/atoms/Skeleton';
import { DataTable } from '@/components/molecules/DataTable';
import { StatTile } from '@/components/molecules/StatTile';
import { StatusChip } from '@/components/molecules/StatusChip';
import { PlanVsActualChart } from '@/components/organisms/PlanVsActualChart';
import { TrackedPhaseList } from '@/components/organisms/TrackedPhaseList';
import { PageLayout } from '@/components/templates/PageLayout';
import { useTrackedPlan, useTrackedPlanActions } from '@/hooks/queries';
import { formatDate, formatNumber, formatPercent, formatRelative } from '@/lib/format';
import styles from './TrackedPlanPage.module.css';

const TRIGGER: Record<string, string> = {
  CREATED: 'Plan created',
  SCAN: 'New scan uploaded',
  MANUAL: 'Status changed by hand',
  REFRESH: 'Checked against latest scans',
};

/** Following a plan through: progress, plan versus actual, and every item's status. */
export function TrackedPlanPage() {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const plan = useTrackedPlan(id);
  const actions = useTrackedPlanActions(id);
  const s = plan.data?.summary;
  const readOnly = s?.status !== 'ACTIVE';
  const closedItems = s ? s.itemsDone + s.itemsSkipped : 0;

  return (
    <PageLayout
      trail={[{ label: 'Tracked plans', to: '/plans' }, { label: s?.name ?? 'Plan' }]}
      title={s?.name ?? 'Plan'}
      description={
        s && (
          <span className={styles.meta}>
            {s.status === 'ARCHIVED' ? <StatusChip tone="neutral">Archived</StatusChip> : s.onTrack ? <StatusChip tone="ok">On track</StatusChip> : <StatusChip tone="warn">Behind plan</StatusChip>}
            <span>
              {s.projectIds.length === 0 ? 'Whole portfolio' : `${s.projectIds.length} repositor${s.projectIds.length === 1 ? 'y' : 'ies'}`} · {s.capacity} points per phase ·
              created {formatDate(s.createdAt)}
            </span>
            {s.lastReconciledAt && <Badge>checked {formatRelative(s.lastReconciledAt)}</Badge>}
          </span>
        )
      }
      actions={
        s &&
        !readOnly && (
          <>
            <Button icon={<RefreshCw size={15} />} loading={actions.refresh.isPending} onClick={() => actions.refresh.mutate()} title="Mark items whose vulnerabilities are gone in the latest scans">
              Check against scans
            </Button>
            <Button
              icon={<Route size={15} />}
              loading={actions.replan.isPending}
              onClick={() => actions.replan.mutate(undefined, { onSuccess: (next) => navigate(`/plans/${next.id}`) })}
              title="Build a fresh plan for everything still open; this one is archived"
            >
              Re-plan remaining
            </Button>
            <Button variant="ghost" icon={<Archive size={15} />} loading={actions.archive.isPending} onClick={() => actions.archive.mutate()}>
              Archive
            </Button>
          </>
        )
      }
    >
      {s?.replacedById && (
        <div className={styles.notice}>
          This plan was re-planned. <Link to={`/plans/${s.replacedById}`}>Open the current plan →</Link>
        </div>
      )}
      {(actions.replan.error || actions.setStatus.error) && (
        <div className={styles.error}>{((actions.replan.error ?? actions.setStatus.error) as Error).message}</div>
      )}

      <div className="grid-4">
        <StatTile
          label="Items finished"
          icon={<CheckCheck size={16} />}
          loading={!s}
          value={s && `${closedItems} / ${s.itemsTotal}`}
          hint={s && `${formatPercent(closedItems / Math.max(1, s.itemsTotal))} · ${s.itemsSkipped} skipped`}
        />
        <StatTile
          label="Effort delivered"
          icon={<Target size={16} />}
          loading={!s}
          value={s && `${formatNumber(s.pointsDone)} pt`}
          hint={s && `of ${formatNumber(s.pointsTotal)} planned points`}
        />
        <StatTile
          label="Current phase"
          icon={<CalendarRange size={16} />}
          loading={!s}
          value={s && (s.currentPhase > s.phases ? 'Complete' : `${s.currentPhase} of ${s.phases}`)}
          hint="first phase with unfinished work"
        />
        <StatTile
          label="Risk vs plan"
          icon={<Gauge size={16} />}
          loading={!s}
          value={s && formatPercent(s.riskNow / Math.max(1, s.baselineRisk))}
          hint={s && `of the starting risk · plan expects ${formatPercent(s.plannedRiskNow / Math.max(1, s.baselineRisk))} by now`}
        />
      </div>

      <Card title="Plan versus actual" subtitle="Weighted risk: what the plan promised after each phase, and where you are today">
        {plan.data ? <PlanVsActualChart summary={plan.data.summary} phases={plan.data.phases} /> : <Skeleton height={230} />}
      </Card>

      <Card
        title="Work by phase"
        subtitle={readOnly ? 'Read-only: this plan is archived.' : 'Set each item’s status. Items a new scan proves fixed are marked done automatically (labelled “scan”).'}
        padded={false}
      >
        {plan.data ? (
          <TrackedPhaseList
            key={plan.data.summary.id}
            phases={plan.data.phases}
            currentPhase={plan.data.summary.currentPhase}
            baselineRisk={plan.data.summary.baselineRisk}
            readOnly={readOnly}
            onStatus={(itemId, status) => actions.setStatus.mutate({ itemId, status })}
          />
        ) : (
          <Skeleton height={200} />
        )}
      </Card>

      <Card title="Progress history" subtitle="Recorded whenever something changes" padded={false}>
        <DataTable
          rows={plan.data ? [...plan.data.progress].reverse() : undefined}
          loading={!plan.data}
          rowKey={(p) => `${p.recordedAt}-${p.trigger}`}
          dense
          columns={[
            { key: 'when', header: 'When', render: (p) => formatDate(p.recordedAt) },
            { key: 'what', header: 'Event', render: (p) => TRIGGER[p.trigger] ?? p.trigger },
            { key: 'items', header: 'Items finished', align: 'right', render: (p) => `${p.itemsDone} / ${p.itemsTotal}` },
            { key: 'points', header: 'Points', align: 'right', render: (p) => `${p.pointsDone} / ${p.pointsTotal}` },
            {
              key: 'risk',
              header: 'Risk vs start',
              align: 'right',
              render: (p) => formatPercent(p.openRisk / Math.max(1, s?.baselineRisk ?? 1)),
            },
          ]}
        />
      </Card>
    </PageLayout>
  );
}
