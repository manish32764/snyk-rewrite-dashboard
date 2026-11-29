import { ArrowDown, ArrowUp, HelpCircle, Minus } from 'lucide-react';
import type { SeverityCounts, UpgradeImpact } from '@/api/types';
import { totalOf } from '@/lib/severity';
import { Spinner } from '../atoms/Spinner';
import { StatusChip } from './StatusChip';
import styles from './NetImpactBadge.module.css';

const total = (c: SeverityCounts | null) => (c ? totalOf(c) : 0);

/** Net vulnerability change of an upgrade: how many fewer (or more), plus the before and after totals. */
export function NetImpactBadge({ impact, loading }: { impact?: UpgradeImpact; loading?: boolean }) {
  if (loading) return <StatusChip tone="pending" icon={<Spinner size={11} />}>Checking</StatusChip>;
  if (!impact || impact.net === 'UNKNOWN' || !impact.delta) {
    return <StatusChip tone="pending" icon={<HelpCircle size={14} />} title="No intelligence source knows both versions">No data</StatusChip>;
  }
  const before = total(impact.current);
  const after = total(impact.target);
  const change = after - before;
  const tone = impact.net === 'NET_GAIN' ? 'ok' : impact.net === 'NET_LOSS' ? 'bad' : 'neutral';
  const icon = change < 0 ? <ArrowDown size={14} /> : change > 0 ? <ArrowUp size={14} /> : <Minus size={14} />;
  const label = change === 0 ? 'No change' : `${Math.abs(change)} ${change < 0 ? 'fewer' : 'more'}`;
  return (
    <span className={styles.impact} title={`${impact.source}: fixes ${impact.fixed.length}, introduces ${impact.introduced.length}`}>
      <StatusChip tone={tone} icon={icon}>{label}</StatusChip>
      <span className={styles.totals}>
        {before} → <strong>{after}</strong> known
      </span>
    </span>
  );
}
