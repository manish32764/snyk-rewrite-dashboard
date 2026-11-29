import clsx from 'clsx';
import { TrendingDown, TrendingUp } from 'lucide-react';
import type { NetImpact } from '@/lib/impact';
import { total } from '@/lib/impact';
import styles from './NetDelta.module.css';

/**
 * "41 → 3 known vulns, 38 fewer": the net effect of a change on the jars it touches. Wording carries the meaning;
 * green / red only reinforce it.
 */
export function NetDelta({ impact, compact }: { impact: NetImpact; compact?: boolean }) {
  if (impact.measured === 0) {
    return <span className={styles.unknown}>{compact ? 'net: n/a' : 'net effect not measured yet'}</span>;
  }
  const before = total(impact.before);
  const after = total(impact.after);
  const better = impact.net > 0;
  const worse = impact.net < 0;
  return (
    <span
      className={clsx(styles.delta, better && styles.better, worse && styles.worse)}
      title={`Known vulnerabilities of ${impact.measured} of ${impact.jars} jar(s): ${before} now, ${after} after the change`}
    >
      {better ? <TrendingDown size={13} /> : worse ? <TrendingUp size={13} /> : null}
      <span className={styles.nums}>
        {before} → {after}
      </span>
      <strong>{better ? `${impact.net} fewer` : worse ? `${-impact.net} more` : 'no change'}</strong>
    </span>
  );
}
