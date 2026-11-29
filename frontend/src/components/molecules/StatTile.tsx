import type { ReactNode } from 'react';
import { Skeleton } from '../atoms/Skeleton';
import styles from './StatTile.module.css';

/** Headline number: one figure, one label, one line of context. */
export function StatTile({ label, value, hint, icon, loading }: { label: string; value: ReactNode; hint?: ReactNode; icon?: ReactNode; loading?: boolean }) {
  return (
    <div className={styles.tile}>
      <div className={styles.top}>
        <span className={styles.label}>{label}</span>
        {icon && <span className={styles.icon}>{icon}</span>}
      </div>
      <div className={styles.value}>{loading ? <Skeleton width={90} height={30} /> : value}</div>
      {hint && <div className={styles.hint}>{hint}</div>}
    </div>
  );
}
