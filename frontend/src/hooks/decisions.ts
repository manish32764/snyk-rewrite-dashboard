import { keepPreviousData, useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { decisionsApi, explorerApi, importApi, inventoryApi, jarApi, rollupApi, similarityApi, snykVersionsApi, usageApi, type Outcome, type RollupScope, type StepRef } from '@/api/decisions';
import type { Scenario, UpgradeScenarios } from '@/api/types';
import { keys } from './queries';

/** Saves the Spring Boot decision (planner step 2) - optimistic, like the Java decision. */
export const usePlanBoot = (id: number) => {
  const qc = useQueryClient();
  const scenariosKey = [...keys.project(id), 'scenarios'];
  return useMutation({
    mutationFn: (version: string | null) => decisionsApi.planBoot(id, version),
    onMutate: async (version) => {
      await qc.cancelQueries({ queryKey: scenariosKey });
      const previous = qc.getQueryData<UpgradeScenarios>(scenariosKey);
      if (previous) qc.setQueryData(scenariosKey, { ...previous, bootTarget: version });
      return { previous };
    },
    onError: (_e, _v, ctx) => {
      if (ctx?.previous) qc.setQueryData(scenariosKey, ctx.previous);
    },
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['cohorts'] }),
  });
};

/** What other repositories experienced with these steps (stable while the step list is). */
export const usePeerEvidence = (id: number, steps: StepRef[]) =>
  useQuery({
    queryKey: [...keys.project(id), 'peer-evidence', steps],
    queryFn: () => decisionsApi.peers(id, steps),
    enabled: steps.length > 0,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });

export const useRecordOutcome = (id: number) => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: { stepAction: string; outcome: Outcome; detail?: string }) => decisionsApi.recordOutcome(id, body),
    onSuccess: () => void qc.invalidateQueries({ predicate: (q) => q.queryKey.includes('peer-evidence') }),
  });
};

export const useDeleteOutcome = () => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (outcomeId: number) => decisionsApi.deleteOutcome(outcomeId),
    onSuccess: () => void qc.invalidateQueries({ predicate: (q) => q.queryKey.includes('peer-evidence') }),
  });
};

export const useCodeIssues = (id: number) =>
  useQuery({ queryKey: [...keys.project(id), 'code-issues'], queryFn: () => decisionsApi.codeIssues(id), staleTime: 5 * 60_000 });

export const useChangeSets = (id: number) =>
  useQuery({
    queryKey: [...keys.project(id), 'change-sets'],
    queryFn: () => decisionsApi.changeSets(id),
    refetchInterval: (q) => (q.state.data?.some((c) => c.status === 'QUEUED' || c.status === 'RUNNING') ? 4000 : false),
  });

export const useCreateChangeSet = (id: number) => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (req: { kind: 'UPGRADE'; scenario: Scenario; skip: string[] } | { kind: 'CODE_FIX'; issueIds: number[] }) =>
      req.kind === 'UPGRADE' ? decisionsApi.upgradeChanges(id, req.scenario, req.skip) : decisionsApi.fixCode(id, req.issueIds),
    onSuccess: () => void qc.invalidateQueries({ queryKey: [...keys.project(id), 'change-sets'] }),
  });
};

export const usePatch = (csId: number | null) =>
  useQuery({ queryKey: ['patch', csId], queryFn: () => decisionsApi.patch(csId!), enabled: csId != null, staleTime: Infinity });

export const useCohorts = (refresh = false) =>
  useQuery({ queryKey: ['cohorts', refresh], queryFn: () => decisionsApi.cohorts(refresh), staleTime: 5 * 60_000 });

export const useSimilarRepos = (id: number | null, limit = 8) =>
  useQuery({ queryKey: [...keys.project(id ?? 0), 'similar', limit], queryFn: () => decisionsApi.similar(id!, limit), enabled: id != null && id > 0, staleTime: 5 * 60_000 });

export const useInventoryStatus = () =>
  useQuery({
    queryKey: ['inventory-status'],
    queryFn: inventoryApi.status,
    refetchInterval: (q) => (q.state.data?.running ? 15_000 : false),
  });

/** Where else the overridden jar versions of one change already run (loaded when its details open). */
export const useOverrideEvidence = (id: number, jars: { packageName: string; toVersion: string }[], enabled: boolean) =>
  useQuery({
    queryKey: [...keys.project(id), 'override-evidence', jars],
    queryFn: () => inventoryApi.evidence(id, jars),
    enabled: enabled && jars.length > 0,
    staleTime: 5 * 60_000,
  });

export const useSimilaritySettings = () => useQuery({ queryKey: ['similarity-settings'], queryFn: similarityApi.settings, staleTime: Infinity });

/** Saves the team's similarity settings; every cohort, wave and score is recomputed with them. */
export const useSaveSimilaritySettings = () => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: similarityApi.saveSettings,
    onSuccess: (portfolio) => {
      qc.setQueryData(['similarity-settings'], portfolio.settings);
      void qc.invalidateQueries({ queryKey: ['cohorts'] });
      void qc.invalidateQueries({ queryKey: ['cohort-matrix'] });
      void qc.invalidateQueries({ queryKey: ['pair-math'] });
      void qc.invalidateQueries({ predicate: (q) => q.queryKey.includes('similar') });
    },
  });
};

export const useCohortMatrix = (rank: number | null) =>
  useQuery({ queryKey: ['cohort-matrix', rank], queryFn: () => similarityApi.cohort(rank!), enabled: rank != null, staleTime: 5 * 60_000 });

export const usePairMath = (a: number | null, b: number | null) =>
  useQuery({ queryKey: ['pair-math', a, b], queryFn: () => similarityApi.pair(a!, b!), enabled: a != null && b != null, staleTime: 5 * 60_000 });

/** For the jar versions a plan forces: other repositories already forcing them on the same Spring. */
export const useForcedElsewhere = (id: number, springBoot: string | null, jars: { packageName: string; toVersion: string }[]) =>
  useQuery({
    queryKey: [...keys.project(id), 'forced-elsewhere', springBoot, jars],
    queryFn: () => jarApi.forcedElsewhere(id, springBoot, jars),
    enabled: jars.length > 0,
    staleTime: 10 * 60_000,
    placeholderData: keepPreviousData,
  });

export const useRollup = (scope: RollupScope | null) =>
  useQuery({ queryKey: ['jar-rollup', scope], queryFn: () => rollupApi.versions(scope!), enabled: !!scope, staleTime: 5 * 60_000 });

export const useRollupDetail = (scope: RollupScope | null, version: string | null) =>
  useQuery({ queryKey: ['jar-rollup-detail', scope, version], queryFn: () => rollupApi.detail(scope!, version!), enabled: !!scope && !!version, staleTime: 5 * 60_000 });

/** The breakdown tree of each of these versions (one request per version, cached). */
export const useRollupBreakdowns = (scope: RollupScope, versions: string[]) =>
  useQueries({
    queries: versions.map((v) => ({ queryKey: ['jar-rollup-breakdown', scope, v], queryFn: () => rollupApi.breakdown(scope, v), staleTime: 5 * 60_000 })),
  });

export const useJarCatalog = () => useQuery({ queryKey: ['jar-catalog'], queryFn: explorerApi.catalog, staleTime: 5 * 60_000 });

export const useJarTree = (coordinate: string | null, version: string | null) =>
  useQuery({
    queryKey: ['jar-tree', coordinate, version],
    queryFn: () => explorerApi.tree(coordinate!, version),
    enabled: !!coordinate,
    staleTime: 5 * 60_000,
    placeholderData: keepPreviousData,
  });

export const useJarLandscape = (coordinate: string | null) =>
  useQuery({ queryKey: ['jar-landscape', coordinate], queryFn: () => explorerApi.landscape(coordinate!), enabled: !!coordinate, staleTime: 5 * 60_000 });

export const useJarCompare = (coordinate: string | null, versions: string[]) =>
  useQuery({
    queryKey: ['jar-compare', coordinate, versions],
    queryFn: () => explorerApi.compare(coordinate!, versions),
    enabled: !!coordinate && versions.length > 0,
    staleTime: 5 * 60_000,
    placeholderData: keepPreviousData,
  });

/** Fetches unknown jar versions from Snyk's database, then reloads everything that shows vulnerabilities. */
export const useFetchMissingSnyk = () => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: explorerApi.fetchMissing,
    onSuccess: () => {
      for (const k of ['jar-tree', 'jar-landscape', 'jar-compare', 'jar-rollup', 'jar-rollup-detail', 'snyk-versions']) void qc.invalidateQueries({ queryKey: [k] });
    },
  });
};

export const useJarSuggest = (q: string) =>
  useQuery({ queryKey: ['jar-suggest', q], queryFn: () => jarApi.suggest(q), enabled: q.trim().length >= 2, staleTime: 5 * 60_000 });

export const useJarVersions = (coordinate: string | null) =>
  useQuery({ queryKey: ['jar-versions', coordinate], queryFn: () => jarApi.versions(coordinate!), enabled: !!coordinate, staleTime: 5 * 60_000 });

export const useJarSearch = (coordinate: string | null, version: string, forcedOnly: boolean) =>
  useQuery({
    queryKey: ['jar-search', coordinate, version, forcedOnly],
    queryFn: () => jarApi.search(coordinate!, version, forcedOnly),
    enabled: !!coordinate,
    staleTime: 5 * 60_000,
  });

export const useSnykVersions = (coordinate: string | null, versions: string[]) =>
  useQuery({
    queryKey: ['snyk-versions', coordinate, versions],
    queryFn: () => snykVersionsApi.stored(coordinate!, versions),
    enabled: !!coordinate && versions.length > 0,
    staleTime: 60_000,
  });

/** Fetches the versions from Snyk's vulnerability database (security.snyk.io) and stores them. */
export const useRefreshSnykVersions = () => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ coordinate, versions }: { coordinate: string; versions: string[] }) => snykVersionsApi.refresh(coordinate, versions),
    onSuccess: (_d, v) => void qc.invalidateQueries({ queryKey: ['snyk-versions', v.coordinate] }),
  });
};

export const useUnusedDependencies = (id: number) =>
  useQuery({
    queryKey: [...keys.project(id), 'unused-dependencies'],
    queryFn: () => usageApi.get(id),
    refetchInterval: (q) =>
      q.state.data?.status === 'RUNNING' || q.state.data?.findings.some((f) => f.proofStatus === 'QUEUED' || f.proofStatus === 'RUNNING') ? 5000 : false,
  });

export const useRunDependencyAnalysis = (id: number) => {
  const qc = useQueryClient();
  return useMutation({ mutationFn: () => usageApi.run(id), onSuccess: () => void qc.invalidateQueries({ queryKey: [...keys.project(id), 'unused-dependencies'] }) });
};

export const useProveRemoval = (id: number) => {
  const qc = useQueryClient();
  return useMutation({ mutationFn: (findingId: number) => usageApi.prove(findingId), onSuccess: () => void qc.invalidateQueries({ queryKey: [...keys.project(id), 'unused-dependencies'] }) });
};

// ------------------------------------------------------------------------------------------- repository imports

export const useImports = () =>
  useQuery({
    queryKey: ['imports'],
    queryFn: importApi.list,
    refetchInterval: (q) => (q.state.data?.some((j) => j.status === 'QUEUED' || j.status === 'RUNNING') ? 3000 : false),
  });

export const useImportTooling = () => useQuery({ queryKey: ['imports', 'tooling'], queryFn: importApi.tooling, staleTime: 300_000 });

export const useStartImport = () => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (req: { kind: 'folder'; folder: string } | { kind: 'urls'; urls: string[]; token: string } | { kind: 'sheet'; file: File; token: string }) =>
      req.kind === 'folder' ? importApi.folder(req.folder) : req.kind === 'urls' ? importApi.urls(req.urls, req.token) : importApi.sheet(req.file, req.token),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['imports'] }),
  });
};

export const useRetryImport = () => {
  const qc = useQueryClient();
  return useMutation({ mutationFn: importApi.retry, onSuccess: () => qc.invalidateQueries({ queryKey: ['imports'] }) });
};

/** Replaces all data: every cached query is stale afterwards. */
export const useLoadData = () => {
  const qc = useQueryClient();
  return useMutation({ mutationFn: importApi.load, onSuccess: () => qc.invalidateQueries() });
};
