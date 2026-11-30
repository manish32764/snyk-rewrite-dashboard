import clsx from 'clsx';
import { ChevronRight, ExternalLink } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { TreeNode } from '@/api/decisions';
import { useElementWidth } from '@/hooks/useElementWidth';
import { VulnCount } from '../molecules/VulnCount';
import { artifact, branchVulns, nodeKey, visibleChildren, worst } from './dependencyTree';
import styles from './DependencyIcicle.module.css';

const ROW = 34;
const LEVELS = 7;
const MIN_W = 6;

type SizeBy = 'vulns' | 'jars';

interface Cell {
  node: TreeNode;
  path: string[];
  depth: number;
  x0: number;
  x1: number;
}

function value(n: TreeNode, by: SizeBy, onlyVulnerable: boolean): number {
  if (by === 'vulns') return branchVulns(n);
  return 1 + visibleChildren(n, onlyVulnerable).reduce((a, c) => a + value(c, by, onlyVulnerable), 0);
}

/** Partition layout: each child gets a share of its parent's width proportional to its value. */
function layout(children: TreeNode[], by: SizeBy, onlyVulnerable: boolean, width: number, path: string[]): Cell[] {
  const out: Cell[] = [];
  const place = (nodes: TreeNode[], x0: number, x1: number, depth: number, parentPath: string[]) => {
    if (depth >= LEVELS) return;
    const vals = nodes.map((n) => value(n, by, onlyVulnerable));
    const total = vals.reduce((a, b) => a + b, 0);
    if (total <= 0) return;
    let x = x0;
    nodes.forEach((n, i) => {
      const w = ((vals[i] ?? 0) / total) * (x1 - x0);
      if (w >= MIN_W) {
        const p = [...parentPath, nodeKey(n)];
        out.push({ node: n, path: p, depth, x0: x, x1: x + w });
        place(visibleChildren(n, onlyVulnerable), x, x + w, depth + 1, p);
      }
      x += w;
    });
  };
  place(children, 0, width, 0, path);
  return out;
}

/** Text that fits the box: name, then version, then the branch count. */
function label(c: Cell) {
  const room = Math.floor((c.x1 - c.x0 - 10) / 6.6);
  if (room < 3) return '';
  const name = artifact(c.node.coordinate);
  const full = `${name} ${c.node.version ?? ''}`;
  const count = ` · Σ${branchVulns(c.node)}`;
  if (full.length + count.length <= room) return full + count;
  if (full.length <= room) return full;
  return name.length <= room ? name : `${name.slice(0, room - 1)}…`;
}


/**
 * Zoomable icicle: one row per dependency level, every box as wide as the vulnerabilities in its branch (or the number
 * of jars), coloured by the worst severity of the jar itself. The widest boxes are where the risk sits. Click a box to
 * zoom into it; the breadcrumb zooms back out.
 */
export function DependencyIcicle({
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
  const [by, setBy] = useState<SizeBy>('vulns');
  const [focus, setFocus] = useState<TreeNode[]>([]);
  const [hover, setHover] = useState<{ cell: Cell; x: number; y: number } | null>(null);

  const top = focus[focus.length - 1];
  const nodes = visibleChildren(top ?? { children: root }, onlyVulnerable);
  const anyVulns = nodes.some((n) => branchVulns(n) > 0);
  const sizeBy: SizeBy = by === 'vulns' && !anyVulns ? 'jars' : by;
  const cells = useMemo(() => layout(nodes, sizeBy, onlyVulnerable, Math.max(200, width), []), [nodes, sizeBy, onlyVulnerable, width]);
  const depth = cells.reduce((m, c) => Math.max(m, c.depth + 1), 0);
  const height = Math.max(1, depth) * ROW;
  const hidden = nodes.length - new Set(cells.filter((c) => c.depth === 0).map((c) => c.path[0])).size;

  return (
    <div className={styles.wrap}>
      <div className={styles.bar}>
        <nav className={styles.crumbs} aria-label="Zoom">
          <button type="button" className={clsx(focus.length === 0 && styles.here)} onClick={() => setFocus([])}>
            {rootLabel}
          </button>
          {focus.map((n, i) => (
            <span key={nodeKey(n) + i}>
              <ChevronRight size={12} />
              <button type="button" className={clsx(i === focus.length - 1 && styles.here)} onClick={() => setFocus(focus.slice(0, i + 1))}>
                {artifact(n.coordinate)} {n.version}
              </button>
            </span>
          ))}
          {top && (
            <button type="button" className={styles.open} onClick={() => onOpenJar(top.coordinate, top.version)} title="Make this jar the selected one">
              open {artifact(top.coordinate)} <ExternalLink size={11} />
            </button>
          )}
        </nav>
        <div className={styles.size} role="group" aria-label="Box width">
          Box width:
          {(['vulns', 'jars'] as const).map((k) => (
            <button key={k} type="button" className={clsx(sizeBy === k && styles.on)} onClick={() => setBy(k)} disabled={k === 'vulns' && !anyVulns}>
              {k === 'vulns' ? 'Σ vulnerabilities' : 'number of jars'}
            </button>
          ))}
        </div>
      </div>

      <div ref={ref} className={styles.canvas} onMouseLeave={() => setHover(null)}>
        {cells.length === 0 ? (
          <p className={styles.empty}>{onlyVulnerable ? 'Nothing vulnerable below this jar - untick “Only branches with vulnerabilities” to see every jar.' : 'Brings in no other jar.'}</p>
        ) : (
          <svg width={Math.max(200, width)} height={height} role="img" aria-label="Dependency map">
            <defs>
              <pattern id="icicle-unknown" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
                <rect width="6" height="6" fill="var(--surface)" />
                <line x1="0" y1="0" x2="0" y2="6" stroke="var(--border)" strokeWidth="2" />
              </pattern>
            </defs>
            {cells.map((c) => {
              const w = worst(c.node.vulns);
              const text = label(c);
              const canZoom = visibleChildren(c.node, onlyVulnerable).length > 0;
              return (
                <g
                  key={c.path.join('/')}
                  className={clsx(styles.cell, canZoom && styles.zoomable)}
                  onMouseMove={(e) => {
                    const r = (e.currentTarget.ownerSVGElement as SVGSVGElement).getBoundingClientRect();
                    setHover({ cell: c, x: e.clientX - r.left, y: e.clientY - r.top });
                  }}
                  onClick={() => (canZoom ? setFocus([...focus, ...pathNodes(nodes, c.path)]) : onOpenJar(c.node.coordinate, c.node.version))}
                >
                  <rect x={c.x0 + 1} y={c.depth * ROW + 1} width={Math.max(1, c.x1 - c.x0 - 2)} height={ROW - 2} rx={4} className={styles[w]} fill={w === 'unknown' ? 'url(#icicle-unknown)' : undefined} />
                  {text && (
                    <text x={c.x0 + 7} y={c.depth * ROW + ROW / 2} dy="0.35em" className={clsx(styles.txt, c.node.vulns.total > 0 && styles.txtStrong)}>
                      {text}
                    </text>
                  )}
                </g>
              );
            })}
          </svg>
        )}
        {hover && (
          <div className={styles.tip} style={{ left: Math.min(Math.max(0, width - 260), hover.x + 14), top: hover.y + 14 }}>
            <b>
              {artifact(hover.cell.node.coordinate)} {hover.cell.node.version ?? 'managed'}
            </b>
            <small>{hover.cell.node.coordinate.split(':')[0]}</small>
            <div className={styles.tipRow}>
              <b className={styles.sigma}>Σ</b> <VulnCount v={hover.cell.node.rollup} />
            </div>
            <div className={styles.tipRow}>
              own: <VulnCount v={hover.cell.node.vulns} showSource />
            </div>
            {hover.cell.node.vulnerableBelow > 0 && (
              <div className={styles.tipRow}>
                below ({hover.cell.node.vulnerableBelow} jars): <VulnCount v={hover.cell.node.below} />
              </div>
            )}
            <div className={styles.tipNote}>{hover.cell.node.repositories > 0 ? `${hover.cell.node.repositories} repositories` : 'no repository runs it'}</div>
            <div className={styles.tipNote}>{visibleChildren(hover.cell.node, onlyVulnerable).length > 0 ? 'Click to zoom in' : 'Click to open this jar'}</div>
          </div>
        )}
      </div>

      <div className={styles.legend}>
        <span>
          <i className={styles.critical} /> critical
        </span>
        <span>
          <i className={styles.high} /> high
        </span>
        <span>
          <i className={styles.medium} /> medium
        </span>
        <span>
          <i className={styles.low} /> low
        </span>
        <span>
          <i className={styles.clean} /> no own vulnerabilities
        </span>
        <span>
          <i className={styles.unknownKey} /> not known yet
        </span>
        <span className={styles.note}>
          Colour = the worst severity of the jar itself; width = {sizeBy === 'vulns' ? 'its roll-up Σ (own + everything below, each jar once)' : 'jars in its branch'}; Σ on a box = own + below. {depth >= LEVELS && 'Zoom in to see deeper levels. '}
          {hidden > 0 && `${hidden} jars too small to draw at this zoom.`}
        </span>
      </div>
    </div>
  );
}

/** The nodes along a cell's path, starting from the current level. */
function pathNodes(level: TreeNode[], path: string[]): TreeNode[] {
  const out: TreeNode[] = [];
  let list = level;
  for (const k of path) {
    const n = list.find((x) => nodeKey(x) === k);
    if (!n) break;
    out.push(n);
    list = n.children;
  }
  return out;
}
