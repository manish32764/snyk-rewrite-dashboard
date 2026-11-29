import styles from './ProgressBar.module.css';

/** Thin meter for ratios (e.g. resolution rate). The numeric value is always rendered next to it by the caller. */
export function ProgressBar({ value, label }: { value: number; label: string }) {
  const pct = Math.max(0, Math.min(1, value)) * 100;
  return (
    <span className={styles.track} role="meter" aria-label={label} aria-valuenow={Math.round(pct)} aria-valuemin={0} aria-valuemax={100}>
      <span className={styles.fill} style={{ width: `${pct}%` }} />
    </span>
  );
}
