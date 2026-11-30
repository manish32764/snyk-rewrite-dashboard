import clsx from 'clsx';
import { CheckCircle2, Plus, RefreshCw, X } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { CompareColumn, Vulns } from '@/api/decisions';
import { useFetchMissingSnyk, useJarCompare } from '@/hooks/decisions';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { VulnCount } from '../molecules/VulnCount';
import styles from './VersionCompare.module.css';

const artifact = (c: string) => c.split(':')[1] ?? c;
const majorOf = (v: string) => v.split(/[.-]/)[0] ?? v;
const sum = (a: Vulns, b: Vulns): Vulns => ({
  source: 'REPORT',
  critical: a.critical + b.critical,
  high: a.high + b.high,
  medium: a.medium + b.medium,
  low: a.low + b.low,
  total: a.total + b.total,
});
const weight = (v: Vulns) => v.critical * 1e6 + v.high * 1e4 + v.medium * 100 + v.low;

/** Which column to pick and why: fewest critical/high including what it brings in, then Snyk's advice, then the smallest jump. */
function suggest(cols: CompareColumn[], current: string | null) {
  const known = cols.filter((c) => c.own.source !== 'UNKNOWN');
  if (known.length < 2) return null;
  const ranked = [...known].sort(
    (a, b) =>
      weight(sum(a.own, a.transitiveTotal)) - weight(sum(b.own, b.transitiveTotal)) ||
      b.recommendedFor - a.recommendedFor ||
      Number(current != null && majorOf(a.version) !== majorOf(current)) - Number(current != null && majorOf(b.version) !== majorOf(current)) ||
      b.repositories - a.repositories,
  );
  const best = ranked[0];
  if (!best) return null;
  const t = sum(best.own, best.transitiveTotal);
  const reasons = [
    t.total === 0 ? 'no known vulnerabilities, including the jars it brings in' : `the fewest critical/high vulnerabilities including the jars it brings in (${t.critical} critical, ${t.high} high, ${t.total} in all)`,
  ];
  if (best.recommendedFor > 0) reasons.push(`Snyk recommends it in ${best.recommendedFor} repositories`);
  if (best.repositories > 0) reasons.push(`already runs in ${best.repositories} repositories`);
  if (current && majorOf(best.version) !== majorOf(current)) reasons.push(`note: a major upgrade from ${current} (${majorOf(current)}.x → ${majorOf(best.version)}.x) - check the compatibility analysis`);
  else if (current) reasons.push(`same major line as ${current}`);
  const caveats: string[] = [];
  if (best.unknownTransitive > 0) caveats.push(`${best.unknownTransitive} of the jars it brings in are not known yet - fetch them from Snyk to be sure`);
  if (best.source === 'POM') caveats.push('no repository runs it yet; its dependencies come from its published POM, which a Spring Boot BOM may override');
  return { version: best.version, reasons, caveats };
}

/**
 * Two to six versions side by side: own Snyk vulnerabilities, the jars each one brings in and theirs, and the
 * transitive jars whose version changes between them. Ends with a suggested pick and the reasons for it.
 */
export function VersionCompare({
  coordinate,
  selected,
  onChange,
  options,
  current,
}: {
  coordinate: string;
  selected: string[];
  onChange: (versions: string[]) => void;
  options: { version: string; label: string }[];
  current: string | null;
}) {
  const cmp = useJarCompare(coordinate, selected);
  const fetchMissing = useFetchMissingSnyk();
  const [onlyDiff, setOnlyDiff] = useState(true);
  const [onlyVuln, setOnlyVuln] = useState(false);
  const cols = useMemo(() => {
    const byV = new Map((cmp.data ?? []).map((c) => [c.version, c]));
    return selected.map((v) => byV.get(v)).filter((c): c is CompareColumn => !!c);
  }, [cmp.data, selected]);
  const pick = useMemo(() => suggest(cols, current), [cols, current]);

  // Rows of the transitive diff: one per jar coordinate, a cell per column.
  const rows = useMemo(() => {
    const coords = new Map<string, number>();
    cols.forEach((c) => c.transitive.forEach((d) => coords.set(d.coordinate, Math.min(coords.get(d.coordinate) ?? 99, d.depth))));
    return [...coords.entries()]
      .map(([coordinate, depth]) => ({ coordinate, depth, cells: cols.map((c) => c.transitive.find((d) => d.coordinate === coordinate) ?? null) }))
      .filter((r) => !onlyDiff || new Set(r.cells.map((c) => (c ? c.version : '-'))).size > 1)
      .filter((r) => !onlyVuln || r.cells.some((c) => c && c.vulns.total > 0))
      .sort((a, b) => Math.max(...b.cells.map((c) => c?.vulns.total ?? 0)) - Math.max(...a.cells.map((c) => c?.vulns.total ?? 0)) || a.depth - b.depth || a.coordinate.localeCompare(b.coordinate));
  }, [cols, onlyDiff, onlyVuln]);

  const unknown = useMemo(() => {
    const m = new Map<string, { packageName: string; toVersion: string }>();
    cols.forEach((c) => {
      if (c.own.source === 'UNKNOWN') m.set(`${coordinate}@${c.version}`, { packageName: coordinate, toVersion: c.version });
      c.transitive.forEach((d) => d.vulns.source === 'UNKNOWN' && d.version && m.set(`${d.coordinate}@${d.version}`, { packageName: d.coordinate, toVersion: d.version }));
    });
    return [...m.values()];
  }, [cols, coordinate]);

  const addable = options.filter((o) => !selected.includes(o.version));
  const best = (f: (c: CompareColumn) => number) => {
    const vals = cols.map(f);
    const min = Math.min(...vals);
    return (c: CompareColumn) => cols.length > 1 && f(c) === min && vals.some((v) => v !== min);
  };
  const bestOwn = best((c) => (c.own.source === 'UNKNOWN' ? Infinity : weight(c.own)));
  // A column with unknown brought-in jars cannot win: "none known" is not "none".
  const bestTrans = best((c) => (c.unknownTransitive > 0 ? Infinity : weight(c.transitiveTotal)));
  const bestAll = best((c) => (c.own.source === 'UNKNOWN' ? Infinity : weight(sum(c.own, c.transitiveTotal))));

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <div className={styles.chips}>
          {selected.map((v) => (
            <span key={v} className={clsx(styles.chip, pick?.version === v && styles.chipBest)}>
              {v}
              <button type="button" onClick={() => onChange(selected.filter((x) => x !== v))} aria-label={`Remove ${v}`}>
                <X size={12} />
              </button>
            </span>
          ))}
          {selected.length < 6 && addable.length > 0 && (
            <label className={styles.add}>
              <Plus size={13} />
              <select value="" onChange={(e) => e.target.value && onChange([...selected, e.target.value])}>
                <option value="">Add a version…</option>
                {addable.map((o) => (
                  <option key={o.version} value={o.version}>
                    {o.label}
                  </option>
                ))}
              </select>
            </label>
          )}
        </div>
        {unknown.length > 0 && (
          <Button size="sm" variant="secondary" icon={<RefreshCw size={13} />} loading={fetchMissing.isPending} onClick={() => fetchMissing.mutate(unknown.slice(0, 60))}>
            Fetch {Math.min(60, unknown.length)} unknown versions from Snyk
          </Button>
        )}
      </header>

      {selected.length === 0 ? (
        <p className={styles.muted}>Pick versions to compare - click bars in the chart above or use “Add a version”.</p>
      ) : cmp.isLoading ? (
        <Skeleton height={220} />
      ) : (
        <>
          {pick && (
            <div className={styles.pick}>
              <CheckCircle2 size={18} />
              <div>
                <b>
                  Suggested: {artifact(coordinate)} {pick.version}
                </b>{' '}
                - {pick.reasons.join('; ')}.
                {pick.caveats.length > 0 && <div className={styles.caveat}>Before deciding: {pick.caveats.join('; ')}.</div>}
              </div>
            </div>
          )}

          <div className={styles.scroll}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th />
                  {cols.map((c) => (
                    <th key={c.version} className={clsx(pick?.version === c.version && styles.bestCol)}>
                      {c.version}
                      {c.version === current && <small className={styles.tag}>most used</small>}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                <tr>
                  <th>Runs in</th>
                  {cols.map((c) => (
                    <td key={c.version}>{c.repositories > 0 ? `${c.repositories} repositories` : <span className={styles.muted}>no repository yet</span>}</td>
                  ))}
                </tr>
                <tr>
                  <th>Snyk recommends it</th>
                  {cols.map((c) => (
                    <td key={c.version}>{c.recommendedFor > 0 ? <b className={styles.rec}>★ in {c.recommendedFor} repositories</b> : <span className={styles.muted}>—</span>}</td>
                  ))}
                </tr>
                <tr>
                  <th>Own vulnerabilities</th>
                  {cols.map((c) => (
                    <td key={c.version} className={clsx(bestOwn(c) && styles.win)}>
                      <VulnCount v={c.own} showSource />
                    </td>
                  ))}
                </tr>
                <tr>
                  <th>Jars it brings in</th>
                  {cols.map((c) => (
                    <td key={c.version}>
                      {c.transitive.length} jars
                      {c.vulnerableTransitive > 0 && <span className={styles.bad}> · {c.vulnerableTransitive} vulnerable</span>}
                      {c.unknownTransitive > 0 && <span className={styles.muted}> · {c.unknownTransitive} unknown</span>}
                      {c.source === 'POM' && <span className={styles.muted}> (from POM)</span>}
                    </td>
                  ))}
                </tr>
                <tr>
                  <th>Their vulnerabilities</th>
                  {cols.map((c) => (
                    <td key={c.version} className={clsx(bestTrans(c) && styles.win)}>
                      {c.transitiveTotal.total > 0 ? <VulnCount v={c.transitiveTotal} /> : c.unknownTransitive > 0 ? <span className={styles.muted}>none known ({c.unknownTransitive} unknown)</span> : <span className={styles.clean}>none</span>}
                    </td>
                  ))}
                </tr>
                <tr className={styles.totalRow}>
                  <th>Total</th>
                  {cols.map((c) => (
                    <td key={c.version} className={clsx(bestAll(c) && styles.win)}>
                      {c.own.source === 'UNKNOWN' ? <span className={styles.muted}>own unknown</span> : <VulnCount v={sum(c.own, c.transitiveTotal)} />}
                    </td>
                  ))}
                </tr>
                {cols.some((c) => c.advisories.length > 0) && (
                  <tr>
                    <th>Advisories (Snyk reports)</th>
                    {cols.map((c) => {
                      const others = new Set(cols.filter((o) => o !== c).flatMap((o) => o.advisories.map((a) => a.id)));
                      return (
                        <td key={c.version}>
                          <ul className={styles.advs}>
                            {c.advisories.slice(0, 8).map((a) => (
                              <li key={a.id} className={clsx(!others.has(a.id) && styles.only)} title={others.has(a.id) ? 'Also in another compared version' : 'Only in this version'}>
                                <span className={clsx(styles.sev, styles[a.severity.toLowerCase()])}>{a.severity[0]}</span> {a.title}
                              </li>
                            ))}
                            {c.advisories.length > 8 && <li className={styles.muted}>+{c.advisories.length - 8} more</li>}
                          </ul>
                        </td>
                      );
                    })}
                  </tr>
                )}
              </tbody>
            </table>
          </div>

          <div className={styles.diffHead}>
            <h4>Jars they bring in</h4>
            <label>
              <input type="checkbox" checked={onlyDiff} onChange={(e) => setOnlyDiff(e.target.checked)} /> Only jars whose version differs
            </label>
            <label>
              <input type="checkbox" checked={onlyVuln} onChange={(e) => setOnlyVuln(e.target.checked)} /> Only vulnerable
            </label>
          </div>
          <div className={styles.scroll}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th>Jar</th>
                  {cols.map((c) => (
                    <th key={c.version}>{c.version}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => (
                  <tr key={r.coordinate}>
                    <th>
                      {artifact(r.coordinate)} <small className={styles.muted}>{r.depth === 1 ? 'direct' : `level ${r.depth}`}</small>
                    </th>
                    {r.cells.map((d, i) => (
                      <td key={i}>
                        {d ? (
                          <span className={styles.cell}>
                            <span className={styles.ver}>{d.version ?? 'managed'}</span> <VulnCount v={d.vulns} compact />
                          </span>
                        ) : (
                          <span className={styles.muted}>not brought in</span>
                        )}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
            {rows.length === 0 && <p className={styles.empty}>{onlyDiff ? 'They bring in the same jars at the same versions.' : 'They bring in no other jar.'}</p>}
          </div>
        </>
      )}
    </section>
  );
}
