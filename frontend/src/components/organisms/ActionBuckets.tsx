import clsx from 'clsx';
import { CircleCheck, CircleDashed, CircleX, TriangleAlert } from 'lucide-react';
import type { ReactNode } from 'react';
import type { Bucket, BucketFilter } from '@/lib/upgradeBuckets';
import { Skeleton } from '../atoms/Skeleton';
import styles from './ActionBuckets.module.css';

const META: Record<Bucket, { title: string; next: string; icon: ReactNode }> = {
  safe: { title: 'Safe to apply', next: 'No breakage found. Download rewrite.yml.', icon: <CircleCheck size={18} /> },
  review: { title: 'Needs review', next: 'May fail on some paths. Check first.', icon: <TriangleAlert size={18} /> },
  breaking: { title: 'Will break', next: 'See why, and where in your code.', icon: <CircleX size={18} /> },
  pending: { title: 'Not analysed', next: 'No verdict yet. Run analysis.', icon: <CircleDashed size={18} /> },
};

/** "What should I do next?" as four clickable cards that filter the upgrade plan below. */
export function ActionBuckets({ counts, active, loading, onSelect }: {
  counts: Record<Bucket, number>;
  active: BucketFilter;
  loading: boolean;
  onSelect: (filter: BucketFilter) => void;
}) {
  return (
    <div className={styles.grid} role="group" aria-label="Upgrades by next step">
      {(Object.keys(META) as Bucket[]).map((b) => (
        <button
          key={b}
          type="button"
          className={clsx(styles.card, styles[b], active === b && styles.active)}
          aria-pressed={active === b}
          onClick={() => onSelect(active === b ? 'all' : b)}
        >
          <span className={styles.icon}>{META[b].icon}</span>
          <span className={styles.text}>
            <span className={styles.top}>
              {loading ? <Skeleton width={32} height={24} /> : <strong>{counts[b]}</strong>}
              <span>{META[b].title}</span>
            </span>
            <small>{META[b].next}</small>
          </span>
        </button>
      ))}
    </div>
  );
}
