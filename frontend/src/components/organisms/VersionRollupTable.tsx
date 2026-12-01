import clsx from 'clsx';
import { ArrowDown, FileJson, Network, X } from 'lucide-react';
import { useMemo, useState } from 'react';
import { downloadRollupJson, type RollupScope, type RollupVersion, type Vulns } from '@/api/decisions';
import { useRollup } from '@/hooks/decisions';
import { Skeleton } from '../atoms/Skeleton';
import { SeverityHeader, TotalCell, TotalKey } from '../molecules/SeverityStrip';
import { VulnCount, vulnScore } from '../molecules/VulnCount';
import { VersionBreakdown } from './VersionBreakdown';
import styles from './VersionRollupTable.module.css';

const SEV = ['critical', 'high', 'medium', 'low'] as const;
const vkey = (v: string) => v.split(/[.-]/).map((x) => (parseInt(x, 10) || 0).toString().padStart(6, '0')).join('.');

type Sort = 'version' | 'total' | 'repos';
const sortVersions = (list: string[]) => [...list].sort((a, b) => (vkey(a) < vkey(b) ? 1 : -1));

/** A thin stacked bar: the version's Σ by severity, scaled to the largest Σ in the table. */
function Bar({ v, max }: { v: Vulns; max: number }) {
  if (max <= 0) return null;
  return (
    <span className={styles.bar} aria-hidden>
      {SEV.map((s) => (v[s] > 0 ? <span key={s} className={styles[s]} style={{ width: `${(v[s] / max) * 100}%` }} /> : null))}
    </span>
  );
}

/**
 * Every version of a jar - or of a framework, meaning all its jars at that version - with Σ = the vulnerabilities of
 * those jars plus every distinct jar version they bring in, however deep. Expand a version to see each vulnerable jar and
 * its advisories.
 */
export function VersionRollupTable({ scope, title, onPickVersion }: { scope: RollupScope; title: string; onPickVersion?: (version: string) => void }) {
  const rollup = useRollup(scope);
  const [sort, setSort] = useState<Sort>('version');
  const [picked, setPicked] = useState<string[]>([]);
  const [showing, setShowing] = useState<string[] | null>(null);
  const togglePick = (v: string) => setPicked((p) => (p.includes(v) ? p.filter((x) => x !== v) : [...p, v]));
  const [onlyUsed, setOnlyUsed] = useState(false);
  const isFamily = 'family' in scope;

  const rows = useMemo(() => {
    const list = (rollup.data ?? []).filter((r) => !onlyUsed || r.total.total > 0);
    const f: Record<Sort, (r: RollupVersion) => number | string> = {
      version: (r) => vkey(r.version),
      total: (r) => vulnScore(r.total),
      repos: (r) => r.repositories,
    };
    return [...list].sort((a, b) => {
      const x = f[sort](a);
      const y = f[sort](b);
      return x < y ? 1 : x > y ? -1 : 0;
    });
  }, [rollup.data, sort, onlyUsed]);
  const max = Math.max(0, ...rows.map((r) => r.total.total));

  if (rollup.isLoading) return <Skeleton height={200} />;
  if (!rollup.data || rollup.data.length === 0) return <p className={styles.muted}>No version of {title} runs in a repository with a resolved dependency tree.</p>;

  const th = (k: Sort, label: string) => (
    <th>
      <button type="button" className={clsx(styles.sort, sort === k && styles.sorted)} onClick={() => setSort(k)}>
        {label} {sort === k && <ArrowDown size={11} />}
      </button>
    </th>
  );

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <h3>Vulnerabilities per version</h3>
        <label className={styles.check}>
          <input type="checkbox" checked={onlyUsed} onChange={(e) => setOnlyUsed(e.target.checked)} /> Only vulnerable versions
        </label>
      </header>
      <table className={styles.table}>
        <thead>
          <tr>
            {th('version', 'Version')}
            {th('repos', 'Repos')}
            {isFamily && <th>Jars</th>}
            <th title={`Σ = ${isFamily ? 'every jar of the family at that version' : 'the jar'} plus every distinct jar version it brings in`}>
              <button type="button" className={clsx(styles.sort, sort === 'total' && styles.sorted)} onClick={() => setSort('total')}>
                <SeverityHeader withTotal={false} label={<>Vulnerabilities (own + brought in) {sort === 'total' && <ArrowDown size={11} />}</>} />
              </button>
            </th>
            <th className={styles.totalCol}>
              <button type="button" className={clsx(styles.sort, sort === 'total' && styles.sorted)} onClick={() => setSort('total')}>
                <TotalKey />
              </button>
            </th>
            <th className={styles.barCol} />
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.version} className={clsx(styles.row, picked.includes(r.version) && styles.rowOpen)} onClick={() => togglePick(r.version)}>
                <td>
                  <span className={styles.vcell}>
                    <input type="checkbox" className={styles.pick} checked={picked.includes(r.version)} onChange={() => togglePick(r.version)} onClick={(e) => e.stopPropagation()} aria-label={`Select ${r.version}`} />
                    <b>{r.version}</b>
                    {onPickVersion && (
                      <button
                        type="button"
                        className={styles.link}
                        onClick={(e) => {
                          e.stopPropagation();
                          onPickVersion(r.version);
                        }}
                      >
                        tree
                      </button>
                    )}
                  </span>
                </td>
                <td className={styles.num}>{r.repositories}</td>
                {isFamily && <td className={styles.num}>{r.jars}</td>}
                <td>
                  <VulnCount v={r.total} withTotal={false} />
                </td>
                <td className={styles.totalCol}>
                  <TotalCell total={r.total.total} />
                </td>
                <td className={styles.barCol}>
                  <Bar v={r.total} max={max} />
                </td>
              </tr>
          ))}
        </tbody>
      </table>
      {picked.length > 0 && (
        <div className={styles.selBar}>
          <span>
            <b>{picked.length}</b> version{picked.length === 1 ? '' : 's'} selected: {sortVersions(picked).join(', ')}
          </span>
          <button type="button" className={styles.primary} onClick={() => setShowing(sortVersions(picked))}>
            <Network size={14} /> {picked.length > 1 ? 'Compare breakdown' : 'Show breakdown'}
          </button>
          <button type="button" className={styles.secondary} onClick={() => downloadRollupJson(scope, sortVersions(picked))} title="Vulnerability tree of each selected version as a JSON file">
            <FileJson size={14} /> Download JSON
          </button>
          <button type="button" className={styles.ghost} onClick={() => setPicked([])} title="Clear selection">
            <X size={14} />
          </button>
        </div>
      )}
      {showing && <VersionBreakdown scope={scope} title={title} versions={showing} onClose={() => setShowing(null)} />}
    </section>
  );
}
