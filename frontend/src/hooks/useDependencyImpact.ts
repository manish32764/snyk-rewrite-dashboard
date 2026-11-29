import { useQueries } from '@tanstack/react-query';
import { useMemo } from 'react';
import { compatibilityApi } from '@/api/endpoints';
import type { AnalysisView, CompatibilityFinding } from '@/api/types';
import { useAnalyses } from './queries';

/** One "this dependency breaks if you apply that upgrade" fact, flattened from an analysis finding. */
export interface DependencyImpactRow {
  key: string;
  analysis: AnalysisView;
  finding: CompatibilityFinding;
  /** The jar whose code breaks (consumer), or the upgraded artifact itself for JDK / missing-class problems. */
  affected: string;
}

const RELEVANT = new Set([
  'REMOVED_MEMBER_USED_BY_DEPENDENCY',
  'REMOVED_CLASS_USED_BY_DEPENDENCY',
  'REMOVED_MEMBER_USED_BY_SOURCE',
  'REMOVED_CLASS_USED_BY_SOURCE',
  'JDK_LEVEL_TOO_HIGH',
  'MISSING_TRANSITIVE_CLASS',
  'DEPENDENCY_VERSION_CONFLICT',
]);

/**
 * Project-wide dependency impact: loads the latest completed analysis of every upgrade that is not plainly
 * compatible and flattens the findings that matter for the dependency graph into rows.
 */
export function useDependencyImpact(projectId: number) {
  const analyses = useAnalyses(projectId);

  const latest = useMemo(() => {
    const seen = new Set<string>();
    return (analyses.data ?? []).filter((a) => {
      const k = `${a.packageName}|${a.fromVersion}|${a.toVersion}`;
      if (seen.has(k)) return false;
      seen.add(k);
      return a.status === 'COMPLETED' && a.verdict !== 'COMPATIBLE';
    });
  }, [analyses.data]);

  const details = useQueries({
    queries: latest.map((a) => ({
      queryKey: ['analysis', a.id],
      queryFn: () => compatibilityApi.detail(a.id),
      staleTime: 60_000,
    })),
  });

  const rows = useMemo<DependencyImpactRow[]>(() => {
    const out: DependencyImpactRow[] = [];
    details.forEach((d) => {
      if (!d.data) return;
      for (const f of d.data.findings) {
        if (!RELEVANT.has(f.kind) || f.severity === 'INFO' || f.severity === 'MINOR') continue;
        const affected = f.kind.endsWith('_BY_SOURCE')
          ? 'Your code'
          : String(f.evidence.consumer ?? `${d.data.analysis.packageName}:${d.data.analysis.toVersion}`);
        out.push({ key: `${d.data.analysis.id}-${f.id}`, analysis: d.data.analysis, finding: f, affected });
      }
    });
    const rank = { BLOCKER: 0, MAJOR: 1, MINOR: 2, INFO: 3 } as const;
    return out.sort((a, b) => rank[a.finding.severity] - rank[b.finding.severity] || a.affected.localeCompare(b.affected));
  }, [details]);

  return {
    rows,
    loading: analyses.isLoading || details.some((d) => d.isLoading),
    analysedUpgrades: latest.length,
    totalAnalyses: analyses.data?.length ?? 0,
  };
}
