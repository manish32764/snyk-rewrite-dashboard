import clsx from 'clsx';
import { ChevronDown, Layers, Package, Search, X } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { NO_VULNS, type CatalogEntry, type Vulns } from '@/api/decisions';
import { SeverityKey } from '../molecules/SeverityStrip';
import { VulnCount, vulnScore } from '../molecules/VulnCount';
import styles from './JarPicker.module.css';

const JAR_LIMIT = 200;

export interface FamilySummary {
  name: string;
  jars: number;
  vulnerable: number;
  /** Sum of the open vulnerabilities of the family's jars (all versions in use). */
  vulns: Vulns;
}

const add = (a: Vulns, b: Vulns): Vulns => ({
  source: 'REPORT',
  critical: a.critical + b.critical,
  high: a.high + b.high,
  medium: a.medium + b.medium,
  low: a.low + b.low,
  total: a.total + b.total,
});

/** Families with their jars, vulnerable jars and summed vulnerabilities; most vulnerable first, "Other" last. */
export function familiesOf(catalog: CatalogEntry[]): FamilySummary[] {
  const m = new Map<string, FamilySummary>();
  for (const e of catalog) {
    const f = m.get(e.family) ?? { name: e.family, jars: 0, vulnerable: 0, vulns: NO_VULNS };
    f.jars++;
    if (e.vulns.total > 0) f.vulnerable++;
    f.vulns = add(f.vulns, e.vulns);
    m.set(e.family, f);
  }
  return [...m.values()].sort((a, b) => (a.name === 'Other' ? 1 : b.name === 'Other' ? -1 : vulnScore(b.vulns) - vulnScore(a.vulns) || a.name.localeCompare(b.name)));
}

const artifact = (c: string) => c.split(':')[1] ?? c;
const group = (c: string) => c.split(':')[0];

type Item = { kind: 'family'; f: FamilySummary } | { kind: 'jar'; e: CatalogEntry };

/**
 * One searchable dropdown for both frameworks (composite families of jars, tinted) and single jars.
 * Every row shows its C / H / M / L counts.
 */
export function JarPicker({
  catalog,
  family,
  jar,
  onFamily,
  onJar,
  onClear,
  vulnerableOnly,
  onVulnerableOnly,
}: {
  catalog: CatalogEntry[];
  family: string;
  jar: string | null;
  onFamily: (name: string) => void;
  onJar: (coordinate: string) => void;
  onClear: () => void;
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

  const { items, famCount, jarCount } = useMemo(() => {
    const needle = q.trim().toLowerCase();
    const fams = families.filter((f) => f.name !== 'Other' && (!vulnerableOnly || f.vulns.total > 0) && (!needle || f.name.toLowerCase().includes(needle)));
    const jars = catalog.filter(
      (e) =>
        (!vulnerableOnly || e.vulns.total > 0 || e.brings.total > 0) &&
        (!needle || e.coordinate.toLowerCase().includes(needle) || e.family.toLowerCase().includes(needle)),
    );
    const list: Item[] = [...fams.map((f): Item => ({ kind: 'family', f })), ...jars.slice(0, JAR_LIMIT).map((e): Item => ({ kind: 'jar', e }))];
    return { items: list, famCount: fams.length, jarCount: jars.length };
  }, [catalog, families, vulnerableOnly, q]);

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => !boxRef.current?.contains(e.target as Node) && setOpen(false);
    document.addEventListener('mousedown', close);
    inputRef.current?.focus();
    return () => document.removeEventListener('mousedown', close);
  }, [open]);
  useEffect(() => setActive(0), [q, vulnerableOnly]);
  useEffect(() => {
    listRef.current?.querySelector(`[data-i="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  const choose = (it: Item) => {
    if (it.kind === 'family') onFamily(it.f.name);
    else onJar(it.e.coordinate);
    setOpen(false);
    setQ('');
  };
  const onKey = (e: React.KeyboardEvent) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setActive((a) => Math.min(items.length - 1, a + 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActive((a) => Math.max(0, a - 1));
    } else if (e.key === 'Enter' && items[active]) {
      e.preventDefault();
      choose(items[active]);
    } else if (e.key === 'Escape') {
      setOpen(false);
    }
  };

  const header = (label: string) => (
    <div className={styles.groupHead}>
      <span>{label}</span>
      <SeverityKey size="sm" />
    </div>
  );

  return (
    <div className={styles.field} ref={boxRef}>
      <button type="button" className={clsx(styles.trigger, open && styles.triggerOpen)} onClick={() => setOpen((o) => !o)} aria-haspopup="listbox" aria-expanded={open}>
        {jar ? (
          <span className={styles.sel}>
            <Package size={15} className={styles.jarIcon} />
            <b>{artifact(jar)}</b> <small>{group(jar)}</small>
          </span>
        ) : family ? (
          <span className={styles.sel}>
            <span className={styles.famTag}>
              <Layers size={12} /> Family
            </span>
            <b>{family}</b>
          </span>
        ) : (
          <span className={styles.placeholder}>
            <Search size={14} /> Pick a framework family or a jar
          </span>
        )}
        {(jar || family) && (
          <span
            role="button"
            tabIndex={0}
            className={styles.clear}
            title="Clear"
            onClick={(e) => {
              e.stopPropagation();
              onClear();
            }}
          >
            <X size={14} />
          </span>
        )}
        <ChevronDown size={15} className={styles.caret} />
      </button>
      {open && (
        <div className={styles.pop}>
          <div className={styles.search}>
            <Search size={14} />
            <input
              ref={inputRef}
              className={styles.input}
              value={q}
              onChange={(e) => setQ(e.target.value)}
              onKeyDown={onKey}
              placeholder="Search, e.g. Spring Boot, jackson-databind, netty"
              aria-label="Search families and jars"
            />
            <label className={styles.check}>
              <input type="checkbox" checked={vulnerableOnly} onChange={(e) => onVulnerableOnly(e.target.checked)} /> Vulnerable only
            </label>
          </div>
          <ul className={styles.list} role="listbox" ref={listRef}>
            {items.map((it, i) => {
              const head =
                i === 0 && it.kind === 'family'
                  ? header(`Families (${famCount})`)
                  : it.kind === 'jar' && (i === 0 || items[i - 1]?.kind === 'family')
                    ? header(`Jars (${jarCount})`)
                    : null;
              const selected = it.kind === 'family' ? !jar && family === it.f.name : jar === it.e.coordinate;
              return (
                <li key={it.kind === 'family' ? `f:${it.f.name}` : it.e.coordinate}>
                  {head}
                  <button
                    type="button"
                    data-i={i}
                    role="option"
                    aria-selected={selected}
                    className={clsx(styles.opt, it.kind === 'family' && styles.optFamily, i === active && styles.optActive, selected && styles.optSel)}
                    onMouseEnter={() => setActive(i)}
                    onClick={() => choose(it)}
                  >
                    {it.kind === 'family' ? (
                      <>
                        <Layers size={15} className={styles.famIcon} />
                        <span className={styles.name}>
                          <b>{it.f.name}</b>
                          <small>
                            {it.f.jars} jars{it.f.vulnerable > 0 ? ` · ${it.f.vulnerable} vulnerable` : ''}
                          </small>
                        </span>
                        <VulnCount v={it.f.vulns} compact />
                      </>
                    ) : (
                      <>
                        <Package size={15} className={styles.jarIcon} />
                        <span className={styles.name}>
                          <b>{artifact(it.e.coordinate)}</b>
                          <small>
                            {group(it.e.coordinate)} · {it.e.family}
                          </small>
                        </span>
                        <VulnCount v={it.e.vulns} compact />
                      </>
                    )}
                  </button>
                </li>
              );
            })}
            {jarCount > JAR_LIMIT && <li className={styles.more}>{jarCount - JAR_LIMIT} more jars - type to narrow down</li>}
            {items.length === 0 && <li className={styles.more}>Nothing matches{vulnerableOnly ? ' (vulnerable only)' : ''}.</li>}
          </ul>
        </div>
      )}
    </div>
  );
}
