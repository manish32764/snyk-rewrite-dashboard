import type { ParentNode, TreeNode, Vulns } from '@/api/decisions';

/** Helpers shared by the dependency tree views (map, columns, outline). */

export const artifact = (c: string) => c.split(':')[1] ?? c;
export const nodeKey = (n: { coordinate: string; version: string | null }) => `${n.coordinate}@${n.version}`;

/** The node's roll-up: its own vulnerabilities plus those of every distinct jar version below it (each counted once). */
export const branchVulns = (n: TreeNode) => n.rollup.total;

export const hasVulnerableBranch = (n: TreeNode) => n.vulns.total > 0 || n.vulnerableBelow > 0;

/** Children to show: vulnerable branches first; with `onlyVulnerable` the clean branches are left out. */
export function visibleChildren(n: { children: TreeNode[] }, onlyVulnerable: boolean) {
  return onlyVulnerable ? n.children.filter(hasVulnerableBranch) : n.children;
}

export type Worst = 'critical' | 'high' | 'medium' | 'low' | 'clean' | 'unknown';

/** The worst severity of the node's own vulnerabilities - what its colour says. */
export function worst(v: Vulns): Worst {
  if (v.source === 'UNKNOWN') return 'unknown';
  if (v.critical > 0) return 'critical';
  if (v.high > 0) return 'high';
  if (v.medium > 0) return 'medium';
  if (v.low > 0) return 'low';
  return 'clean';
}

/** One chain from a dependency a repository declares down to the jar: [declared, ..., direct parent]. */
export interface ParentPath {
  hops: ParentNode[];
  /** Repositories that declare the first hop directly. */
  declaredIn: number;
  /** The API cut the chain short (more levels exist). */
  truncated: boolean;
}

/** Flattens the upward tree into chains, most used first. */
export function parentPaths(roots: ParentNode[]): ParentPath[] {
  const out: ParentPath[] = [];
  const walk = (n: ParentNode, below: ParentNode[]) => {
    const chain = [n, ...below];
    if (n.parents.length === 0) {
      out.push({ hops: chain, declaredIn: n.directRepositories, truncated: n.truncated });
      return;
    }
    if (n.directRepositories > 0) out.push({ hops: chain, declaredIn: n.directRepositories, truncated: false });
    n.parents.forEach((p) => walk(p, chain));
  };
  roots.forEach((r) => walk(r, []));
  return out.sort((a, b) => (b.hops[b.hops.length - 1]?.repositories ?? 0) - (a.hops[a.hops.length - 1]?.repositories ?? 0) || b.declaredIn - a.declaredIn || a.hops.length - b.hops.length);
}
