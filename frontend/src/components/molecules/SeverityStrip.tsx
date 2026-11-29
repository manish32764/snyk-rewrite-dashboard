import clsx from 'clsx';
import type { ReactNode } from 'react';
import type { SeverityCounts } from '@/api/types';
import { formatCompact } from '@/lib/format';
import { SEVERITIES, severityKey, severityLabel } from '@/lib/severity';
import styles from './SeverityStrip.module.css';

/**
 * Critical / High / Medium / Low as four colour-filled numbers in a fixed order. The column header
 * ({@link SeverityHeader}) carries the colour key once, so rows stay clean; every cell keeps a tooltip.
 */
export function SeverityStrip({ counts }: { counts: SeverityCounts; compact?: boolean }) {
  return (
    <span className={styles.strip}>
      {SEVERITIES.map((s) => {
        const n = counts[severityKey[s]];
        return (
          <span key={s} className={clsx(styles.cell, styles[s.toLowerCase()], n === 0 && styles.zero)} title={`${n} ${severityLabel[s]}`}>
            {formatCompact(n)}
          </span>
        );
      })}
    </span>
  );
}

/** Column header for a {@link SeverityStrip} column: the label plus a colour key aligned over the cells. */
export function SeverityHeader({ label }: { label: ReactNode }) {
  return (
    <span className={styles.header}>
      <span>{label}</span>
      <span className={styles.strip} aria-hidden>
        {SEVERITIES.map((s) => (
          <span key={s} className={clsx(styles.key, styles[s.toLowerCase()])} title={severityLabel[s]}>
            {s[0]}
          </span>
        ))}
      </span>
    </span>
  );
}
