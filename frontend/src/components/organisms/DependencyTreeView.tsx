import clsx from 'clsx';
import { ArrowDownRight, ArrowUpLeft, ChevronRight, ExternalLink, RefreshCw } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import type { JarTree, ParentNode, TreeNode } from '@/api/decisions';
import { useFetchMissingSnyk, useJarTree } from '@/hooks/decisions';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { VulnCount } from '../molecules/VulnCount';
import styles from './DependencyTreeView.module.css';

const artifact = (c: string) => c.split(':')[1] ?? c;

function walkUnknown(nodes: TreeNode[], out: Map<string, { packageName: string; toVersion: string }>) {
  for (const n of nodes) {
    if (n.vulns.source === 'UNKNOWN' && n.version) out.set(`${n.coordinate}@${n.version}`, { packageName: n.coordinate, toVersion: n.version });
    walkUnknown(n.children, out);
  }
}

/** Paths of every node with something vulnerable at or below it (for "expand vulnerable"). */
function vulnerablePaths(nodes: TreeNode[], prefix: string, out: Set<string>, depth: number, maxDepth: number) {
  for (const n of nodes) {
    const p = `${prefix}/${n.coordinate}@${n.version}`;
    if (n.vulnerableBelow > 0 && depth < maxDepth) {
      out.add(p);
      vulnerablePaths(n.children, p, out, depth + 1, maxDepth);
    }
  }
}

function allPaths(nodes: TreeNode[], prefix: string, out: Set<string>) {
  for (const n of nodes) {
    const p = `${prefix}/${n.coordinate}@${n.version}`;
    if (n.children.length > 0) {
      out.add(p);
      allPaths(n.children, p, out);
    }
  }
}

/**
 * A jar version in the middle: above it, the jars that bring it in (up to the dependency a repository declares);
 * below it, everything it brings in. Every node carries its Snyk vulnerabilities, and a collapsed branch says how
 * many vulnerable jars are inside it. Clicking a jar name opens that jar.
 */
export function DependencyTreeView({
  coordinate,
  version,
  versions,
  onVersion,
  onPickJar,
}: {
  coordinate: string;
  version: string | null;
  versions: { version: string; label: string }[];
  onVersion: (v: string | null) => void;
  onPickJar: (coordinate: string, version: string | null) => void;
}) {
  const tree = useJarTree(coordinate, version);
  const fetchMissing = useFetchMissingSnyk();
  const [onlyVulnerable, setOnlyVulnerable] = useState(true);
  const [open, setOpen] = useState<Set<string>>(new Set());
  const [openUp, setOpenUp] = useState<Set<string>>(new Set());
  const t = tree.data;

  useEffect(() => {
    if (!t) return;
    const s = new Set<string>();
    vulnerablePaths(t.children, '', s, 0, 2);
    setOpen(s);
    setOpenUp(new Set());
  }, [t?.coordinate, t?.version]);

  const unknown = useMemo(() => {
    const m = new Map<string, { packageName: string; toVersion: string }>();
    if (t) {
      walkUnknown(t.children, m);
      if (t.vulns.source === 'UNKNOWN' && t.version) m.set('self', { packageName: t.coordinate, toVersion: t.version });
    }
    return [...m.values()];
  }, [t]);

  if (tree.isLoading || !t) return <Skeleton height={320} />;
  if (t.source === 'NONE') return <p className={styles.muted}>No repository runs this jar and Snyk reports none of its versions.</p>;

  const toggle = (set: Set<string>, setter: (s: Set<string>) => void, p: string) => {
    const next = new Set(set);
    if (next.has(p)) next.delete(p);
    else next.add(p);
    setter(next);
  };
  const vulnerableBelow = t.children.reduce((a, c) => a + (c.vulns.total > 0 ? 1 : 0) + c.vulnerableBelow, 0);

  const renderDown = (nodes: TreeNode[], prefix: string, depth: number) => (
    <ul className={styles.ul}>
      {nodes
        .filter((n) => !onlyVulnerable || n.vulns.total > 0 || n.vulnerableBelow > 0)
        .map((n) => {
          const p = `${prefix}/${n.coordinate}@${n.version}`;
          const isOpen = open.has(p);
          const has = n.children.length > 0;
          return (
            <li key={p}>
              <div className={clsx(styles.node, n.vulns.total > 0 && styles.vuln)} style={{ paddingLeft: depth * 18 + 4 }}>
                <button type="button" className={clsx(styles.chev, !has && styles.chevHidden, isOpen && styles.chevOpen)} onClick={() => has && toggle(open, setOpen, p)} aria-label={isOpen ? 'Collapse' : 'Expand'}>
                  <ChevronRight size={13} />
                </button>
                <button type="button" className={styles.jar} onClick={() => onPickJar(n.coordinate, n.version)} title={`Open ${n.coordinate}`}>
                  {artifact(n.coordinate)}
                </button>
                <span className={styles.ver}>{n.version ?? 'managed'}</span>
                <VulnCount v={n.vulns} showSource />
                {n.vulnerableBelow > 0 && !isOpen && (
                  <span className={styles.below} title={`${n.vulnsBelow} vulnerabilities in ${n.vulnerableBelow} jars it brings in`}>
                    +{n.vulnsBelow} below in {n.vulnerableBelow} jar{n.vulnerableBelow === 1 ? '' : 's'}
                  </span>
                )}
                {n.cycle && <span className={styles.muted}>(cycle)</span>}
                {n.truncated && <span className={styles.muted}>(deeper levels not shown)</span>}
                <span className={styles.repos}>{n.repositories > 0 ? `${n.repositories} repo${n.repositories === 1 ? '' : 's'}` : t.source === 'POM' ? 'from POM' : ''}</span>
              </div>
              {isOpen && has && renderDown(n.children, p, depth + 1)}
            </li>
          );
        })}
    </ul>
  );

  const renderUp = (nodes: ParentNode[], prefix: string, depth: number) => (
    <ul className={styles.ul}>
      {nodes.map((n) => {
        const p = `${prefix}/${n.coordinate}@${n.version}`;
        const isOpen = openUp.has(p);
        const has = n.parents.length > 0;
        return (
          <li key={p}>
            <div className={clsx(styles.node, n.vulns.total > 0 && styles.vuln)} style={{ paddingLeft: depth * 18 + 4 }}>
              <button type="button" className={clsx(styles.chev, !has && styles.chevHidden, isOpen && styles.chevOpen)} onClick={() => has && toggle(openUp, setOpenUp, p)} aria-label={isOpen ? 'Collapse' : 'Expand'}>
                <ChevronRight size={13} />
              </button>
              <button type="button" className={styles.jar} onClick={() => onPickJar(n.coordinate, n.version)}>
                {artifact(n.coordinate)}
              </button>
              <span className={styles.ver}>{n.version}</span>
              <VulnCount v={n.vulns} />
              {n.directRepositories > 0 && <span className={styles.direct} title="Declared directly in these repositories' builds">declared in {n.directRepositories}</span>}
              <span className={styles.repos}>{n.repositories} repo{n.repositories === 1 ? '' : 's'}</span>
            </div>
            {isOpen && has && renderUp(n.parents, p, depth + 1)}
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
        <div className={styles.self}>
          <b>
            {artifact(coordinate)} {t.version}
          </b>
          <VulnCount v={t.vulns} showSource />
          <span className={styles.muted}>
            {t.repositories > 0 ? `${t.repositories} repositories · declared directly in ${t.directRepositories}, transitive in ${t.repositories - t.directRepositories}` : 'no repository runs this version yet'}
            {t.source === 'POM' && ' · dependencies read from its POM'}
          </span>
          <a href={`https://security.snyk.io/package/maven/${encodeURIComponent(coordinate)}/${encodeURIComponent(t.version ?? '')}`} target="_blank" rel="noreferrer" className={styles.ext}>
            Snyk <ExternalLink size={11} />
          </a>
        </div>
        {unknown.length > 0 && (
          <Button size="sm" variant="secondary" icon={<RefreshCw size={13} />} loading={fetchMissing.isPending} onClick={() => fetchMissing.mutate(unknown.slice(0, 60))}>
            Fetch {Math.min(60, unknown.length)} unknown from Snyk
          </Button>
        )}
      </header>

      {t.advisories.length > 0 && (
        <details className={styles.adv}>
          <summary>
            {t.advisories.length} open Snyk advisories on {artifact(coordinate)} {t.version}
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

      <div className={styles.cols}>
        <div className={styles.panel}>
          <h4>
            <ArrowUpLeft size={14} /> Brought in by
          </h4>
          <p className={styles.hint}>The jars that pull this version in, up to the dependency a repository declares. Expand to go further up.</p>
          {t.directRepositories > 0 && (
            <div className={styles.node}>
              <span className={styles.direct}>declared directly</span>
              <span className={styles.repos}>
                {t.directRepositories} repo{t.directRepositories === 1 ? '' : 's'}
              </span>
            </div>
          )}
          {t.broughtBy.length > 0 ? renderUp(t.broughtBy, '', 0) : t.directRepositories === 0 && <p className={styles.muted}>Not known - no repository with a resolved dependency tree runs this version.</p>}
        </div>

        <div className={styles.panel}>
          <div className={styles.panelHead}>
            <h4>
              <ArrowDownRight size={14} /> Brings in{' '}
              <small className={styles.muted}>
                {vulnerableBelow > 0 ? `${vulnerableBelow} vulnerable jar${vulnerableBelow === 1 ? '' : 's'} in this tree` : 'nothing vulnerable below'}
              </small>
            </h4>
            <div className={styles.tools}>
              <label>
                <input type="checkbox" checked={onlyVulnerable} onChange={(e) => setOnlyVulnerable(e.target.checked)} /> Only branches with vulnerabilities
              </label>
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
            </div>
          </div>
          {t.children.length === 0 ? <p className={styles.muted}>Brings in no other jar.</p> : renderDown(t.children, '', 0)}
          {onlyVulnerable && t.children.length > 0 && vulnerableBelow === 0 && <p className={styles.muted}>No vulnerable jar below - untick the filter to see all {t.children.length} direct dependencies.</p>}
        </div>
      </div>
      <TreeLegend tree={t} />
    </section>
  );
}

function TreeLegend({ tree }: { tree: JarTree }) {
  return (
    <p className={styles.legend}>
      Counts come from the uploaded Snyk reports (open issues on that exact version). <b className={styles.cleanTxt}>none</b> = a Snyk-scanned repository runs it with no open
      issue. <i>unknown</i> = no scanned repository runs it - use “Fetch from Snyk”. Repository counts can show the same jar at several versions when repositories override it.
      {tree.source === 'POM' && ' No repository runs this version, so its dependencies come from its published POM.'}
    </p>
  );
}
