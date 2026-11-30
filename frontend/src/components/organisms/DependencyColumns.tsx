import clsx from 'clsx';
import { ChevronLeft, ChevronRight, ExternalLink } from 'lucide-react';
import { useState } from 'react';
import type { TreeNode } from '@/api/decisions';
import { useElementWidth } from '@/hooks/useElementWidth';
import { VulnCount } from '../molecules/VulnCount';
import { artifact, nodeKey, visibleChildren } from './dependencyTree';
import styles from './DependencyColumns.module.css';

const COL_MIN = 260;

/**
 * Miller columns (Finder style): one column per dependency level. Picking a jar opens what it brings in, in the next
 * column. Only as many columns as fit the width are shown - earlier levels collapse into the trail above - so there is
 * no horizontal scrolling, and columns grow with the page instead of scrolling inside a box.
 */
export function DependencyColumns({
  root,
  rootLabel,
  onlyVulnerable,
  onOpenJar,
}: {
  root: TreeNode[];
  rootLabel: string;
  onlyVulnerable: boolean;
  onOpenJar: (coordinate: string, version: string | null) => void;
}) {
  const [ref, width] = useElementWidth<HTMLDivElement>(960);
  const [path, setPath] = useState<TreeNode[]>([]);

  // Column i lists the children of path[i - 1] (column 0: what the selected jar brings in).
  const columns: { parent: TreeNode | null; items: TreeNode[] }[] = [{ parent: null, items: visibleChildren({ children: root }, onlyVulnerable) }];
  path.forEach((n) => {
    const kids = visibleChildren(n, onlyVulnerable);
    if (kids.length > 0) columns.push({ parent: n, items: kids });
  });
  const fit = Math.max(1, Math.floor(width / COL_MIN));
  const first = Math.max(0, columns.length - fit);
  const shown = columns.slice(first);

  const pick = (level: number, n: TreeNode) => setPath([...path.slice(0, level), n]);

  return (
    <div className={styles.wrap} ref={ref}>
      <nav className={styles.trail} aria-label="Path">
        {first > 0 && (
          <button type="button" className={styles.back} onClick={() => setPath(path.slice(0, Math.max(0, first - 1)))} title="Show the previous level">
            <ChevronLeft size={13} />
          </button>
        )}
        <button type="button" onClick={() => setPath([])}>
          {rootLabel}
        </button>
        {path.map((n, i) => (
          <span key={nodeKey(n) + i}>
            <ChevronRight size={12} />
            <button type="button" onClick={() => setPath(path.slice(0, i + 1))}>
              {artifact(n.coordinate)} {n.version}
            </button>
          </span>
        ))}
      </nav>

      <div className={styles.cols} style={{ gridTemplateColumns: `repeat(${fit}, minmax(0, 1fr))` }}>
        {shown.map((col, ci) => {
          const level = first + ci;
          const selected = path[level];
          return (
            <section key={level} className={styles.col}>
              <header>
                {col.parent ? (
                  <>
                    <b>{artifact(col.parent.coordinate)}</b> brings in {col.items.length}
                  </>
                ) : (
                  <>
                    <b>{rootLabel}</b> brings in {col.items.length}
                  </>
                )}
                {level > 0 && <small>level {level + 1}</small>}
              </header>
              <ul>
                {col.items.map((n) => {
                  const kids = visibleChildren(n, onlyVulnerable).length;
                  const on = selected && nodeKey(selected) === nodeKey(n);
                  return (
                    <li key={nodeKey(n)}>
                      <div role="button" tabIndex={0} className={clsx(styles.item, on && styles.on, n.vulns.total > 0 && styles.vuln)} onClick={() => pick(level, n)} onKeyDown={(e) => e.key === 'Enter' && pick(level, n)}>
                        <span className={styles.name}>
                          <b>{artifact(n.coordinate)}</b> <small>{n.version ?? 'managed'}</small>
                        </span>
                        <span className={styles.sum} title="Roll-up: own + every distinct jar below (each once)">
                          Σ <VulnCount v={n.rollup} compact />
                        </span>
                        <span className={styles.meta}>
                          own <VulnCount v={n.vulns} compact />
                          {n.vulnerableBelow > 0 && <> · below {n.vulnsBelow} in {n.vulnerableBelow} jars</>}
                          {n.repositories > 0 && <> · {n.repositories} repos</>}
                        </span>
                        <button
                          type="button"
                          className={styles.open}
                          title={`Open ${n.coordinate}`}
                          onClick={(e) => {
                            e.stopPropagation();
                            onOpenJar(n.coordinate, n.version);
                          }}
                        >
                          <ExternalLink size={12} />
                        </button>
                        {kids > 0 && <ChevronRight size={14} className={styles.more} />}
                      </div>
                    </li>
                  );
                })}
              </ul>
            </section>
          );
        })}
        {shown.length < fit && path.length > 0 && visibleChildren(path[path.length - 1]!, onlyVulnerable).length === 0 && (
          <section className={clsx(styles.col, styles.leaf)}>
            <header>
              <b>{artifact(path[path.length - 1]!.coordinate)}</b>
            </header>
            <p>{onlyVulnerable ? 'Nothing vulnerable below this jar.' : 'Brings in no other jar.'}</p>
          </section>
        )}
      </div>
    </div>
  );
}
