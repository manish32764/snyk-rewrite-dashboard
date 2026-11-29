import type { AnalysisView, CompatibilityFinding } from '@/api/types';
import type { HierarchyNode, NodeIcon } from '@/components/molecules/CallHierarchy';
import { prettySymbol } from './jvm';

interface Usage {
  file: string;
  line: number;
  evidence?: string;
}

const arr = <T>(v: unknown): T[] => (Array.isArray(v) ? (v as T[]) : []);
const simple = (binary: string) => binary.substring(binary.lastIndexOf('.') + 1).replaceAll('$', '.');
const pkgOf = (binary: string) => (binary.includes('.') ? binary.substring(0, binary.lastIndexOf('.')) : '');

function apiNode(f: CompatibilityFinding, a: AnalysisView, children: HierarchyNode[]): HierarchyNode {
  const sym = prettySymbol(String(f.evidence.apiSymbol ?? f.symbol));
  const icon: NodeIcon = sym.kind === 'class' ? 'class' : sym.kind === 'field' ? 'field' : 'method';
  return {
    id: 'api',
    icon,
    label: sym.text,
    detail: sym.packageName,
    tag: { text: `gone in ${a.toVersion}`, tone: 'bad' },
    children,
  };
}

function usageNodes(usages: Usage[], prefix: string): HierarchyNode[] {
  return usages.map((u, i) => ({
    id: `${prefix}-${i}`,
    icon: 'file' as const,
    label: `${u.file.substring(u.file.lastIndexOf('/') + 1)}:${u.line}`,
    detail: `${u.file.substring(0, u.file.lastIndexOf('/'))}${u.evidence ? `   ${u.evidence}` : ''}`,
  }));
}

/**
 * Converts a finding's evidence into a "callers of" tree: changed API at the root, then each level is what
 * reaches the level above (dependency class -> your source file).
 */
export function buildHierarchy(f: CompatibilityFinding, a: AnalysisView): HierarchyNode[] {
  const e = f.evidence;
  switch (f.kind) {
    case 'REMOVED_MEMBER_USED_BY_DEPENDENCY':
    case 'REMOVED_CLASS_USED_BY_DEPENDENCY': {
      const reach = (e.reachableFrom ?? {}) as Record<string, Usage[]>;
      const callers = arr<string>(e.referrers).map<HierarchyNode>((r, i) => {
        const fromYourCode = arr<Usage>(reach[r]);
        return {
          id: `ref-${i}`,
          icon: 'class',
          label: simple(r),
          detail: `${pkgOf(r)}   [${String(e.consumer ?? '')}]`,
          children: fromYourCode.length
            ? usageNodes(fromYourCode, `reach-${i}`)
            : [
                {
                  id: `reach-${i}-none`,
                  icon: 'note',
                  label: 'not referenced directly by your code: reached through the framework (auto-configuration, reflection, serialization)',
                },
              ],
        };
      });
      return [apiNode(f, a, callers)];
    }
    case 'REMOVED_CLASS_USED_BY_SOURCE':
    case 'REMOVED_MEMBER_USED_BY_SOURCE': {
      const usages = arr<Usage>(e.usages);
      const referrers = arr<string>(e.referrers).map<HierarchyNode>((r, i) => ({
        id: `cls-${i}`,
        icon: 'class',
        label: simple(r),
        detail: `${pkgOf(r)}   [compiled classes]`,
      }));
      return [apiNode(f, a, [...usageNodes(usages, 'use'), ...referrers])];
    }
    case 'MISSING_TRANSITIVE_CLASS':
      return [
        {
          id: 'missing',
          icon: 'package',
          label: f.symbol,
          tag: { text: 'not on classpath', tone: 'bad' },
          children: arr<string>(e.missingClasses).map((c, i) => ({
            id: `mc-${i}`,
            icon: 'class',
            label: simple(c),
            detail: pkgOf(c),
            tag: { text: 'missing', tone: 'warn' },
          })),
        },
        {
          id: 'users',
          icon: 'jar',
          label: `${a.packageName.split(':')[1]} ${a.toVersion}`,
          detail: 'classes that need them',
          children: arr<string>(e.usedBy).map((c, i) => ({ id: `ub-${i}`, icon: 'class', label: simple(c), detail: pkgOf(c) })),
        },
      ];
    case 'DEPENDENCY_VERSION_CONFLICT':
      return e.resolved
        ? [
            {
              id: 'pkg',
              icon: 'jar',
              label: `${a.packageName.split(':')[1]} ${a.toVersion}`,
              detail: 'built against',
              children: [
                {
                  id: 'req',
                  icon: 'jar',
                  label: `${f.symbol.split(' ')[0]} ${String(e.required)}`,
                  tag: { text: `project resolves ${String(e.resolved)}`, tone: 'warn' },
                },
              ],
            },
          ]
        : [];
    case 'JDK_LEVEL_TOO_HIGH':
      return [
        {
          id: 'jdk',
          icon: 'jar',
          label: `${a.packageName.split(':')[1]} ${a.toVersion}`,
          tag: { text: `needs Java ${String(e.requiredRelease)}`, tone: f.severity === 'BLOCKER' ? 'bad' : 'ok' },
          children: [
            {
              id: 'proj',
              icon: 'java',
              label: e.plannedRelease
                ? `builds with Java ${String(e.projectRelease)} today · your plan moves it to Java ${String(e.plannedRelease)}`
                : `your project targets Java ${String(e.projectRelease)}`,
              detail: `previous version needed Java ${String(e.previousRequiredRelease)}`,
            },
          ],
        },
      ];
    case 'API_REMOVED_UNUSED':
      return [
        {
          id: 'classes',
          icon: 'package',
          label: `${arr(e.classes).length} removed classes`,
          children: arr<string>(e.classes).slice(0, 60).map((c, i) => ({ id: `c-${i}`, icon: 'class', label: simple(c), detail: pkgOf(c) })),
        },
        {
          id: 'members',
          icon: 'package',
          label: `${arr(e.members).length} removed members`,
          children: arr<string>(e.members).slice(0, 120).map((m, i) => {
            const p = prettySymbol(m);
            return { id: `m-${i}`, icon: p.kind === 'field' ? 'field' : 'method', label: p.text, detail: p.packageName };
          }),
        },
      ];
    default:
      return [];
  }
}
