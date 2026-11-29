import clsx from 'clsx';
import { Check, ChevronDown, FolderGit2, Search, X } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import styles from './ProjectPicker.module.css';

export interface PickerProject {
  id: number;
  slug: string;
}

/** Multi-select with type-ahead for ~200 projects. Selected projects drive the "one or more projects" view. */
export function ProjectPicker({ projects, selected, onChange }: { projects: PickerProject[]; selected: number[]; onChange: (ids: number[]) => void }) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const root = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const close = (e: MouseEvent) => !root.current?.contains(e.target as Node) && setOpen(false);
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, []);

  const visible = useMemo(
    () => projects.filter((p) => p.slug.toLowerCase().includes(query.toLowerCase())).slice(0, 200),
    [projects, query],
  );
  const chosen = new Set(selected);
  const toggle = (id: number) => onChange(chosen.has(id) ? selected.filter((x) => x !== id) : [...selected, id]);

  const label =
    selected.length === 0
      ? 'All projects'
      : selected.length === 1
        ? projects.find((p) => p.id === selected[0])?.slug ?? '1 project'
        : `${selected.length} projects`;

  return (
    <div className={styles.picker} ref={root}>
      <button type="button" className={clsx(styles.trigger, selected.length > 0 && styles.active)} onClick={() => setOpen((o) => !o)}>
        <FolderGit2 size={15} />
        <span className={styles.label}>{label}</span>
        {selected.length > 0 ? (
          <X
            size={14}
            className={styles.clear}
            onClick={(e) => {
              e.stopPropagation();
              onChange([]);
            }}
            aria-label="Clear project selection"
          />
        ) : (
          <ChevronDown size={14} />
        )}
      </button>
      {open && (
        <div className={styles.popover}>
          <label className={styles.search}>
            <Search size={14} />
            <input autoFocus placeholder="Find a project…" value={query} onChange={(e) => setQuery(e.target.value)} />
          </label>
          <ul className={styles.list} role="listbox" aria-multiselectable>
            {visible.map((p) => (
              <li key={p.id}>
                <button type="button" className={styles.option} onClick={() => toggle(p.id)} role="option" aria-selected={chosen.has(p.id)}>
                  <span className={clsx(styles.check, chosen.has(p.id) && styles.checked)}>{chosen.has(p.id) && <Check size={11} />}</span>
                  {p.slug}
                </button>
              </li>
            ))}
            {visible.length === 0 && <li className={styles.none}>No match</li>}
          </ul>
        </div>
      )}
    </div>
  );
}
