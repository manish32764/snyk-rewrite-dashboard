import { ArrowLeft, ChevronLeft, ChevronRight } from 'lucide-react';
import { useMemo } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useUpgradePlan } from '@/hooks/queries';
import { bucketOf } from '@/lib/upgradeBuckets';
import { Button } from '../atoms/Button';
import styles from './AnalysisPager.module.css';

/**
 * Keeps the user moving through the work: back to the plan, or straight to the previous/next upgrade that
 * still needs attention (breaking or review), in the plan's own priority order.
 */
export function AnalysisPager({ projectId, analysisId }: { projectId: number; analysisId: number }) {
  const navigate = useNavigate();
  const plan = useUpgradePlan(projectId);

  const queue = useMemo(() => {
    const seen = new Set<number>();
    return (plan.data ?? []).filter((r) => {
      if (!r.analysisId || seen.has(r.analysisId)) return false;
      seen.add(r.analysisId);
      const bucket = bucketOf(r);
      return bucket === 'breaking' || bucket === 'review' || r.analysisId === analysisId;
    });
  }, [plan.data, analysisId]);

  const at = queue.findIndex((r) => r.analysisId === analysisId);
  const go = (offset: number) => {
    const target = queue[at + offset];
    if (target?.analysisId) navigate(`/analyses/${target.analysisId}`);
  };

  return (
    <nav className={styles.pager} aria-label="Upgrades needing attention">
      <Link to={`/projects/${projectId}`} className={styles.back}>
        <ArrowLeft size={15} />
        Back to upgrade plan
      </Link>
      {at >= 0 && queue.length > 1 && (
        <div className={styles.steps}>
          <span className={styles.position}>
            {at + 1} of {queue.length} needing attention
          </span>
          <Button size="sm" icon={<ChevronLeft size={14} />} disabled={at === 0} onClick={() => go(-1)}>
            Previous
          </Button>
          <Button size="sm" disabled={at >= queue.length - 1} onClick={() => go(1)}>
            Next
            <ChevronRight size={14} style={{ verticalAlign: '-3px', marginLeft: 4 }} />
          </Button>
        </div>
      )}
    </nav>
  );
}
