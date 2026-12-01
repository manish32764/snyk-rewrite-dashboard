import type { BreakdownNode, Vulns } from '@/api/decisions';

/**
 * The compared versions' breakdowns merged into ONE tree, keyed by the path of jar names (versions left out), so every
 * tree on screen is drawn with the same layout: the same jar sits in the same place in each, and absent jars show as
 * ghosts. Children are ordered by name, "own" last, so the layout is predictable.
 */
export type UKind = 'ROOT' | 'JAR' | 'FAMILY' | 'OWN';

export interface UNode {
  key: string;
  name: string;
  kind: UKind;
  depth: number;
  parent: UNode | null;
  children: UNode[];
  /** Subtotal per compared version (own + everything below); null when the node is not in that version's tree. */
  per: (Vulns | null)[];
  /** Jar version per compared version, for tooltips. */
  versions: (string | null)[];
  /** Position along the leaf axis (leaf index; parents sit in the middle of their children). */
  pos: number;
}

export function mergeTrees(trees: (BreakdownNode | undefined)[], rootName: string): UNode {
  const n = trees.length;
  const root: UNode = { key: 'root', name: rootName, kind: 'ROOT', depth: 0, parent: null, children: [], per: trees.map((t) => t?.vulns ?? null), versions: Array(n).fill(null), pos: 0 };
  const child = (parent: UNode, kind: UKind, name: string): UNode => {
    const key = `${parent.key}/${kind}:${name}`;
    let c = parent.children.find((x) => x.key === key);
    if (!c) {
      c = { key, name, kind, depth: parent.depth + 1, parent, children: [], per: Array(n).fill(null), versions: Array(n).fill(null), pos: 0 };
      parent.children.push(c);
    }
    return c;
  };
  const add = (src: BreakdownNode, into: UNode, vi: number) => {
    for (const c of src.children) {
      const u = child(into, c.kind === 'FAMILY' ? 'FAMILY' : 'JAR', c.name);
      u.per[vi] = c.vulns;
      u.versions[vi] = c.version;
      add(c, u, vi);
    }
    if (src.kind === 'JAR' && src.children.length > 0 && src.own.total > 0) {
      const o = child(into, 'OWN', 'own');
      o.per[vi] = src.own;
    }
  };
  trees.forEach((t, vi) => t && add(t, root, vi));
  const sort = (u: UNode) => {
    u.children.sort((a, b) => (a.kind === 'OWN' ? 1 : b.kind === 'OWN' ? -1 : a.name.localeCompare(b.name)));
    u.children.forEach(sort);
  };
  sort(root);
  // leaf positions in depth-first order; a parent sits between its first and last child
  let leaf = 0;
  const place = (u: UNode) => {
    if (u.children.length === 0) u.pos = leaf++;
    else {
      u.children.forEach(place);
      u.pos = (u.children[0]!.pos + u.children[u.children.length - 1]!.pos) / 2;
    }
  };
  place(root);
  return root;
}

export const walk = (u: UNode, out: UNode[] = []): UNode[] => {
  out.push(u);
  u.children.forEach((c) => walk(c, out));
  return out;
};

export const leafCount = (u: UNode) => walk(u).filter((x) => x.children.length === 0).length;
export const maxDepth = (u: UNode) => Math.max(...walk(u).map((x) => x.depth));

/** The node and its ancestors (the path from the root), as keys. */
export function pathKeys(u: UNode | undefined): Set<string> {
  const out = new Set<string>();
  for (let x: UNode | null | undefined = u; x; x = x.parent) out.add(x.key);
  return out;
}
