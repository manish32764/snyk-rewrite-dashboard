import clsx from 'clsx';
import type { ReactNode } from 'react';
import type { SeverityCounts } from '@/api/types';
import { formatCompact } from '@/lib/format';
import { SEVERITIES, severityKey, severityLabel } from '@/lib/severity';
import styles from './SeverityStrip.module.css';

export type StripSize = 'md' | 'sm';

/**
 * Critical / High / Medium / Low as four colour-filled numbers in a fixed order, then their total (Σ) - the one way the app shows
 * vulnerability counts. The column header ({@link SeverityHeader}) carries the colour key once, so rows stay clean;
 * every cell keeps a tooltip.
 */
export function SeverityStrip({ counts, size = 'md', title, withTotal = true }: { counts: SeverityCounts; compact?: boolean; size?: StripSize; title?: string; withTotal?: boolean }) {
  const total = counts.critical + counts.high + counts.medium + counts.low;
  return (
    <span className={clsx(styles.strip, size === 'sm' && styles.sm)} title={title}>
      {SEVERITIES.map((s) => {
        const n = counts[severityKey[s]];
        return (
          <span key={s} className={clsx(styles.cell, styles[s.toLowerCase()], n === 0 && styles.zero)} title={title ? undefined : `${n} ${severityLabel[s]}`}>
            {formatCompact(n)}
          </span>
        );
      })}
      {withTotal && <TotalCell total={total} size={size} bare />}
    </span>
  );
}

/** The total (Σ) of a strip - also usable as its own table column. */
export function TotalCell({ total, size = 'md', bare = false }: { total: number; size?: StripSize; bare?: boolean }) {
  const cell = (
    <span className={clsx(styles.cell, styles.sum, total === 0 && styles.zero)} title={`${total} in total`}>
      {formatCompact(total)}
    </span>
  );
  return bare ? cell : <span className={clsx(styles.strip, size === 'sm' && styles.sm)}>{cell}</span>;
}

/** Header for a {@link TotalCell} column. */
export function TotalKey({ label = 'Total', size = 'md' }: { label?: ReactNode; size?: StripSize }) {
  return (
    <span className={styles.header}>
      <span>{label}</span>
      <span className={clsx(styles.strip, size === 'sm' && styles.sm)} aria-hidden>
        <span className={clsx(styles.key, styles.sumKey)}>Σ</span>
      </span>
    </span>
  );
}

/** Column header for a {@link SeverityStrip} column: the label plus a colour key aligned over the cells. */
export function SeverityHeader({ label, size = 'md', withTotal = true }: { label: ReactNode; size?: StripSize; withTotal?: boolean }) {
  return (
    <span className={styles.header}>
      <span>{label}</span>
      <SeverityKey size={size} withTotal={withTotal} />
    </span>
  );
}

/** Just the C H M L colour key, same widths as the cells. */
export function SeverityKey({ size = 'md', withTotal = true }: { size?: StripSize; withTotal?: boolean }) {
  return (
    <span className={clsx(styles.strip, size === 'sm' && styles.sm)} aria-hidden>
      {SEVERITIES.map((s) => (
        <span key={s} className={clsx(styles.key, styles[s.toLowerCase()])} title={severityLabel[s]}>
          {s[0]}
        </span>
      ))}
      {withTotal && (
        <span className={clsx(styles.key, styles.sumKey)} title="Total">
          Σ
        </span>
      )}
    </span>
  );
}
