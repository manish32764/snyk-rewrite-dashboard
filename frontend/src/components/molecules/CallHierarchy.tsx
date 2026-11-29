import clsx from 'clsx';
import { ChevronRight, FileCode2, Package, Coffee, Info } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import styles from './CallHierarchy.module.css';

export type NodeIcon = 'method' | 'field' | 'class' | 'file' | 'jar' | 'package' | 'java' | 'note';

export interface HierarchyNode {
  id: string;
  icon: NodeIcon;
  label: ReactNode;
  /** Secondary grey text, like IntelliJ's "(package)  [module]" suffix. */
  detail?: ReactNode;
  tag?: { text: string; tone: 'bad' | 'warn' | 'ok' | 'neutral' };
  children?: HierarchyNode[];
}

function NodeGlyph({ icon }: { icon: NodeIcon }) {
  switch (icon) {
    case 'method':
      return <span className={clsx(styles.glyph, styles.m)}>m</span>;
    case 'field':
      return <span className={clsx(styles.glyph, styles.f)}>f</span>;
    case 'class':
      return <span className={clsx(styles.glyph, styles.c)}>c</span>;
    case 'file':
      return <FileCode2 size={14} className={styles.svg} />;
    case 'jar':
      return <Package size={14} className={styles.svg} />;
    case 'java':
      return <Coffee size={14} className={styles.svg} />;
    case 'package':
      return <span className={clsx(styles.glyph, styles.p)}>p</span>;
    default:
      return <Info size={14} className={styles.svgMuted} />;
  }
}

function Row({ node, depth }: { node: HierarchyNode; depth: number }) {
  const [open, setOpen] = useState(depth < 2);
  const hasChildren = Boolean(node.children?.length);
  return (
    <li>
      <div className={styles.row} style={{ paddingLeft: depth * 20 + 6 }}>
        {Array.from({ length: depth }, (_, i) => (
          <span key={i} className={styles.guide} style={{ left: i * 20 + 13 }} />
        ))}
        <button
          type="button"
          className={clsx(styles.toggle, !hasChildren && styles.leaf)}
          onClick={() => hasChildren && setOpen((o) => !o)}
          aria-label={hasChildren ? (open ? 'Collapse' : 'Expand') : undefined}
          tabIndex={hasChildren ? 0 : -1}
        >
          {hasChildren && <ChevronRight size={13} className={open ? styles.open : undefined} />}
        </button>
        <NodeGlyph icon={node.icon} />
        <span className={clsx(styles.label, node.icon === 'note' && styles.note)}>{node.label}</span>
        {node.detail && <span className={styles.detail}>{node.detail}</span>}
        {node.tag && <span className={clsx(styles.tag, styles[node.tag.tone])}>{node.tag.text}</span>}
      </div>
      {hasChildren && open && (
        <ul className={styles.list}>
          {node.children!.map((c) => (
            <Row key={c.id} node={c} depth={depth + 1} />
          ))}
        </ul>
      )}
    </li>
  );
}

/**
 * Call-hierarchy tree in the style of IntelliJ's "Callers of …" view: the root is the API that changed,
 * each level below is what calls the level above.
 */
export function CallHierarchy({ roots }: { roots: HierarchyNode[] }) {
  return (
    <ul className={clsx(styles.list, styles.tree)}>
      {roots.map((r) => (
        <Row key={r.id} node={r} depth={0} />
      ))}
    </ul>
  );
}
