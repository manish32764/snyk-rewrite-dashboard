import clsx from 'clsx';
import { Check, Circle, CircleDot, SkipForward } from 'lucide-react';
import type { ItemStatus } from '@/api/types';
import styles from './StatusSwitch.module.css';

const OPTIONS: { value: ItemStatus; label: string; icon: React.ReactNode }[] = [
  { value: 'PLANNED', label: 'Planned', icon: <Circle size={13} /> },
  { value: 'IN_PROGRESS', label: 'Doing', icon: <CircleDot size={13} /> },
  { value: 'DONE', label: 'Done', icon: <Check size={13} /> },
  { value: 'SKIPPED', label: 'Skip', icon: <SkipForward size={13} /> },
];

/** Compact segmented control for an item's status; read-only plans show the status only. */
export function StatusSwitch({ value, onChange, disabled }: { value: ItemStatus; onChange: (s: ItemStatus) => void; disabled?: boolean }) {
  return (
    <span className={styles.switch} role="radiogroup" aria-label="Item status" onClick={(e) => e.stopPropagation()}>
      {OPTIONS.map((o) => (
        <button
          key={o.value}
          type="button"
          role="radio"
          aria-checked={value === o.value}
          disabled={disabled}
          className={clsx(styles.option, styles[o.value], value === o.value && styles.on)}
          onClick={() => value !== o.value && onChange(o.value)}
          title={o.label}
        >
          {o.icon}
          <span>{o.label}</span>
        </button>
      ))}
    </span>
  );
}
