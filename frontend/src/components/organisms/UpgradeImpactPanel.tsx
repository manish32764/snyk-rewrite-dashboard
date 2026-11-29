import { ArrowRight } from 'lucide-react';
import type { SeverityCounts, UpgradeImpact } from '@/api/types';
import { formatSigned } from '@/lib/format';
import { SEVERITIES, severityKey, severityLabel } from '@/lib/severity';
import { Badge } from '../atoms/Badge';
import { Skeleton } from '../atoms/Skeleton';
import { NetImpactBadge } from '../molecules/NetImpactBadge';
import styles from './UpgradeImpactPanel.module.css';

function Column({ title, counts }: { title: string; counts: SeverityCounts | null }) {
  return (
    <div className={styles.column}>
      <span className={styles.columnTitle}>{title}</span>
      {SEVERITIES.map((s) => (
        <div key={s} className={styles.line}>
          <span>{severityLabel[s]}</span>
          <strong>{counts ? counts[severityKey[s]] : '—'}</strong>
        </div>
      ))}
    </div>
  );
}

/** Side-by-side vulnerability counts for current vs recommended version, with the delta and advisory lists. */
export function UpgradeImpactPanel({ impact, loading }: { impact: UpgradeImpact | undefined; loading: boolean }) {
  if (loading) return <Skeleton height={160} />;
  if (!impact) return null;
  return (
    <div className={styles.panel}>
      <div className={styles.head}>
        <NetImpactBadge impact={impact} />
        {impact.source && <Badge tone="brand">source: {impact.source.toLowerCase().replaceAll('_', ' ')}</Badge>}
        <code className={styles.purl}>{impact.purlTo}</code>
      </div>
      <div className={styles.grid}>
        <Column title={impact.fromVersion} counts={impact.current} />
        <ArrowRight className={styles.arrow} size={18} aria-hidden />
        <Column title={impact.toVersion} counts={impact.target} />
        <div className={`${styles.column} ${styles.delta}`}>
          <span className={styles.columnTitle}>Change</span>
          {SEVERITIES.map((s) => {
            const d = impact.delta ? impact.delta[severityKey[s]] : 0;
            return (
              <div key={s} className={styles.line}>
                <span>{severityLabel[s]}</span>
                <strong className={d < 0 ? styles.good : d > 0 ? styles.bad : undefined}>{impact.delta ? formatSigned(d) : '—'}</strong>
              </div>
            );
          })}
        </div>
      </div>
      {(impact.fixed.length > 0 || impact.introduced.length > 0) && (
        <div className={styles.lists}>
          {impact.fixed.length > 0 && (
            <div>
              <span className={styles.listTitle}>Fixed ({impact.fixed.length})</span>
              <div className={styles.ids}>{impact.fixed.map((id) => <code key={id}>{id}</code>)}</div>
            </div>
          )}
          {impact.introduced.length > 0 && (
            <div>
              <span className={`${styles.listTitle} ${styles.bad}`}>Introduced ({impact.introduced.length})</span>
              <div className={styles.ids}>{impact.introduced.map((id) => <code key={id}>{id}</code>)}</div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
