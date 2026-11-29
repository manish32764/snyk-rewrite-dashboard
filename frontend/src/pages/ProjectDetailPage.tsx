import { Code2, ExternalLink, FileSpreadsheet, GitBranch, FlaskConical, FolderOpen, History, Layers, ListChecks, Route, Search, Settings2, ShieldAlert, Sparkles, Wand2, Wrench } from 'lucide-react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import type { IssueStatus, IssueType, Severity, UpgradePlanRow } from '@/api/types';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Select, TextInput } from '@/components/atoms/Field';
import { DataTable } from '@/components/molecules/DataTable';
import { SeverityHeader, SeverityStrip } from '@/components/molecules/SeverityStrip';
import { Drawer } from '@/components/molecules/Drawer';
import { ActionBuckets } from '@/components/organisms/ActionBuckets';
import { rememberProject } from '@/hooks/useRecentProjects';
import { useUrlParam } from '@/hooks/useUrlParam';
import { bucketOf, countBuckets, type BucketFilter } from '@/lib/upgradeBuckets';
import { Tabs } from '@/components/molecules/Tabs';
import { VerdictBadge } from '@/components/molecules/VerdictBadge';
import { VersionChange } from '@/components/molecules/VersionChange';
import { DependencyImpactTable } from '@/components/organisms/DependencyImpactTable';
import { InProgressToggle } from '@/components/molecules/InProgressToggle';
import { FixPlanView } from '@/components/organisms/FixPlanView';
import { UpgradePlanner } from '@/components/organisms/UpgradePlanner';
import { IssueTable } from '@/components/organisms/IssueTable';
import { SnykCodeView } from '@/components/organisms/SnykCodeView';
import { ChangeSetsView } from '@/components/organisms/ChangeSetsView';
import { useChangeSets, useCodeIssues } from '@/hooks/decisions';
import { upgradeWorkbookUrl } from '@/api/decisions';
import { useDependencyImpact } from '@/hooks/useDependencyImpact';
import { UpgradeImpactPanel } from '@/components/organisms/UpgradeImpactPanel';
import { UpgradePlanTable, impactKey } from '@/components/organisms/UpgradePlanTable';
import { VersionExplorer } from '@/components/organisms/VersionExplorer';
import { PageLayout } from '@/components/templates/PageLayout';
import {
  useAnalyses,
  useConfigureProject,
  useIssueTriage,
  usePackageImpact,
  useProject,
  useProjectIssues,
  useProjectSnapshots,
  useRequestAnalysis,
  useRequestPlanAnalysis,
  useUpgradeImpacts,
  useFixPlan,
  useUpgradePlan,
  useVersionCandidates,
} from '@/hooks/queries';
import { formatDate, formatNumber, formatPercent } from '@/lib/format';
import { totalOf } from '@/lib/severity';
import { repositoriesLink } from '@/hooks/useRepositoriesLink';
import styles from './ProjectDetailPage.module.css';

const TAB_TITLES: Record<string, string> = {
  code: 'Snyk findings · Code',
  upgrades: "Snyk findings · Snyk's jar upgrades",
  issues: 'Snyk findings · All issues',
  changes: 'Code changes',
  roadmap: 'Evidence · Roadmap & Claude review',
  impact: 'Evidence · Dependency impact',
  analyses: 'Evidence · Compatibility checks',
  history: 'Evidence · Scan history',
  settings: 'Settings',
};

/**
 * Four places, one job each: decide (planner), see what Snyk found and recommends, get the code changes, look at
 * the evidence behind a decision. Sub-views keep their own URL value so old links still work.
 */
type TabKey = 'fixes' | 'code' | 'upgrades' | 'issues' | 'changes' | 'roadmap' | 'impact' | 'analyses' | 'history' | 'settings';
type Area = 'fixes' | 'snyk' | 'changes' | 'evidence' | 'settings';
const AREA: Record<TabKey, Area> = {
  fixes: 'fixes',
  code: 'snyk',
  upgrades: 'snyk',
  issues: 'snyk',
  changes: 'changes',
  roadmap: 'evidence',
  impact: 'evidence',
  analyses: 'evidence',
  history: 'evidence',
  settings: 'settings',
};
const FIRST: Record<Area, TabKey> = { fixes: 'fixes', snyk: 'code', changes: 'changes', evidence: 'analyses', settings: 'settings' };

export function ProjectDetailPage() {
  const id = Number(useParams().id);
  const [tab, setTab] = useUrlParam<TabKey>('tab', 'fixes');
  const [show, setShow] = useUrlParam<BucketFilter>('show', 'all');
  const [, setParams] = useSearchParams();
  const project = useProject(id);
  const plan = useUpgradePlan(id);
  const fixPlan = useFixPlan(id);
  const p = project.data?.summary;
  const codeIssues = useCodeIssues(id);
  const changeSets = useChangeSets(id);
  const area = AREA[tab] ?? 'fixes';
  const counts = useMemo(() => countBuckets(plan.data ?? []), [plan.data]);

  const slug = p?.slug;
  useEffect(() => {
    if (slug) rememberProject({ id, slug });
  }, [id, slug]);

  /** A next-step card always lands on the per-jar upgrade table, filtered. One URL update keeps tab and filter in step. */
  const showBucket = (next: BucketFilter) => setParams(next === 'all' ? { tab: 'upgrades' } : { tab: 'upgrades', show: next }, { replace: true });

  return (
    <PageLayout
      trail={[
        { label: 'Repositories', to: repositoriesLink() },
        { label: p?.slug ?? 'Repository', to: tab === 'fixes' ? undefined : `/projects/${id}` },
        ...(tab === 'fixes' ? [] : [{ label: TAB_TITLES[tab] ?? tab }]),
      ]}
      title={p?.slug ?? 'Repository'}
      description={
        project.data && (
          <span className={styles.meta}>
            {p?.buildTool !== 'UNKNOWN' && <Badge>{p?.buildTool.toLowerCase()}</Badge>}
            {p?.javaRelease && <Badge tone="brand">Java {p.javaRelease}</Badge>}
            {project.data.resolvedWorkspace ? (
              <Badge tone="ok" icon={<FolderOpen size={11} />} title={project.data.resolvedWorkspace}>
                sources found
              </Badge>
            ) : (
              <Badge tone="warn" title="Set the local path in Settings so source and classpath introspection can run">
                sources not found
              </Badge>
            )}
            {p && <SeverityStrip counts={p.open} />}
            {p && (
              <span className={styles.facts}>
                {formatNumber(totalOf(p.open))} open · {formatNumber(p.resolved)} resolved ({formatPercent(p.resolutionRate)})
              </span>
            )}
            {project.data.sourceUrl && (
              <a href={project.data.sourceUrl} target="_blank" rel="noreferrer" className={styles.link}>
                GitHub <ExternalLink size={12} />
              </a>
            )}
          </span>
        )
      }
      actions={
        <>
          <InProgressToggle projectId={id} />
          <a href={upgradeWorkbookUrl(id)} download title="Every build change, jar change, code change, Snyk Code issue and open risk of this repository's upgrade, with its saved decisions">
            <Button icon={<FileSpreadsheet size={15} />}>Export to Excel</Button>
          </a>
          <Link to={`/plan?projects=${id}`}>
            <Button icon={<Route size={15} />}>
              Plan this repository
            </Button>
          </Link>
        </>
      }
    >

      <div>
        <Tabs<Area>
          items={[
            { key: 'fixes', label: 'Decide & plan', icon: <Sparkles size={15} /> },
            { key: 'snyk', label: 'Snyk findings', icon: <ShieldAlert size={15} />, count: p ? totalOf(p.open) : undefined },
            { key: 'changes', label: 'Code changes', icon: <Wand2 size={15} />, count: changeSets.data?.length || undefined },
            { key: 'evidence', label: 'Evidence', icon: <FlaskConical size={15} /> },
            { key: 'settings', label: 'Settings', icon: <Settings2 size={15} /> },
          ]}
          active={area}
          onChange={(a) => setTab(FIRST[a])}
        />
        {area === 'snyk' && (
          <div className={styles.subTabs}>
            <Tabs<TabKey>
              items={[
                { key: 'code', label: 'Code (Snyk Code)', icon: <Code2 size={14} />, count: codeIssues.data?.open },
                { key: 'upgrades', label: "Snyk's jar upgrades", icon: <Wrench size={14} />, count: plan.data?.length },
                { key: 'issues', label: 'All issues', icon: <ListChecks size={14} /> },
              ]}
              active={tab}
              onChange={setTab}
            />
          </div>
        )}
        {area === 'evidence' && (
          <div className={styles.subTabs}>
            <Tabs<TabKey>
              items={[
                { key: 'analyses', label: 'Compatibility checks', icon: <FlaskConical size={14} /> },
                { key: 'impact', label: 'Dependency impact', icon: <GitBranch size={14} /> },
                { key: 'roadmap', label: 'Roadmap & Claude review', icon: <Layers size={14} />, count: fixPlan.data?.solutions.length },
                { key: 'history', label: 'Scan history', icon: <History size={14} /> },
              ]}
              active={tab}
              onChange={setTab}
            />
          </div>
        )}
        {tab === 'fixes' && <UpgradePlanner projectId={id} onOpenRoadmap={() => setTab('roadmap')} onOpenChanges={() => setTab('changes')} />}
        {tab === 'code' && <SnykCodeView projectId={id} onOpenChanges={() => setTab('changes')} />}
        {tab === 'changes' && <ChangeSetsView projectId={id} />}
        {tab === 'roadmap' && <FixPlanView projectId={id} plan={fixPlan.data} loading={fixPlan.isLoading} />}
        {tab === 'upgrades' && <ActionBuckets counts={counts} active={show} loading={!plan.data} onSelect={showBucket} />}
        {tab === 'upgrades' && (
          <UpgradesTab projectId={id} rows={plan.data} loading={plan.isLoading} show={show} onShow={setShow} />
        )}
        {tab === 'impact' && <ImpactTab projectId={id} />}
        {tab === 'issues' && <IssuesTab projectId={id} />}
        {tab === 'analyses' && <AnalysesTab projectId={id} />}
        {tab === 'history' && <HistoryTab projectId={id} />}
        {tab === 'settings' && project.data && (
          <SettingsTab projectId={id} localPath={project.data.localPath} javaRelease={p?.javaRelease ?? null} workspace={project.data.resolvedWorkspace} />
        )}
      </div>
    </PageLayout>
  );
}

function UpgradesTab({ projectId, rows, loading, show, onShow }: {
  projectId: number;
  rows: UpgradePlanRow[] | undefined;
  loading: boolean;
  show: BucketFilter;
  onShow: (filter: BucketFilter) => void;
}) {
  const [query, setQuery] = useState('');
  const visible = useMemo(
    () =>
      rows?.filter(
        (r) => (show === 'all' || bucketOf(r) === show) && r.packageName.toLowerCase().includes(query.trim().toLowerCase()),
      ),
    [rows, show, query],
  );
  const navigate = useNavigate();
  const request = useRequestAnalysis(projectId);
  const requestAll = useRequestPlanAnalysis(projectId);
  const [exploring, setExploring] = useState<UpgradePlanRow | null>(null);
  const closeExplorer = useCallback(() => setExploring(null), []);

  const impactRequests = useMemo(
    () =>
      (rows ?? [])
        .filter((r) => r.targetVersion && r.ecosystem === 'maven')
        .slice(0, 200)
        .map((r) => ({ packageName: r.packageName, fromVersion: r.currentVersion, toVersion: r.targetVersion! })),
    [rows],
  );
  const impacts = useUpgradeImpacts(impactRequests);
  const impactMap = useMemo(
    () => new Map((impacts.data ?? []).map((i) => [impactKey(i.packageName, i.fromVersion, i.toVersion), i])),
    [impacts.data],
  );

  return (
    <div className={styles.stack}>
      <Card
        title="Upgrade plan"
        subtitle="From the latest report. Net vulns compare known vulnerabilities of both versions; compatibility runs jdeps, javap and source introspection."
        padded={false}
        actions={
          <Button variant="primary" icon={<ListChecks size={15} />} loading={requestAll.isPending} onClick={() => requestAll.mutate()}>
            Analyse all upgrades
          </Button>
        }
      >
        <div className={styles.filters}>
          <TextInput
            icon={<Search size={15} />}
            placeholder="Filter by package name…"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            aria-label="Filter upgrades by package name"
          />
          <Select<BucketFilter>
            aria-label="Filter by next step"
            value={show}
            onChange={(e) => onShow(e.target.value as BucketFilter)}
            options={[
              { value: 'all', label: 'All upgrades' },
              { value: 'safe', label: 'Safe to apply' },
              { value: 'review', label: 'Needs review' },
              { value: 'breaking', label: 'Will break' },
              { value: 'pending', label: 'Not analysed' },
            ]}
          />
          <span className={styles.count}>
            {visible?.length ?? 0} of {rows?.length ?? 0}
          </span>
        </div>
        <UpgradePlanTable
          empty={rows?.length ? 'No upgrades match this filter.' : undefined}
          rows={visible}
          loading={loading}
          impacts={impactMap}
          impactsLoading={impacts.isLoading}
          analysing={request.isPending}
          onAnalyse={(r) => request.mutate({ packageName: r.packageName, fromVersion: r.currentVersion, toVersion: r.targetVersion!, force: Boolean(r.analysisId) })}
          onOpenAnalysis={(analysisId) => navigate(`/analyses/${analysisId}`)}
          onExplore={setExploring}
        />
      </Card>
      {exploring && <ExploreDrawer projectId={projectId} row={exploring} onClose={closeExplorer} />}
    </div>
  );
}

function ExploreDrawer({ projectId, row, onClose }: { projectId: number; row: UpgradePlanRow; onClose: () => void }) {
  const [target, setTarget] = useState(row.targetVersion ?? '');
  const request = useRequestAnalysis(projectId);
  const navigate = useNavigate();
  const impact = usePackageImpact(row.packageName, row.currentVersion, target, Boolean(target));
  const versions = useVersionCandidates(row.packageName, row.currentVersion, row.ecosystem === 'maven');

  return (
    <Drawer
      onClose={onClose}
      title={
        <>
          {row.packageName} <VersionChange from={row.currentVersion} to={target || null} />
        </>
      }
      subtitle="Pick any newer version to see its vulnerability net gain or loss, then check whether it is compatible."
      actions={
        <>
          <Button variant="ghost" onClick={onClose}>
            Close
          </Button>
          <Button
            variant="primary"
            icon={<FlaskConical size={15} />}
            disabled={!target || target === row.currentVersion}
            loading={request.isPending}
            onClick={() =>
              request.mutate(
                { packageName: row.packageName, fromVersion: row.currentVersion, toVersion: target },
                { onSuccess: (a) => navigate(`/analyses/${a.id}`) },
              )
            }
          >
            Check compatibility of {target}
          </Button>
        </>
      }
    >
      <div className={styles.explore}>
        <UpgradeImpactPanel impact={impact.data} loading={impact.isLoading && Boolean(target)} />
        <VersionExplorer rows={versions.data} loading={versions.isLoading} recommended={row.targetVersion} onPick={setTarget} />
      </div>
    </Drawer>
  );
}

function IssuesTab({ projectId }: { projectId: number }) {
  const [status, setStatus] = useState<IssueStatus | ''>('OPEN');
  const [type, setType] = useState<IssueType | ''>('');
  const [severity, setSeverity] = useState<Severity | ''>('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const issues = useProjectIssues(projectId, {
    status: status || undefined,
    type: type || undefined,
    severity: severity || undefined,
    search: search || undefined,
    page,
    size: 50,
  });
  const triage = useIssueTriage(projectId);
  const reset = <T,>(set: (v: T) => void) => (v: T) => {
    setPage(0);
    set(v);
  };

  return (
    <Card padded={false}>
      <div className={styles.filters}>
        <TextInput placeholder="Search title, package, CVE, file…" value={search} onChange={(e) => reset(setSearch)(e.target.value)} />
        <Select<IssueStatus>
          value={status}
          placeholder="Any status"
          onChange={(e) => reset(setStatus)(e.target.value as IssueStatus | '')}
          options={[
            { value: 'OPEN', label: 'Open' },
            { value: 'RESOLVED', label: 'Resolved' },
            { value: 'IGNORED', label: 'Ignored' },
          ]}
        />
        <Select<IssueType>
          value={type}
          placeholder="Dependencies & code"
          onChange={(e) => reset(setType)(e.target.value as IssueType | '')}
          options={[
            { value: 'DEPENDENCY', label: 'Dependencies' },
            { value: 'CODE', label: 'Source code' },
          ]}
        />
        <Select<Severity>
          value={severity}
          placeholder="Any severity"
          onChange={(e) => reset(setSeverity)(e.target.value as Severity | '')}
          options={[
            { value: 'CRITICAL', label: 'Critical' },
            { value: 'HIGH', label: 'High' },
            { value: 'MEDIUM', label: 'Medium' },
            { value: 'LOW', label: 'Low' },
          ]}
        />
      </div>
      <IssueTable data={issues.data} loading={issues.isLoading} onPage={setPage} onTriage={(i, ignore) => triage.mutate({ issueId: i.id, ignore })} />
    </Card>
  );
}

function AnalysesTab({ projectId }: { projectId: number }) {
  const analyses = useAnalyses(projectId);
  const navigate = useNavigate();
  return (
    <Card padded={false}>
      <DataTable
        rows={analyses.data}
        loading={analyses.isLoading}
        rowKey={(a) => a.id}
        onRowClick={(a) => navigate(`/analyses/${a.id}`)}
        empty="No analyses yet - start one from the upgrade plan."
        columns={[
          { key: 'pkg', header: 'Package', render: (a) => <strong>{a.packageName}</strong> },
          { key: 'change', header: 'Change', render: (a) => <VersionChange from={a.fromVersion} to={a.toVersion} /> },
          { key: 'verdict', header: 'Verdict', render: (a) => <VerdictBadge status={a.status} verdict={a.verdict} /> },
          {
            key: 'findings',
            header: 'Findings',
            render: (a) => (
              <span className={styles.meta}>
                {(['BLOCKER', 'MAJOR', 'MINOR'] as const).map((k) =>
                  a.findingsBySeverity[k] ? (
                    <Badge key={k} tone={k === 'BLOCKER' ? 'bad' : k === 'MAJOR' ? 'warn' : 'neutral'}>
                      {a.findingsBySeverity[k]} {k.toLowerCase()}
                    </Badge>
                  ) : null,
                )}
              </span>
            ),
          },
          { key: 'confidence', header: 'Confidence', render: (a) => a.confidence?.toLowerCase() ?? '—' },
          { key: 'when', header: 'Requested', render: (a) => formatDate(a.requestedAt) },
        ]}
      />
    </Card>
  );
}

function HistoryTab({ projectId }: { projectId: number }) {
  const snapshots = useProjectSnapshots(projectId);
  return (
    <Card padded={false}>
      <DataTable
        rows={snapshots.data}
        loading={snapshots.isLoading}
        rowKey={(s) => s.id}
        columns={[
          { key: 'when', header: 'Scanned', render: (s) => formatDate(s.scannedAt) },
          { key: 'file', header: 'Report', render: (s) => s.fileName },
          { key: 'scope', header: 'Scope', render: (s) => [s.dependencies && 'dependencies', s.code && 'code'].filter(Boolean).join(' + ') },
          { key: 'observed', header: <SeverityHeader label="Observed" />, render: (s) => <SeverityStrip counts={s.observed} compact /> },
          { key: 'new', header: 'New', align: 'right', render: (s) => formatNumber(s.newIssues) },
          { key: 'resolved', header: 'Resolved', align: 'right', render: (s) => formatNumber(s.resolved) },
          { key: 'reopened', header: 'Reopened', align: 'right', render: (s) => formatNumber(s.reopened) },
        ]}
      />
    </Card>
  );
}

function SettingsTab({ projectId, localPath, javaRelease, workspace }: { projectId: number; localPath: string | null; javaRelease: number | null; workspace: string | null }) {
  const [path, setPath] = useState(localPath ?? '');
  const [java, setJava] = useState(javaRelease?.toString() ?? '');
  const save = useConfigureProject(projectId);
  return (
    <Card title="Analysis settings" subtitle="Where the sources live and which Java release the project must keep running on.">
      <div className={styles.form}>
        <label>
          <span>Local source path</span>
          <TextInput value={path} onChange={(e) => setPath(e.target.value)} placeholder={workspace ?? 'C:\\path\\to\\repository'} />
          <small>Currently resolved: {workspace ?? 'not found'}</small>
        </label>
        <label>
          <span>Java release (overrides build files)</span>
          <TextInput value={java} onChange={(e) => setJava(e.target.value.replace(/\D/g, ''))} placeholder="e.g. 8, 17, 21" />
        </label>
        <div>
          <Button variant="primary" loading={save.isPending} onClick={() => save.mutate({ localPath: path || null, javaRelease: java ? Number(java) : null })}>
            Save
          </Button>
          {save.isSuccess && <Badge tone="ok">saved</Badge>}
          {save.isError && <Badge tone="bad">{(save.error as Error).message}</Badge>}
        </div>
      </div>
    </Card>
  );
}

function ImpactTab({ projectId }: { projectId: number }) {
  const impact = useDependencyImpact(projectId);
  return (
    <Card
      title="Dependency impact"
      subtitle={`Every jar, your code, or Java-level problem that breaks under one of this project's upgrades (${impact.analysedUpgrades} non-compatible upgrades analysed). Click a row for the call hierarchy and fix.`}
      padded={false}
    >
      <DependencyImpactTable rows={impact.rows} loading={impact.loading} />
    </Card>
  );
}
