import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { advisorApi, compatibilityApi, inProgressApi, referenceApi, packageApi, verificationApi, planApi, portfolioApi, projectApi, trackedPlanApi, uploadApi, type IssueQuery } from '@/api/endpoints';
import type { AnalysisView, PortfolioFilter, UploadView } from '@/api/types';

/**
 * Data-access hooks. Components never call fetch directly; query keys are centralised here so invalidation
 * after a mutation is precise.
 */
export const keys = {
  portfolio: (f: PortfolioFilter) => ['portfolio', f] as const,
  project: (id: number) => ['project', id] as const,
  uploads: ['uploads'] as const,
  analyses: (projectId: number) => ['analyses', projectId] as const,
};

export const usePortfolioSummary = (f: PortfolioFilter) =>
  useQuery({ queryKey: [...keys.portfolio(f), 'summary'], queryFn: () => portfolioApi.summary(f), placeholderData: keepPreviousData });

export const usePortfolioProjects = (f: PortfolioFilter, sort: string, page: number, size: number) =>
  useQuery({
    queryKey: [...keys.portfolio(f), 'projects', sort, page, size],
    queryFn: () => portfolioApi.projects(f, sort, page, size),
    placeholderData: keepPreviousData,
  });

export const usePortfolioTrend = (f: PortfolioFilter) =>
  useQuery({ queryKey: [...keys.portfolio(f), 'trend'], queryFn: () => portfolioApi.trend(f), placeholderData: keepPreviousData });

export const usePortfolioByType = (f: PortfolioFilter) =>
  useQuery({ queryKey: [...keys.portfolio(f), 'by-type'], queryFn: () => portfolioApi.byType(f), placeholderData: keepPreviousData });

export const usePortfolioHotspots =(f: PortfolioFilter, limit = 5000) =>
  useQuery({
    queryKey: [...keys.portfolio(f), 'hotspots', limit],
    queryFn: () => portfolioApi.hotspots(f, limit),
    placeholderData: keepPreviousData,
  });

/** All project names for pickers (portfolio is ~200 projects, one request is fine). */
export const useProjectDirectory = () =>
  useQuery({
    queryKey: ['project-directory'],
    queryFn: () => portfolioApi.projects({}, 'name', 0, 500),
    staleTime: 60_000,
    select: (page) => page.items.map((p) => ({ id: p.id, slug: p.slug })),
  });

export const useProject = (id: number) =>
  useQuery({ queryKey: keys.project(id), queryFn: () => projectApi.get(id) });

export const useProjectIssues = (id: number, q: IssueQuery) =>
  useQuery({
    queryKey: [...keys.project(id), 'issues', q],
    queryFn: () => projectApi.issues(id, q),
    placeholderData: keepPreviousData,
  });

export const useProjectSnapshots = (id: number) =>
  useQuery({ queryKey: [...keys.project(id), 'snapshots'], queryFn: () => projectApi.snapshots(id) });

/** The repository's vulnerabilities as a few grouped solutions (Boot bump, release trains, parent upgrades). */
export const useFixPlan = (id: number) =>
  useQuery({ queryKey: [...keys.project(id), 'fix-plan'], queryFn: () => projectApi.fixPlan(id), staleTime: 60_000 });

/** What each Java and Spring Boot choice would fix. */
export const useUpgradeScenarios = (id: number) =>
  useQuery({ queryKey: [...keys.project(id), 'scenarios'], queryFn: () => projectApi.scenarios(id), staleTime: 60_000 });

/** Saves the Java decision; plans, analyses and proofs are then judged against it. */
export const usePlanJava = (id: number) => {
  const qc = useQueryClient();
  const scenariosKey = [...keys.project(id), 'scenarios'];
  return useMutation({
    mutationFn: (release: number | null) => projectApi.planJava(id, release),
    // Optimistic: the choice shows at once and never flips back while the save is in flight.
    onMutate: async (release) => {
      await qc.cancelQueries({ queryKey: scenariosKey });
      const previous = qc.getQueryData<import('@/api/types').UpgradeScenarios>(scenariosKey);
      if (previous) qc.setQueryData(scenariosKey, { ...previous, javaTarget: release });
      return { previous };
    },
    onError: (_e, _r, ctx) => {
      if (ctx?.previous) qc.setQueryData(scenariosKey, ctx.previous);
    },
    onSuccess: () => {
      // Plans are keyed by their own scenario, so only what is judged against the saved target is refreshed.
      const stable = new Set(['scenarios', 'fix-plan', 'change-risk', 'peer-evidence', 'similar']);
      void qc.invalidateQueries({ predicate: (q) => q.queryKey[0] === 'project' && q.queryKey[1] === id && !stable.has(String(q.queryKey[2])) });
      void qc.invalidateQueries({ queryKey: keys.analyses(id) });
      void qc.invalidateQueries({ queryKey: ['analysis'] });
    },
  });
};

/** The fix plan within the team's decisions. */
export const useScenarioPlan = (id: number, scenario: import('@/api/types').Scenario | null) =>
  useQuery({
    queryKey: [...keys.project(id), 'fix-plan', scenario],
    queryFn: () => projectApi.fixPlan(id, scenario!),
    enabled: !!scenario,
    staleTime: 60_000,
    // While a binary check of a step runs, its verdict lands in the plan.
    refetchInterval: (q) =>
      q.state.data?.solutions.some((s) => s.verification.status === 'QUEUED' || s.verification.status === 'RUNNING') ? 4000 : false,
    placeholderData: keepPreviousData,
  });

/** Code usage and related settings of the jars a set of changes touches (stable while the jar list is). */
export const useChangeRisk = (id: number, jars: { packageName: string; version: string }[]) =>
  useQuery({
    queryKey: [...keys.project(id), 'change-risk', jars],
    queryFn: async () => {
      const chunks: (typeof jars)[] = [];
      for (let i = 0; i < jars.length; i += 80) chunks.push(jars.slice(i, i + 80));
      return (await Promise.all(chunks.map((c) => projectApi.changeRisk(id, c)))).flat();
    },
    enabled: jars.length > 0,
    staleTime: 10 * 60_000,
  });

/** Polls while any analysis in the plan is still running, then stops. */
export const useUpgradePlan = (id: number) =>
  useQuery({
    queryKey: [...keys.project(id), 'upgrades'],
    queryFn: () => projectApi.upgrades(id),
    refetchInterval: (query) =>
      query.state.data?.some((r) => r.analysisStatus === 'QUEUED' || r.analysisStatus === 'RUNNING') ? 3000 : false,
  });

export const useUpgradeImpacts = (rows: { packageName: string; fromVersion: string; toVersion: string }[]) =>
  useQuery({
    queryKey: ['impacts', rows],
    // The batch endpoint takes at most 200 changes per call.
    queryFn: async () => {
      const chunks = [];
      for (let i = 0; i < rows.length; i += 200) chunks.push(rows.slice(i, i + 200));
      return (await Promise.all(chunks.map((c) => packageApi.impacts(c)))).flat();
    },
    enabled: rows.length > 0,
    staleTime: 10 * 60_000,
  });

export const usePackageImpact = (packageName: string, from: string, to: string, enabled: boolean) =>
  useQuery({
    queryKey: ['impact', packageName, from, to],
    queryFn: () => packageApi.impact(packageName, from, to),
    enabled,
    staleTime: 10 * 60_000,
  });

export const useVersionCandidates = (packageName: string, current: string, enabled: boolean) =>
  useQuery({
    queryKey: ['versions', packageName, current],
    queryFn: () => packageApi.versions(packageName, current),
    enabled,
    staleTime: 10 * 60_000,
  });

export const useSourceSnippet = (projectId: number, path: string, line: number, context = 6) =>
  useQuery({
    queryKey: ['source', projectId, path, line, context],
    queryFn: () => projectApi.source(projectId, path, line, context),
    staleTime: 5 * 60_000,
    retry: false,
  });

export const useIntelligenceSources = () =>
  useQuery({ queryKey: ['sources'], queryFn: packageApi.sources, staleTime: Infinity });

const isActive = (a: AnalysisView) => a.status === 'QUEUED' || a.status === 'RUNNING';

export const useAnalyses = (projectId: number) =>
  useQuery({
    queryKey: keys.analyses(projectId),
    queryFn: () => compatibilityApi.list(projectId),
    refetchInterval: (q) => (q.state.data?.some(isActive) ? 3000 : false),
  });

export const useAnalysisDetail = (id: number) =>
  useQuery({
    queryKey: ['analysis', id],
    queryFn: () => compatibilityApi.detail(id),
    refetchInterval: (q) => (q.state.data && isActive(q.state.data.analysis) ? 3000 : false),
  });

export function useRequestAnalysis(projectId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { packageName: string; fromVersion: string; toVersion: string; force?: boolean }) =>
      compatibilityApi.request(projectId, v.packageName, v.fromVersion, v.toVersion, v.force),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.project(projectId) });
      void client.invalidateQueries({ queryKey: keys.analyses(projectId) });
    },
  });
}

export function useRequestPlanAnalysis(projectId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => compatibilityApi.requestPlan(projectId),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.project(projectId) });
      void client.invalidateQueries({ queryKey: keys.analyses(projectId) });
    },
  });
}

export function useConfigureProject(projectId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: { localPath?: string | null; javaRelease?: number | null }) => projectApi.configure(projectId, body),
    onSuccess: () => void client.invalidateQueries({ queryKey: keys.project(projectId) }),
  });
}

export function useIssueTriage(projectId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { issueId: number; ignore: boolean }) =>
      v.ignore ? projectApi.ignoreIssue(v.issueId) : projectApi.unignoreIssue(v.issueId),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.project(projectId) });
      void client.invalidateQueries({ queryKey: ['portfolio'] });
    },
  });
}

const uploadInFlight = (u: UploadView) => u.status === 'RECEIVED' || u.status === 'PARSING';

export const useUploads = () =>
  useQuery({
    queryKey: keys.uploads,
    queryFn: uploadApi.list,
    refetchInterval: (q) => (q.state.data?.some(uploadInFlight) ? 1500 : false),
  });

export function useUploadReport() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { file: File; project?: string }) => uploadApi.upload(v.file, v.project),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.uploads });
      void client.invalidateQueries({ queryKey: ['portfolio'] });
      void client.invalidateQueries({ queryKey: ['project-directory'] });
    },
  });
}

export const useRemediationPlan = (request: import('@/api/types').PlanRequest) =>
  useQuery({
    queryKey: ['plan', request],
    queryFn: () => planApi.plan(request),
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  });

export const useTrackedPlans = () => useQuery({ queryKey: ['tracked-plans'], queryFn: trackedPlanApi.list });

export const useTrackedPlan = (id: number) =>
  useQuery({ queryKey: ['tracked-plan', id], queryFn: () => trackedPlanApi.detail(id) });

/** All tracked-plan mutations refresh both the list and the open plan. */
export function useTrackedPlanActions(id?: number) {
  const client = useQueryClient();
  const invalidate = () => {
    void client.invalidateQueries({ queryKey: ['tracked-plans'] });
    if (id) void client.invalidateQueries({ queryKey: ['tracked-plan', id] });
  };
  return {
    save: useMutation({
      mutationFn: (v: { name: string; request: import('@/api/types').PlanRequest }) => trackedPlanApi.save(v.name, v.request),
      onSuccess: invalidate,
    }),
    setStatus: useMutation({
      mutationFn: (v: { itemId: number; status: import('@/api/types').ItemStatus }) => trackedPlanApi.setStatus(id!, v.itemId, v.status),
      onSuccess: invalidate,
    }),
    refresh: useMutation({ mutationFn: () => trackedPlanApi.refresh(id!), onSuccess: invalidate }),
    replan: useMutation({ mutationFn: () => trackedPlanApi.replan(id!), onSuccess: invalidate }),
    archive: useMutation({ mutationFn: () => trackedPlanApi.archive(id!), onSuccess: invalidate }),
  };
}

/** Whether the local Claude Code CLI is installed and signed in. */
export const useAgentStatus = () =>
  useQuery({ queryKey: ['advisor', 'status'], queryFn: advisorApi.status, staleTime: 30_000 });

/** Claude reviews of a repository's fix plan; polls while one is queued or running. */
export const usePlanReviews = (projectId: number) =>
  useQuery({
    queryKey: ['advisor', 'reviews', projectId],
    queryFn: () => advisorApi.reviews(projectId),
    refetchInterval: (q) => (q.state.data?.some((r) => r.status === 'QUEUED' || r.status === 'RUNNING') ? 4000 : false),
  });

export const useStartReview = (projectId: number) => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (scope: import('@/api/types').ReviewScope) => advisorApi.start(projectId, scope),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['advisor', 'reviews', projectId] }),
  });
};

/** Twin-app checks and sandbox builds of a repository's steps; polls while one is running. */
export const useVerifications = (projectId: number) =>
  useQuery({
    queryKey: ['verifications', projectId],
    queryFn: () => verificationApi.list(projectId),
    refetchInterval: (q) => (q.state.data?.some((r) => r.status === 'QUEUED' || r.status === 'RUNNING') ? 4000 : false),
  });

export const useStartVerification = (projectId: number) => {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ groupId, kind, scenario }: { groupId: string; kind: import('@/api/types').VerificationKind; scenario?: import('@/api/types').Scenario }) =>
      verificationApi.start(projectId, groupId, kind, scenario),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['verifications', projectId] }),
  });
};

/** Which repositories are in progress (sidebar, tables, repository page). */
export const useInProgressMarks = () => useQuery({ queryKey: ['in-progress', 'marks'], queryFn: inProgressApi.marks });

/** Monitoring board; refreshes while a review or a proof is running. */
export const useInProgressBoard = () =>
  useQuery({
    queryKey: ['in-progress', 'board'],
    queryFn: inProgressApi.board,
    refetchInterval: (q) =>
      q.state.data?.some((c) => c.proofs.running > 0 || c.review?.status === 'RUNNING' || c.review?.status === 'QUEUED') ? 5000 : false,
  });

export const useInProgressActions = () => {
  const qc = useQueryClient();
  const refresh = () => qc.invalidateQueries({ queryKey: ['in-progress'] });
  const mark = useMutation({
    mutationFn: ({ projectId, note }: { projectId: number; note: string | null }) => inProgressApi.mark(projectId, note),
    onSuccess: refresh,
  });
  const unmark = useMutation({ mutationFn: (projectId: number) => inProgressApi.unmark(projectId), onSuccess: refresh });
  return { mark, unmark };
};

/** Portfolio compatibility matrix; polls while a reference app is queued or running. */
export const useReferenceMatrix = () =>
  useQuery({
    queryKey: ['reference-matrix'],
    queryFn: referenceApi.matrix,
    staleTime: 60_000,
    refetchInterval: (q) =>
      q.state.data?.references.some((r) => r.latest && (r.latest.status === 'QUEUED' || r.latest.status === 'RUNNING')) ? 5000 : false,
  });

export const useReferenceActions = () => {
  const qc = useQueryClient();
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['reference-matrix'] });
    qc.invalidateQueries({ queryKey: ['reference-coverage'] });
  };
  const run = useMutation({ mutationFn: (key: string) => referenceApi.run(key), onSuccess: refresh });
  const runAll = useMutation({ mutationFn: referenceApi.runAll, onSuccess: refresh });
  return { run, runAll };
};

/** Which of a repository's steps a reference app has already proven. */
export const useReferenceCoverage = (projectId: number, scenario?: import('@/api/types').Scenario | null) =>
  useQuery({
    queryKey: ['reference-coverage', projectId, scenario ?? null],
    queryFn: () => referenceApi.coverage(projectId, scenario ?? undefined),
    enabled: scenario !== null,
    staleTime: 60_000,
  });
