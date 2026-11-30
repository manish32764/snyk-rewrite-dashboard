import { Boxes, CheckCheck, Route, ShieldAlert, UploadCloud, Wrench } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { EmptyState } from '@/components/molecules/EmptyState';
import { StatTile } from '@/components/molecules/StatTile';
import { HotspotTable } from '@/components/organisms/HotspotTable';
import { OriginBreakdown } from '@/components/organisms/OriginBreakdown';
import { PortfolioFilterBar } from '@/components/organisms/PortfolioFilterBar';
import { PriorityList } from '@/components/organisms/PriorityList';
import { SeverityBreakdown } from '@/components/organisms/SeverityBreakdown';
import { SeverityTrendChart } from '@/components/organisms/SeverityTrendChart';
import { PageLayout } from '@/components/templates/PageLayout';
import {
  usePortfolioByType,
  usePortfolioHotspots,
  usePortfolioProjects,
  usePortfolioSummary,
  usePortfolioTrend,
  useProjectDirectory,
} from '@/hooks/queries';
import { usePortfolioFilter } from '@/hooks/usePortfolioFilter';
import { formatNumber, formatPercent, formatRelative } from '@/lib/format';
import { totalOf } from '@/lib/severity';

const PRIORITY_COUNT = 8;

/**
 * Portfolio home. Every panel reads the same URL-backed filter, so narrowing to one or several repositories
 * (picker or table selection) turns this page into the multi-project view.
 */
export function DashboardPage() {
  const { filter, update, clear, active } = usePortfolioFilter();

  const summary = usePortfolioSummary(filter);
  const trend = usePortfolioTrend(filter);
  const hotspots = usePortfolioHotspots(filter);
  const projects = usePortfolioProjects(filter, 'risk', 0, PRIORITY_COUNT);
  const directory = useProjectDirectory();

  const byType = usePortfolioByType(filter);
  const hasTrend = (trend.data?.length ?? 0) >= 2;
  const s = summary.data;
  const scoped = (filter.projectIds?.length ?? 0) > 0;

  if (s && s.projects === 0 && !active) {
    return (
      <PageLayout title="Portfolio">
        <Card>
          <EmptyState
            icon={<UploadCloud size={24} />}
            title="No reports yet"
            body="Upload a Snyk report (Excel, CSV, snyk test --json or SARIF) to populate the portfolio."
            action={
              <Link to="/uploads">
                <Button variant="primary">Upload a report</Button>
              </Link>
            }
          />
        </Card>
      </PageLayout>
    );
  }

  return (
    <PageLayout
      title={scoped ? `${filter.projectIds!.length} selected ${filter.projectIds!.length === 1 ? 'repository' : 'repositories'}` : 'Overview'}
      description={
        scoped
          ? 'Everything below is scoped to the selected repositories.'
          : 'Open vulnerabilities, remediation progress and the upgrades that pay off most across every repository.'
      }
      actions={
        <>
          {s?.lastScannedAt && <Badge>last scan {formatRelative(s.lastScannedAt)}</Badge>}
          <Link to={scoped ? `/plan?projects=${filter.projectIds!.join(',')}` : '/plan'}>
            <Button variant="primary" icon={<Route size={15} />}>
              Plan the remediation
            </Button>
          </Link>
        </>
      }
    >
      <PortfolioFilterBar
        filter={filter}
        projects={directory.data ?? []}
        onChange={update}
        onClear={clear}
        active={active}
      />

      <div className="grid-4">
        <StatTile
          label="Open vulnerabilities"
          icon={<ShieldAlert size={16} />}
          loading={!s}
          value={s && formatNumber(totalOf(s.open))}
          hint={s && `${formatNumber(s.open.critical)} critical · ${formatNumber(s.open.high)} high`}
        />
        <StatTile
          label="Repositories"
          icon={<Boxes size={16} />}
          loading={!s}
          value={s && formatNumber(s.projects)}
          hint={s && `${formatNumber(s.projectsWithCritical)} with critical issues`}
        />
        <StatTile
          label="Resolved"
          icon={<CheckCheck size={16} />}
          loading={!s}
          value={s && formatNumber(s.resolved)}
          hint={s && `${formatPercent(s.resolutionRate)} of all tracked issues`}
        />
        <StatTile
          label="Upgrade candidates"
          icon={<Wrench size={16} />}
          loading={!s}
          value={s && formatNumber(s.upgradeCandidates)}
          hint={s && `${formatNumber(s.vulnerablePackages)} vulnerable packages`}
        />
      </div>

      <div className="grid-2">
        <Card
          title={scoped ? 'Selected repositories' : 'Fix these first'}
          subtitle="Highest weighted risk"
          padded={false}
          actions={
            <Link to="/repositories" className="link-more">
              All repositories →
            </Link>
          }
        >
          <PriorityList rows={projects.data?.items} loading={projects.isLoading} />
        </Card>
        <div className="stack">
          <Card
            title="Severity mix"
            subtitle={s ? `${formatNumber(s.openDependency)} dependency · ${formatNumber(s.openCode)} source-code findings` : undefined}
          >
            {s && <SeverityBreakdown counts={s.open} />}
          </Card>
          {hasTrend ? (
            <Card title="Open issues over time" subtitle="Reconstructed from issue lifecycles across uploaded scans">
              <SeverityTrendChart points={trend.data!} />
            </Card>
          ) : (
            <Card title="Where the issues are" subtitle="A trend appears once a second scan date is uploaded" padded={false}>
              <OriginBreakdown rows={byType.data} loading={byType.isLoading} />
            </Card>
          )}
        </div>
      </div>

      <Card
        title="Package hotspots"
        subtitle="Every vulnerable package in this selection. Sort or filter to pick what to upgrade; click a package to compare versions."
        padded={false}
      >
        <HotspotTable rows={hotspots.data} loading={hotspots.isLoading} totalProjects={s?.projects} />
      </Card>
    </PageLayout>
  );
}
