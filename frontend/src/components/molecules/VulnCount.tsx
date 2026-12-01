import type { Vulns } from '@/api/decisions';
import { SeverityStrip } from './SeverityStrip';
import styles from './VulnCount.module.css';

const SEV = [
  { key: 'critical', label: 'critical' },
  { key: 'high', label: 'high' },
  { key: 'medium', label: 'medium' },
  { key: 'low', label: 'low' },
] as const;

const SOURCE_HINT: Record<Vulns['source'], string> = {
  REPORT: 'From the uploaded Snyk reports',
  CLEAN: 'A Snyk-scanned repository runs this version with no open issue',
  SNYK_DB: "From Snyk's public vulnerability database (security.snyk.io)",
  UNKNOWN: 'No repository scanned by Snyk runs this version, and it was not fetched from Snyk yet',
};

/** Snyk counts as the app-wide C / H / M / L strip; "unknown" when nothing is known. `compact` = the small strip. */
export function VulnCount({ v, compact = false, showSource = false, withTotal = true }: { v: Vulns | null | undefined; compact?: boolean; showSource?: boolean; withTotal?: boolean }) {
  if (!v || v.source === 'UNKNOWN') {
    return (
      <span className={styles.unknown} title={SOURCE_HINT.UNKNOWN}>
        unknown
      </span>
    );
  }
  const title = `${v.total === 0 ? 'No open vulnerability' : SEV.filter((s) => v[s.key] > 0).map((s) => `${v[s.key]} ${s.label}`).join(', ')} - ${SOURCE_HINT[v.source]}`;
  return (
    <span className={styles.counts}>
      <SeverityStrip counts={v} size={compact ? 'sm' : 'md'} title={title} withTotal={withTotal} />
      {showSource && v.source === 'SNYK_DB' && <small className={styles.src}>Snyk DB</small>}
    </span>
  );
}

/** critical first, then high, medium, low - for sorting. */
export const vulnScore = (v: Vulns | null | undefined) => (v ? v.critical * 1_000_000 + v.high * 10_000 + v.medium * 100 + v.low : 0);
