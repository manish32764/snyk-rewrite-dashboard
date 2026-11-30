import { http, toQuery } from './httpClient';
import type {
  AnalysisDetail,
  AnalysisView,
  BuildTool,
  IssueStatus,
  IssueType,
  IssueView,
  PackageHotspot,
  Page,
  PortfolioFilter,
  PortfolioSummary,
  ProjectDetail,
  ProjectRow,
  Severity,
  SeverityCounts,
  SnapshotView,
  SourceSnippet,
  TrendPoint,
  UpgradeImpact,
  AgentStatus,
  PlanReview,
  RepoFixPlan,
  ReviewScope,
  UpgradePlanRow,
  UploadView,
  VersionCandidate,
} from './types';

const filterQuery = (f: PortfolioFilter, extra: Record<string, string | number | undefined> = {}) =>
  toQuery({
    search: f.search,
    projectIds: f.projectIds,
    buildTool: f.buildTool,
    minSeverity: f.minSeverity,
    ...extra,
  });

/** Portfolio (dashboard) read models. */
export const portfolioApi = {
  summary: (f: PortfolioFilter) => http.get<PortfolioSummary>(`/portfolio/summary${filterQuery(f)}`),
  projects: (f: PortfolioFilter, sort: string, page: number, size: number) =>
    http.get<Page<ProjectRow>>(`/portfolio/projects${filterQuery(f, { sort, page, size })}`),
  trend: (f: PortfolioFilter) => http.get<TrendPoint[]>(`/portfolio/trend${filterQuery(f)}`),
  byType: (f: PortfolioFilter) =>
    http.get<{ type: 'DEPENDENCY' | 'CODE'; open: SeverityCounts }[]>(`/portfolio/by-type${filterQuery(f)}`),
  hotspots: (f: PortfolioFilter, limit = 5000) =>
    http.get<PackageHotspot[]>(`/portfolio/hotspots${filterQuery(f, { limit })}`),
};

export interface IssueQuery {
  status?: IssueStatus;
  type?: IssueType;
  severity?: Severity;
  search?: string;
  page: number;
  size: number;
}

export const projectApi = {
  get: (id: number) => http.get<ProjectDetail>(`/projects/${id}`),
  configure: (id: number, body: { localPath?: string | null; javaRelease?: number | null; buildTool?: BuildTool }) =>
    http.patch<ProjectDetail>(`/projects/${id}`, body),
  issues: (id: number, q: IssueQuery) => http.get<Page<IssueView>>(`/projects/${id}/issues${toQuery({ ...q })}`),
  snapshots: (id: number) => http.get<SnapshotView[]>(`/projects/${id}/snapshots`),
  upgrades: (id: number) => http.get<UpgradePlanRow[]>(`/projects/${id}/upgrades`),
  fixPlan: (id: number, scenario?: import('./types').Scenario) =>
    http.get<RepoFixPlan>(`/projects/${id}/fix-plan${scenario ? toQuery({ java: scenario.java, boot: scenario.boot ?? undefined }) : ''}`),
  fixPlanRecipeUrl: (id: number, scope: 'CURRENT_LINES' | 'ALL', scenario?: import('./types').Scenario, skip?: string[]) => {
    const q = new URLSearchParams({ scope });
    if (scenario) {
      q.set('java', String(scenario.java));
      if (scenario.boot) q.set('boot', scenario.boot);
    }
    skip?.forEach((s) => q.append('skip', s));
    return `/api/projects/${id}/fix-plan/rewrite.yml?${q.toString()}`;
  },
  planJava: (id: number, release: number | null) => http.put<ProjectDetail>(`/projects/${id}/target-java`, { release }),
  scenarios: (id: number) => http.get<import('./types').UpgradeScenarios>(`/projects/${id}/upgrade-scenarios`),
  changeRisk: (id: number, jars: { packageName: string; version: string }[]) =>
    http.post<import('./types').JarRisk[]>(`/projects/${id}/change-risk`, jars),
  rewriteRecipeUrl: (id: number, selection: 'SAFE' | 'SAFE_AND_REVIEW' | 'ALL') =>
    `/api/projects/${id}/rewrite.yml${toQuery({ selection })}`,
  source: (id: number, path: string, line: number, context = 6) =>
    http.get<SourceSnippet>(`/projects/${id}/source${toQuery({ path, line, context })}`),
  ignoreIssue: (issueId: number) => http.post<void>(`/issues/${issueId}/ignore`),
  unignoreIssue: (issueId: number) => http.post<void>(`/issues/${issueId}/unignore`),
};

export const compatibilityApi = {
  request: (projectId: number, packageName: string, fromVersion: string, toVersion: string, force = false) =>
    http.post<AnalysisView>(`/projects/${projectId}/compatibility`, { packageName, fromVersion, toVersion, force }),
  requestPlan: (projectId: number) => http.post<AnalysisView[]>(`/projects/${projectId}/compatibility/plan`),
  list: (projectId: number) => http.get<AnalysisView[]>(`/projects/${projectId}/compatibility`),
  detail: (id: number) => http.get<AnalysisDetail>(`/compatibility/${id}`),
};

export const packageApi = {
  impact: (packageName: string, from: string, to: string) =>
    http.get<UpgradeImpact>(`/packages/impact${toQuery({ packageName, from, to })}`),
  impacts: (requests: { packageName: string; fromVersion: string; toVersion: string }[]) =>
    http.post<UpgradeImpact[]>('/packages/impact/batch', requests),
  versions: (packageName: string, current: string) =>
    http.get<VersionCandidate[]>(`/packages/versions${toQuery({ packageName, current })}`),
  sources: () => http.get<string[]>('/intelligence/sources'),
};

export const uploadApi = {
  list: () => http.get<UploadView[]>('/uploads'),
  get: (id: number) => http.get<UploadView>(`/uploads/${id}`),
  upload: (file: File, project?: string) => {
    const form = new FormData();
    form.append('file', file);
    if (project) form.append('project', project);
    return http.upload<UploadView>('/uploads', form);
  },
};

export const planApi = {
  plan: (request: import('./types').PlanRequest) => http.post<import('./types').PlanView>('/plan', request),
};

export const trackedPlanApi = {
  save: (name: string, request: import('./types').PlanRequest) =>
    http.post<import('./types').TrackedPlanSummary>('/plans', { name, request }),
  list: () => http.get<import('./types').TrackedPlanSummary[]>('/plans'),
  detail: (id: number) => http.get<import('./types').TrackedPlanDetail>(`/plans/${id}`),
  setStatus: (id: number, itemId: number, status: import('./types').ItemStatus) =>
    http.patch<import('./types').TrackedPlanSummary>(`/plans/${id}/items/${itemId}`, { status }),
  refresh: (id: number) => http.post<import('./types').TrackedPlanSummary>(`/plans/${id}/refresh`),
  replan: (id: number) => http.post<import('./types').TrackedPlanSummary>(`/plans/${id}/replan`),
  archive: (id: number) => http.post<void>(`/plans/${id}/archive`),
};

export const advisorApi = {
  status: () => http.get<AgentStatus>('/advisor/status'),
  reviews: (projectId: number) => http.get<PlanReview[]>(`/projects/${projectId}/reviews`),
  start: (projectId: number, scope: ReviewScope) => http.post<PlanReview>(`/projects/${projectId}/reviews`, { scope }),
};

export const verificationApi = {
  list: (projectId: number) => http.get<import('./types').VerificationRun[]>(`/projects/${projectId}/verifications`),
  start: (projectId: number, groupId: string, kind: import('./types').VerificationKind, scenario?: import('./types').Scenario) =>
    http.post<import('./types').VerificationRun>(`/projects/${projectId}/verifications`, { groupId, kind, ...scenario }),
};

export const inProgressApi = {
  marks: () => http.get<import('./types').InProgressMark[]>('/in-progress/marks'),
  board: () => http.get<import('./types').InProgressCard[]>('/in-progress'),
  mark: (projectId: number, note: string | null) => http.put<void>(`/projects/${projectId}/in-progress`, { note }),
  unmark: (projectId: number) => http.delete<void>(`/projects/${projectId}/in-progress`),
};

export const referenceApi = {
  matrix: () => http.get<import('./types').ReferenceMatrix>('/reference-matrix'),
  run: (key: string) => http.post<import('./types').ReferenceRun>(`/reference-matrix/${encodeURIComponent(key)}/runs`),
  runAll: () => http.post<import('./types').ReferenceRun[]>('/reference-matrix/runs'),
  coverage: (projectId: number, scenario?: import('./types').Scenario) =>
    http.get<Record<string, import('./types').ReferenceCoverage>>(
      `/projects/${projectId}/reference-coverage${scenario ? toQuery({ java: scenario.java, boot: scenario.boot ?? undefined }) : ''}`,
    ),
};
