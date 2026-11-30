import clsx from 'clsx';
import { ChevronDown, Layers, Package, Search, X } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import type { CatalogEntry } from '@/api/decisions';
import { VulnCount } from '../molecules/VulnCount';
import styles from './JarPicker.module.css';

const LIMIT = 250;

export interface FamilySummary {
  name: string;
  jars: number;
  vulnerable: number;
}

/** Families with how many jars and vulnerable jars each has; vulnerable families first. */
export function familiesOf(catalog: CatalogEntry[]): FamilySummary[] {
  const m = new Map<string, FamilySummary>();
  for (const e of catalog) {
    const f = m.get(e.family) ?? { name: e.family, jars: 0, vulnerable: 0 };
    f.jars++;
    if (e.vulns.total > 0) f.vulnerable++;
    m.set(e.family, f);
  }
  return [...m.values()].sort((a, b) => (a.name === 'Other' ? 1 : b.name === 'Other' ? -1 : b.vulnerable - a.vulnerable || a.name.localeCompare(b.name)));
}

const artifact = (c: string) => c.split(':')[1] ?? c;
const group = (c: string) => c.split(':')[0];

/**
 * Two dropdowns: the framework (a family of jars such as Spring Boot, Jackson or Netty) narrows the jar dropdown.
 * The jar dropdown is searchable, lists vulnerable jars first and shows each one's Snyk count and what it brings in.
 */
export function JarPicker({
  catalog,
  family,
  onFamily,
  value,
  onChange,
  vulnerableOnly,
  onVulnerableOnly,
}: {
  catalog: CatalogEntry[];
  family: string;
  onFamily: (f: string) => void;
  value: string | null;
  onChange: (coordinate: string | null) => void;
  vulnerableOnly: boolean;
  onVulnerableOnly: (v: boolean) => void;
}) {
  const families = useMemo(() => familiesOf(catalog), [catalog]);
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState('');
  const [active, setActive] = useState(0);
  const boxRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  const selected = catalog.find((e) => e.coordinate === value);

  const matches = useMemo(() => {
    const needle = q.trim().toLowerCase();
    const list = catalog.filter(
      (e) =>
        (!family || e.family === family) &&
        (!vulnerableOnly || e.vulns.total > 0 || e.brings.total > 0) &&
        (!needle || e.coordinate.toLowerCase().includes(needle)),
    );
    if (family) return list;
    // Grouped by framework (most vulnerable framework first); inside a group the catalog's order: most vulnerable first.
    const order = new Map(families.map((f, i) => [f.name, i]));
    return [...list].sort((a, b) => (order.get(a.family) ?? 999) - (order.get(b.family) ?? 999));
  }, [catalog, families, family, vulnerableOnly, q]);
  const shown = matches.slice(0, LIMIT);

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => !boxRef.current?.contains(e.target as Node) && setOpen(false);
    document.addEventListener('mousedown', close);
    inputRef.current?.focus();
    return () => document.removeEventListener('mousedown', close);
  }, [open]);
  useEffect(() => setActive(0), [q, family, vulnerableOnly]);
  useEffect(() => {
    listRef.current?.querySelector(`[data-i="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  const pick = (c: string) => {
    onChange(c);
    setOpen(false);
    setQ('');
  };
  const onKey = (e: React.KeyboardEvent) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setActive((a) => Math.min(shown.length - 1, a + 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActive((a) => Math.max(0, a - 1));
    } else if (e.key === 'Enter' && shown[active]) {
      e.preventDefault();
      pick(shown[active].coordinate);
    } else if (e.key === 'Escape') {
      setOpen(false);
    }
  };

  return (
    <div className={styles.bar}>
      <label className={styles.field}>
        <span className={styles.label}>
          <Layers size={13} /> Framework / family
        </span>
        <select className={styles.select} value={family} onChange={(e) => onFamily(e.target.value)}>
          <option value="">All frameworks and libraries ({catalog.length} jars)</option>
          {families.map((f) => (
            <option key={f.name} value={f.name}>
              {f.name} · {f.vulnerable > 0 ? `${f.vulnerable} vulnerable of ${f.jars}` : `${f.jars} jars`}
            </option>
          ))}
        </select>
      </label>

      <div className={styles.field} ref={boxRef}>
        <span className={styles.label}>
          <Package size={13} /> Jar
        </span>
        <button type="button" className={clsx(styles.trigger, open && styles.triggerOpen)} onClick={() => setOpen((o) => !o)} aria-haspopup="listbox" aria-expanded={open}>
          {selected ? (
            <span className={styles.sel}>
              <b>{artifact(selected.coordinate)}</b> <small>{group(selected.coordinate)}</small>
            </span>
          ) : value ? (
            <span className={styles.sel}>
              <b>{artifact(value)}</b> <small>{group(value)}</small>
            </span>
          ) : (
            <span className={styles.placeholder}>Pick a jar ({matches.length}{vulnerableOnly ? ' vulnerable' : ''})</span>
          )}
          {value && (
            <span
              role="button"
              tabIndex={0}
              className={styles.clear}
              title="Clear"
              onClick={(e) => {
                e.stopPropagation();
                onChange(null);
              }}
            >
              <X size={13} />
            </span>
          )}
          <ChevronDown size={14} className={styles.caret} />
        </button>
        {open && (
          <div className={styles.pop}>
            <div className={styles.search}>
              <Search size={14} />
              <input ref={inputRef} value={q} onChange={(e) => setQ(e.target.value)} onKeyDown={onKey} placeholder="Type to filter, e.g. jackson-databind, tomcat, netty" aria-label="Filter jars" />
            </div>
            <ul className={styles.list} role="listbox" ref={listRef}>
              {shown.map((e, i) => {
                const header = i === 0 || shown[i - 1]?.family !== e.family ? e.family : null;
                return (
                  <li key={e.coordinate}>
                    {header && !family && <div className={styles.groupHead}>{header}</div>}
                    <button
                      type="button"
                      data-i={i}
                      role="option"
                      aria-selected={e.coordinate === value}
                      className={clsx(styles.opt, i === active && styles.optActive, e.coordinate === value && styles.optSel)}
                      onMouseEnter={() => setActive(i)}
                      onClick={() => pick(e.coordinate)}
                    >
                      <span className={styles.name}>
                        <b>{artifact(e.coordinate)}</b>
                        <small>
                          {group(e.coordinate)} · {e.repositories} repos · {e.directRepositories > 0 ? `direct in ${e.directRepositories}` : 'transitive only'}
                        </small>
                      </span>
                      <span className={styles.meta}>
                        {e.vulns.total > 0 ? <VulnCount v={e.vulns} compact /> : <span className={styles.ok}>no open vulns</span>}
                        {e.brings.total > 0 && (
                          <small className={styles.brings} title={`Brings in ${e.bringsJars} vulnerable jars (Snyk: introduced through this jar)`}>
                            brings {e.brings.total} via {e.bringsJars} jars
                          </small>
                        )}
                      </span>
                    </button>
                  </li>
                );
              })}
              {matches.length > LIMIT && <li className={styles.more}>{matches.length - LIMIT} more - type to narrow down</li>}
              {matches.length === 0 && <li className={styles.more}>No jar matches{vulnerableOnly ? ' (only vulnerable jars are listed)' : ''}.</li>}
            </ul>
          </div>
        )}
      </div>

      <label className={styles.check}>
        <input type="checkbox" checked={vulnerableOnly} onChange={(e) => onVulnerableOnly(e.target.checked)} />
        Only vulnerable jars (or jars that bring vulnerable ones)
      </label>
    </div>
  );
}
