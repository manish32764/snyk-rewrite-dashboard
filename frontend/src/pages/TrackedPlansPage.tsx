import clsx from 'clsx';
import { ClipboardList, Route } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { TrackedPlanSummary } from '@/api/types';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Skeleton } from '@/components/atoms/Skeleton';
import { EmptyState } from '@/components/molecules/EmptyState';
import { StatusChip } from '@/components/molecules/StatusChip';
import { PageLayout } from '@/components/templates/PageLayout';
import { useTrackedPlans } from '@/hooks/queries';
import { formatDate, formatPercent } from '@/lib/format';
import styles from './TrackedPlansPage.module.css';

function PlanCard({ plan }: { plan: TrackedPlanSummary }) {
  const done = plan.itemsDone + plan.itemsSkipped;
  const riskDown = plan.baselineRisk ? 1 - plan.riskNow / plan.baselineRisk : 0;
  return (
    <Link to={`/plans/${plan.id}`} className={clsx(styles.card, plan.status === 'ARCHIVED' && styles.archived)}>
      <div className={styles.top}>
        <strong>{plan.name}</strong>
        {plan.status === 'ARCHIVED' ? (
          <StatusChip tone="neutral">Archived</StatusChip>
        ) : plan.onTrack ? (
          <StatusChip tone="ok">On track</StatusChip>
        ) : (
          <StatusChip tone="warn">Behind plan</StatusChip>
        )}
      </div>
      <span className={styles.scope}>
        {plan.projectIds.length === 0 ? 'Whole portfolio' : `${plan.projectIds.length} repositor${plan.projectIds.length === 1 ? 'y' : 'ies'}`} ·{' '}
        {plan.capacity} points per phase · created {formatDate(plan.createdAt)}
      </span>
      <div className={styles.bar} aria-label={`${done} of ${plan.itemsTotal} items finished`}>
        <span style={{ width: `${(done / Math.max(1, plan.itemsTotal)) * 100}%` }} />
      </div>
      <div className={styles.stats}>
        <span>
          <b>{done}</b>/{plan.itemsTotal} items
        </span>
        <span>
          phase <b>{Math.min(plan.currentPhase, plan.phases)}</b> of {plan.phases}
        </span>
        <span>
          {Math.abs(riskDown) < 0.005 ? (
            'risk unchanged since start'
          ) : (
            <>
              risk <b>{riskDown > 0 ? '−' : '+'}{formatPercent(Math.abs(riskDown))}</b> since start
            </>
          )}
        </span>
      </div>
    </Link>
  );
}

/** Every saved plan with its progress at a glance; active plans first. */
export function TrackedPlansPage() {
  const plans = useTrackedPlans();
  const active = plans.data?.filter((p) => p.status === 'ACTIVE') ?? [];
  const archived = plans.data?.filter((p) => p.status === 'ARCHIVED') ?? [];
  return (
    <PageLayout
      trail={[{ label: 'Tracked plans' }]}
      title="Tracked plans"
      description="Saved remediation plans. Each new Snyk upload marks fixed items done automatically."
      actions={
        <Link to="/plan">
          <Button variant="primary" icon={<Route size={15} />}>
            New plan
          </Button>
        </Link>
      }
    >
      {plans.isLoading && <Skeleton height={140} />}
      {plans.data && plans.data.length === 0 && (
        <Card>
          <EmptyState
            icon={<ClipboardList size={24} />}
            title="No tracked plans yet"
            body="Build a plan on the Remediation plan page, then choose “Track this plan”."
            action={
              <Link to="/plan">
                <Button variant="primary">Build a plan</Button>
              </Link>
            }
          />
        </Card>
      )}
      {active.length > 0 && (
        <div className={styles.grid}>
          {active.map((p) => (
            <PlanCard key={p.id} plan={p} />
          ))}
        </div>
      )}
      {archived.length > 0 && (
        <>
          <h2 className={styles.heading}>Archived</h2>
          <div className={styles.grid}>
            {archived.map((p) => (
              <PlanCard key={p.id} plan={p} />
            ))}
          </div>
        </>
      )}
    </PageLayout>
  );
}
