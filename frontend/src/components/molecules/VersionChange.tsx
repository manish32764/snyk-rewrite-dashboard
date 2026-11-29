import { ArrowRight } from 'lucide-react';
import styles from './VersionChange.module.css';

/** "6.0.1 → 6.1.1" chips; a major jump is called out in words, not just colour. */
export function VersionChange({ from, to, major }: { from: string; to: string | null; major?: boolean }) {
  return (
    <span className={styles.change}>
      <code className={styles.chip}>{from}</code>
      <ArrowRight size={14} className={styles.arrow} aria-label="to" />
      {to ? (
        <code className={major ? `${styles.chip} ${styles.major}` : styles.chip}>{to}</code>
      ) : (
        <span className={styles.none}>no fix</span>
      )}
      {major && to && <span className={styles.majorLabel}>major</span>}
    </span>
  );
}
