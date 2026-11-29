import { useState } from 'react';
import type { SeverityCounts } from '@/api/types';
import { formatNumber, formatPercent } from '@/lib/format';
import { SEVERITIES, severityColor, severityKey, severityLabel, totalOf } from '@/lib/severity';
import styles from './SeverityBreakdown.module.css';

/**
 * Part-to-whole of open issues: one 100% bar with 2px surface gaps between segments, plus a labelled legend
 * row giving count and share for each severity (identity is never colour-only).
 */
export function SeverityBreakdown({ counts }: { counts: SeverityCounts }) {
  const total = totalOf(counts);
  const [hover, setHover] = useState<string | null>(null);
  return (
    <div>
      <div className={styles.bar} role="img" aria-label="Share of open issues by severity">
        {SEVERITIES.map((s) => {
          const n = counts[severityKey[s]];
          if (!total || !n) return null;
          return (
            <span
              key={s}
              className={styles.segment}
              style={{ flexGrow: n, background: severityColor[s], opacity: hover && hover !== s ? 0.45 : 1 }}
              onMouseEnter={() => setHover(s)}
              onMouseLeave={() => setHover(null)}
              title={`${severityLabel[s]}: ${formatNumber(n)} (${formatPercent(n / total)})`}
            />
          );
        })}
        {!total && <span className={styles.emptyBar} />}
      </div>
      <dl className={styles.legend}>
        {SEVERITIES.map((s) => {
          const n = counts[severityKey[s]];
          return (
            <div key={s} className={styles.item} onMouseEnter={() => setHover(s)} onMouseLeave={() => setHover(null)}>
              <dt>
                <span className={styles.swatch} style={{ background: severityColor[s] }} />
                {severityLabel[s]}
              </dt>
              <dd>
                <strong>{formatNumber(n)}</strong>
                <span>{total ? formatPercent(n / total) : '0%'}</span>
              </dd>
            </div>
          );
        })}
      </dl>
    </div>
  );
}
