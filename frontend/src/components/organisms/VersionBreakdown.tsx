import clsx from 'clsx';
import { useMemo, useState } from 'react';
import { FileJson } from 'lucide-react';
import { downloadRollupJson, type RollupScope, type Vulns } from '@/api/decisions';
import { useRollupBreakdowns } from '@/hooks/decisions';
import { Skeleton } from '../atoms/Skeleton';
import { FullscreenDialog } from '../molecules/FullscreenDialog';
import { SeverityKey, TotalCell } from '../molecules/SeverityStrip';
import { VulnCount } from '../molecules/VulnCount';
import { BreakdownChart, VIEWS, type BreakdownView } from './BreakdownChart';
import { mergeTrees, pathKeys, walk, type UNode } from './breakdownTree';
import styles from './VersionBreakdown.module.css';


function Delta({ a, b }: { a: Vulns | null; b: Vulns | null }) {
  const d = (b?.total ?? 0) - (a?.total ?? 0);
  if (d === 0) return <span className={styles.d0}>=</span>;
  return <span className={d > 0 ? styles.dUp : styles.dDown}>{d > 0 ? `+${d}` : d}</span>;
}

function Count({ v, split }: { v: Vulns | null; split: boolean }) {
  if (!v) return <span className={styles.absent}>–</span>;
  return split ? <VulnCount v={v} compact /> : <TotalCell total={v.total} size="sm" />;
}

/**
 * Full-screen tree of where one or more versions' vulnerabilities come from: root = the version, level 1 = the
 * family's jars (or the jar itself), level 2 = what each brings in (families or jars), level 3 = jars of those families.
 * Every node shows its subtotal (own + everything below). Compared versions share one layout keyed on jar names, so the
 * same jar sits in the same place in every tree; clicking a node lights up its path in all of them.
 */
export function VersionBreakdown({ scope, title, versions, onClose }: { scope: RollupScope; title: string; versions: string[]; onClose: () => void }) {
  const results = useRollupBreakdowns(scope, versions);
  const loading = results.some((r) => r.isLoading);
  const trees = results.map((r) => r.data);
  const root = useMemo(() => mergeTrees(trees, title), [results.map((r) => r.dataUpdatedAt).join(), title]);
  const [chosen, setChosen] = useState<BreakdownView | null>(null);
  const [split, setSplit] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);

  const nodes = useMemo(() => walk(root), [root]);
  const view: BreakdownView = chosen ?? 'tree-lr';
  const scaleMax = Math.max(1, ...root.per.map((v) => v?.total ?? 0));
  const selNode = nodes.find((u) => u.key === selected);
  const path = pathKeys(selNode);

  // every jar / family by name, summed over the places it appears, per version
  const byName = useMemo(() => {
    const m = new Map<string, { name: string; kind: UNode['kind']; per: (Vulns | null)[]; first: UNode }>();
    for (const u of nodes) {
      if (u.kind !== 'JAR' && u.kind !== 'FAMILY') continue;
      const k = `${u.kind}:${u.name}`;
      const e = m.get(k) ?? { name: u.name, kind: u.kind, per: versions.map(() => null), first: u };
      u.per.forEach((v, i) => {
        if (!v) return;
        const cur = e.per[i];
        e.per[i] = cur
          ? { source: 'REPORT', critical: cur.critical + v.critical, high: cur.high + v.high, medium: cur.medium + v.medium, low: cur.low + v.low, total: cur.total + v.total }
          : v;
      });
      m.set(k, e);
    }
    const list = [...m.values()];
    const tot = (e: (typeof list)[number], i: number) => e.per[i]?.total ?? 0;
    const last = versions.length - 1;
    return list.sort((a, b) =>
      versions.length > 1
        ? Math.abs(tot(b, last) - tot(b, 0)) - Math.abs(tot(a, last) - tot(a, 0)) || Math.max(...b.per.map((v) => v?.total ?? 0)) - Math.max(...a.per.map((v) => v?.total ?? 0))
        : tot(b, 0) - tot(a, 0),
    );
  }, [nodes, versions]);

  const pick = (key: string | null) => setSelected(key === null || key === selected ? null : key);

  return (
    <FullscreenDialog
      title={
        <span className={styles.title}>
          {title} <small>dependency tree of vulnerabilities{versions.length > 1 ? ` - ${versions.join(' vs ')}` : ` - ${versions[0]}`}</small>
        </span>
      }
      toolbar={
        <span className={styles.tools}>
          <label className={styles.split}>
            <input type="checkbox" checked={split} onChange={(e) => setSplit(e.target.checked)} /> Split by
            <SeverityKey size="sm" withTotal={false} />
          </label>
          <button type="button" className={styles.lvl} style={{ borderRadius: 'var(--radius-sm)' }} onClick={() => downloadRollupJson(scope, versions)} title="Download each tree as JSON">
            <FileJson size={13} style={{ verticalAlign: '-2px' }} /> JSON
          </button>
          <span className={styles.levels}>
            {VIEWS.map((o) => (
              <button key={o.key} type="button" className={clsx(styles.lvl, view === o.key && styles.lvlOn)} onClick={() => setChosen(o.key)}>
                {o.label}
              </button>
            ))}
          </span>
        </span>
      }
      onClose={onClose}
    >
      {loading ? (
        <Skeleton height={400} />
      ) : (
        <div className={styles.layout} onClick={() => setSelected(null)}>
          <div className={styles.trees} style={{ gridTemplateColumns: `repeat(${versions.length}, minmax(0, 1fr))` }}>
            {versions.map((v, i) => (
              <section key={v} className={styles.treeCol}>
                <header className={styles.colHead}>
                  <h3>{v}</h3>
                  <Count v={root.per[i] ?? null} split={split} />
                </header>
                <div className={clsx(styles.canvas, view.startsWith('tree') && styles.canvasScroll)} onClick={(e) => e.stopPropagation()}>
                  <BreakdownChart root={root} vi={i} version={v} view={view} scaleMax={scaleMax} path={path} onSelect={pick} split={split} />
                </div>
              </section>
            ))}
          </div>

          <aside className={styles.side} onClick={(e) => e.stopPropagation()}>
            <h4>
              Jars by name <small>{versions.length > 1 ? 'biggest change first' : 'most first'}</small>
            </h4>
            <div className={styles.cmpScroll}>
              <table className={styles.cmp}>
                <thead>
                  <tr>
                    <th />
                    {versions.map((v) => (
                      <th key={v}>{v}</th>
                    ))}
                    {versions.length > 1 && <th>Δ</th>}
                  </tr>
                </thead>
                <tbody>
                  {byName.map((e) => (
                    <tr key={`${e.kind}:${e.name}`} className={clsx(styles.cmpRow, selNode && selNode.name === e.name && styles.cmpOn)} onClick={() => setSelected(e.first.key)}>
                      <td className={styles.cmpName} data-kind={e.kind}>
                        {e.name}
                      </td>
                      {e.per.map((v, i) => (
                        <td key={i}>
                          <Count v={v} split={split} />
                        </td>
                      ))}
                      {versions.length > 1 && (
                        <td>
                          <Delta a={e.per[0] ?? null} b={e.per[versions.length - 1] ?? null} />
                        </td>
                      )}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </aside>
        </div>
      )}
    </FullscreenDialog>
  );
}
