import clsx from 'clsx';
import { ArrowDownRight, ArrowRight, ArrowUpLeft, ChevronRight, Columns3, ExternalLink, LayoutDashboard, ListTree, RefreshCw } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import type { TreeNode } from '@/api/decisions';
import { useFetchMissingSnyk, useJarTree } from '@/hooks/decisions';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { VulnCount } from '../molecules/VulnCount';
import { DependencyColumns } from './DependencyColumns';
import { DependencyIcicle } from './DependencyIcicle';
import { artifact, nodeKey, parentPaths, visibleChildren } from './dependencyTree';
import styles from './DependencyTreeView.module.css';

export type TreeLayout = 'map' | 'columns' | 'outline';

const LAYOUTS: { key: TreeLayout; label: string; hint: string; icon: React.ReactNode }[] = [
  { key: 'map', label: 'Map', hint: 'Space-filling: one row per level, box width = Σ vulnerabilities in the branch. Click to zoom.', icon: <LayoutDashboard size={13} /> },
  { key: 'columns', label: 'Columns', hint: 'One column per level, like a file browser. Pick a jar to see what it brings in.', icon: <Columns3 size={13} /> },
  { key: 'outline', label: 'Outline', hint: 'Indented list you expand level by level.', icon: <ListTree size={13} /> },
];

const PATHS_SHOWN = 8;

function walkUnknown(nodes: TreeNode[], out: Map<string, { packageName: string; toVersion: string }>) {
  for (const n of nodes) {
    if (n.vulns.source === 'UNKNOWN' && n.version) out.set(nodeKey(n), { packageName: n.coordinate, toVersion: n.version });
    walkUnknown(n.children, out);
  }
}

function vulnerablePaths(nodes: TreeNode[], prefix: string, out: Set<string>, depth: number, maxDepth: number) {
  for (const n of nodes) {
    const p = `${prefix}/${nodeKey(n)}`;
    if (n.vulnerableBelow > 0 && depth < maxDepth) {
      out.add(p);
      vulnerablePaths(n.children, p, out, depth + 1, maxDepth);
    }
  }
}

function allPaths(nodes: TreeNode[], prefix: string, out: Set<string>) {
  for (const n of nodes) {
    const p = `${prefix}/${nodeKey(n)}`;
    if (n.children.length > 0) {
      out.add(p);
      allPaths(n.children, p, out);
    }
  }
}

/**
 * The dependency tree around one jar version. On top: the jar's roll-up Σ (its own vulnerabilities plus those of every
 * distinct jar it brings in) and the chains that bring it into repositories. Below: what it brings in, as a zoomable
 * map, Miller columns or an outline - all using the full width, no scroll boxes. Every node shows its roll-up Σ.
 */
export function DependencyTreeView({
  coordinate,
  version,
  versions,
  layout,
  onLayout,
  onVersion,
  onPickJar,
}: {
  coordinate: string;
  version: string | null;
  versions: { version: string; label: string }[];
  layout: TreeLayout;
  onLayout: (l: TreeLayout) => void;
  onVersion: (v: string | null) => void;
  onPickJar: (coordinate: string, version: string | null) => void;
}) {
  const tree = useJarTree(coordinate, version);
  const fetchMissing = useFetchMissingSnyk();
  const [onlyVulnerable, setOnlyVulnerable] = useState(true);
  const [open, setOpen] = useState<Set<string>>(new Set());
  const [allChains, setAllChains] = useState(false);
  const t = tree.data;

  useEffect(() => {
    if (!t) return;
    const s = new Set<string>();
    vulnerablePaths(t.children, '', s, 0, 2);
    setOpen(s);
    setAllChains(false);
  }, [t?.coordinate, t?.version]);

  const unknown = useMemo(() => {
    const m = new Map<string, { packageName: string; toVersion: string }>();
    if (t) {
      walkUnknown(t.children, m);
      if (t.vulns.source === 'UNKNOWN' && t.version) m.set('self', { packageName: t.coordinate, toVersion: t.version });
    }
    return [...m.values()];
  }, [t]);
  const chains = useMemo(() => (t ? parentPaths(t.broughtBy) : []), [t]);

  if (tree.isLoading || !t) return <Skeleton height={320} />;
  if (t.source === 'NONE') return <p className={styles.muted}>No repository runs this jar and Snyk reports none of its versions.</p>;

  const rootLabel = `${artifact(coordinate)} ${t.version ?? ''}`;

  const renderOutline = (nodes: TreeNode[], prefix: string, depth: number) => (
    <ul className={clsx(styles.ul, depth > 0 && styles.nested)}>
      {visibleChildren({ children: nodes }, onlyVulnerable).map((n) => {
        const p = `${prefix}/${nodeKey(n)}`;
        const isOpen = open.has(p);
        const has = visibleChildren(n, onlyVulnerable).length > 0;
        return (
          <li key={p}>
            <div className={clsx(styles.node, n.vulns.total > 0 && styles.vuln)}>
              <button
                type="button"
                className={clsx(styles.chev, !has && styles.chevHidden, isOpen && styles.chevOpen)}
                onClick={() => {
                  const next = new Set(open);
                  if (isOpen) next.delete(p);
                  else next.add(p);
                  setOpen(next);
                }}
                aria-label={isOpen ? 'Collapse' : 'Expand'}
              >
                <ChevronRight size={13} />
              </button>
              <button type="button" className={styles.jar} onClick={() => onPickJar(n.coordinate, n.version)} title={`Open ${n.coordinate}`}>
                {artifact(n.coordinate)}
              </button>
              <span className={styles.ver}>{n.version ?? 'managed'}</span>
              <span className={styles.sum} title="Roll-up: own + every distinct jar below (each once)">
                Σ <VulnCount v={n.rollup} />
              </span>
              <span className={styles.muted}>
                own <VulnCount v={n.vulns} compact showSource />
                {n.vulnerableBelow > 0 && ` · below ${n.vulnsBelow} in ${n.vulnerableBelow} jar${n.vulnerableBelow === 1 ? '' : 's'}`}
              </span>
              {n.cycle && <span className={styles.muted}>(cycle)</span>}
              {n.truncated && <span className={styles.muted}>(deeper levels not shown)</span>}
              <span className={styles.repos}>{n.repositories > 0 ? `${n.repositories} repo${n.repositories === 1 ? '' : 's'}` : t.source === 'POM' ? 'from POM' : ''}</span>
            </div>
            {isOpen && has && renderOutline(n.children, p, depth + 1)}
          </li>
        );
      })}
    </ul>
  );

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <label className={styles.picker}>
          Version
          <select value={t.version ?? ''} onChange={(e) => onVersion(e.target.value || null)}>
            {!versions.some((v) => v.version === t.version) && t.version && <option value={t.version}>{t.version}</option>}
            {versions.map((v) => (
              <option key={v.version} value={v.version}>
                {v.label}
              </option>
            ))}
          </select>
        </label>
        <span className={styles.muted}>
          {t.repositories > 0 ? `${t.repositories} repositories · declared directly in ${t.directRepositories}, transitive in ${t.repositories - t.directRepositories}` : 'no repository runs this version yet'}
          {t.source === 'POM' && ' · dependencies read from its POM'}
        </span>
        <a href={`https://security.snyk.io/package/maven/${encodeURIComponent(coordinate)}/${encodeURIComponent(t.version ?? '')}`} target="_blank" rel="noreferrer" className={styles.ext}>
          Snyk <ExternalLink size={11} />
        </a>
        {unknown.length > 0 && (
          <Button size="sm" variant="secondary" icon={<RefreshCw size={13} />} loading={fetchMissing.isPending} onClick={() => fetchMissing.mutate(unknown.slice(0, 60))}>
            Fetch {Math.min(60, unknown.length)} unknown from Snyk
          </Button>
        )}
      </header>

      {/* The roll-up of the selected version: own + everything it brings in. */}
      <div className={styles.rollup}>
        <div className={styles.rollMain}>
          <span className={styles.rollLabel}>
            Σ {rootLabel} including everything it brings in
          </span>
          <span className={styles.rollBig}>
            <VulnCount v={t.rollup} />
          </span>
        </div>
        <div className={styles.rollPart}>
          <span className={styles.rollLabel}>own</span>
          <VulnCount v={t.vulns} showSource />
        </div>
        <span className={styles.plus}>+</span>
        <div className={styles.rollPart}>
          <span className={styles.rollLabel}>
            brought in · {t.vulnerableBelow} vulnerable jar{t.vulnerableBelow === 1 ? '' : 's'}
          </span>
          <VulnCount v={t.below} />
        </div>
        <p className={styles.rollNote}>Each jar version counts once, however many paths bring it in.</p>
      </div>

      {t.advisories.length > 0 && (
        <details className={styles.adv}>
          <summary>
            {t.advisories.length} open Snyk advisories on {rootLabel} itself
          </summary>
          <ul>
            {t.advisories.map((a) => (
              <li key={a.id}>
                <span className={clsx(styles.sev, styles[a.severity.toLowerCase()])}>{a.severity.toLowerCase()}</span>{' '}
                {a.id.startsWith('SNYK-') ? (
                  <a href={`https://security.snyk.io/vuln/${a.id}`} target="_blank" rel="noreferrer">
                    {a.title}
                  </a>
                ) : (
                  a.title
                )}
              </li>
            ))}
          </ul>
        </details>
      )}

      <section className={styles.block}>
        <h4>
          <ArrowUpLeft size={14} /> Brought in by <small className={styles.muted}>- each chain starts at a dependency a repository declares</small>
        </h4>
        {t.directRepositories > 0 && (
          <div className={styles.chain}>
            <span className={styles.direct}>declared directly</span>
            <ArrowRight size={12} className={styles.arrow} />
            <b>{rootLabel}</b>
            <span className={styles.repos}>
              {t.directRepositories} repo{t.directRepositories === 1 ? '' : 's'}
            </span>
          </div>
        )}
        {chains.slice(0, allChains ? undefined : PATHS_SHOWN).map((c, i) => {
          const last = c.hops[c.hops.length - 1];
          return (
            <div key={i} className={styles.chain}>
              {c.truncated && <span className={styles.muted}>…</span>}
              {c.hops.map((h, j) => (
                <span key={j} className={styles.hop}>
                  {j > 0 && <ArrowRight size={12} className={styles.arrow} />}
                  <button type="button" className={clsx(styles.hopJar, h.vulns.total > 0 && styles.hopVuln)} onClick={() => onPickJar(h.coordinate, h.version)} title={`Open ${h.coordinate} ${h.version}`}>
                    {artifact(h.coordinate)} <small>{h.version}</small>
                  </button>
                  {h.vulns.total > 0 && <VulnCount v={h.vulns} compact />}
                </span>
              ))}
              <ArrowRight size={12} className={styles.arrow} />
              <b>{rootLabel}</b>
              <span className={styles.repos}>
                {c.declaredIn > 0 && <span className={styles.direct}>declared in {c.declaredIn}</span>} {last?.repositories ?? 0} repo{last?.repositories === 1 ? '' : 's'}
              </span>
            </div>
          );
        })}
        {chains.length > PATHS_SHOWN && (
          <button type="button" className={styles.linkBtn} onClick={() => setAllChains((v) => !v)}>
            {allChains ? 'Show fewer' : `Show all ${chains.length} chains`}
          </button>
        )}
        {chains.length === 0 && t.directRepositories === 0 && <p className={styles.muted}>Not known - no repository with a resolved dependency tree runs this version.</p>}
      </section>

      <section className={styles.block}>
        <div className={styles.blockHead}>
          <h4>
            <ArrowDownRight size={14} /> Brings in
          </h4>
          <div className={styles.switch} role="tablist" aria-label="Tree layout">
            {LAYOUTS.map((l) => (
              <button key={l.key} type="button" role="tab" aria-selected={layout === l.key} className={clsx(layout === l.key && styles.switchOn)} onClick={() => onLayout(l.key)} title={l.hint}>
                {l.icon} {l.label}
              </button>
            ))}
          </div>
          <div className={styles.tools}>
            <label>
              <input type="checkbox" checked={onlyVulnerable} onChange={(e) => setOnlyVulnerable(e.target.checked)} /> Only branches with vulnerabilities
            </label>
            {layout === 'outline' && (
              <>
                <button
                  type="button"
                  onClick={() => {
                    const s = new Set<string>();
                    allPaths(t.children, '', s);
                    setOpen(s);
                  }}
                >
                  Expand all
                </button>
                <button type="button" onClick={() => setOpen(new Set())}>
                  Collapse all
                </button>
              </>
            )}
          </div>
        </div>
        {t.children.length === 0 ? (
          <p className={styles.muted}>Brings in no other jar.</p>
        ) : layout === 'map' ? (
          <DependencyIcicle key={nodeKey(t)} root={t.children} rootLabel={rootLabel} onlyVulnerable={onlyVulnerable} onOpenJar={onPickJar} />
        ) : layout === 'columns' ? (
          <DependencyColumns key={nodeKey(t)} root={t.children} rootLabel={rootLabel} onlyVulnerable={onlyVulnerable} onOpenJar={onPickJar} />
        ) : (
          renderOutline(t.children, '', 0)
        )}
      </section>

      <p className={styles.legend}>
        Σ = the jar&rsquo;s own vulnerabilities plus those of every distinct jar version below it. Counts come from the uploaded Snyk reports (open issues on that exact version);{' '}
        <b className={styles.cleanTxt}>none</b> = a Snyk-scanned repository runs it with no open issue; <i>unknown</i> = no scanned repository runs it - use “Fetch from Snyk”.
        {t.source === 'POM' && ' No repository runs this version, so its dependencies come from its published POM.'}
      </p>
    </section>
  );
}
