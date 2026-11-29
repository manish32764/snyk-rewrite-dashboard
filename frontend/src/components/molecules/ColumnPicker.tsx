import { Columns3 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import styles from './ColumnPicker.module.css';

export interface PickableColumn {
  key: string;
  label: string;
  /** Always shown (e.g. the name column). */
  locked?: boolean;
}

/** "Columns" button with a checklist: show only what matters for the task at hand. */
export function ColumnPicker({ columns, visible, onChange }: {
  columns: PickableColumn[];
  visible: Set<string>;
  onChange: (next: Set<string>) => void;
}) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => !ref.current?.contains(e.target as Node) && setOpen(false);
    window.addEventListener('mousedown', close);
    return () => window.removeEventListener('mousedown', close);
  }, [open]);

  const toggle = (key: string) => {
    const next = new Set(visible);
    if (next.has(key)) next.delete(key);
    else next.add(key);
    onChange(next);
  };

  return (
    <div className={styles.picker} ref={ref}>
      <button type="button" className={styles.button} onClick={() => setOpen((o) => !o)} aria-expanded={open} title="Choose columns">
        <Columns3 size={14} /> Columns
      </button>
      {open && (
        <div className={styles.menu} role="menu">
          {columns.map((c) => (
            <label key={c.key} className={styles.item}>
              <input type="checkbox" checked={c.locked || visible.has(c.key)} disabled={c.locked} onChange={() => toggle(c.key)} />
              {c.label}
            </label>
          ))}
        </div>
      )}
    </div>
  );
}
