import clsx from 'clsx';
import type { Vulns } from '@/api/decisions';
import styles from './VulnCount.module.css';

const SEV = [
  { key: 'critical', short: 'C', label: 'critical' },
  { key: 'high', short: 'H', label: 'high' },
  { key: 'medium', short: 'M', label: 'medium' },
  { key: 'low', short: 'L', label: 'low' },
] as const;

const SOURCE_HINT: Record<Vulns['source'], string> = {
  REPORT: 'From the uploaded Snyk reports',
  CLEAN: 'A Snyk-scanned repository runs this version with no open issue',
  SNYK_DB: "From Snyk's public vulnerability database (security.snyk.io)",
  UNKNOWN: 'No repository scanned by Snyk runs this version, and it was not fetched from Snyk yet',
};

/** "2 C  5 H  1 M  8" - only the severities present; "clean" or "unknown" otherwise. Colour always sits next to a letter and a number. */
export function VulnCount({ v, compact = false, showSource = false }: { v: Vulns | null | undefined; compact?: boolean; showSource?: boolean }) {
  if (!v || v.source === 'UNKNOWN') {
    return (
      <span className={styles.unknown} title={SOURCE_HINT.UNKNOWN}>
        unknown
      </span>
    );
  }
  if (v.total === 0) {
    return (
      <span className={styles.clean} title={SOURCE_HINT[v.source]}>
        {compact ? '0' : 'none'}
        {showSource && v.source === 'SNYK_DB' && <small className={styles.src}>Snyk DB</small>}
      </span>
    );
  }
  return (
    <span className={styles.counts} title={`${SEV.filter((s) => v[s.key] > 0).map((s) => `${v[s.key]} ${s.label}`).join(', ')} - ${SOURCE_HINT[v.source]}`}>
      {SEV.filter((s) => v[s.key] > 0).map((s) => (
        <span key={s.key} className={clsx(styles.chip, styles[s.key])}>
          {v[s.key]} {s.short}
        </span>
      ))}
      {!compact && <b className={styles.total}>{v.total}</b>}
      {showSource && v.source === 'SNYK_DB' && <small className={styles.src}>Snyk DB</small>}
    </span>
  );
}

/** critical first, then high, medium, low - for sorting. */
export const vulnScore = (v: Vulns | null | undefined) => (v ? v.critical * 1_000_000 + v.high * 10_000 + v.medium * 100 + v.low : 0);
