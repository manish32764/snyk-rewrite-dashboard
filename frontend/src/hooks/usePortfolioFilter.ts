import { useCallback, useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import type { BuildTool, PortfolioFilter, Severity } from '@/api/types';

/**
 * The dashboard filter lives in the URL, so every view is shareable and the back button works.
 * One hook owns parsing and serialising - components only see a typed {@link PortfolioFilter}.
 */
export function usePortfolioFilter() {
  const [params, setParams] = useSearchParams();

  const filter = useMemo<PortfolioFilter>(() => {
    const ids = params.get('projects');
    return {
      search: params.get('q') ?? undefined,
      projectIds: ids ? ids.split(',').map(Number).filter(Number.isFinite) : [],
      buildTool: (params.get('build') as BuildTool | null) ?? undefined,
      minSeverity: (params.get('severity') as Severity | null) ?? undefined,
    };
  }, [params]);

  const update = useCallback(
    (patch: Partial<PortfolioFilter>) => {
      const next = { ...filter, ...patch };
      const out = new URLSearchParams();
      if (next.search) out.set('q', next.search);
      if (next.projectIds?.length) out.set('projects', next.projectIds.join(','));
      if (next.buildTool) out.set('build', next.buildTool);
      if (next.minSeverity) out.set('severity', next.minSeverity);
      setParams(out, { replace: true });
    },
    [filter, setParams],
  );

  const clear = useCallback(() => setParams(new URLSearchParams(), { replace: true }), [setParams]);

  const active =
    Boolean(filter.search) || Boolean(filter.projectIds?.length) || Boolean(filter.buildTool) || Boolean(filter.minSeverity);

  return { filter, update, clear, active };
}
