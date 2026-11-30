import { ArrowDownWideNarrow, ArrowUpNarrowWide, Search } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import type { PackageHotspot } from '@/api/types';
import { formatNumber } from '@/lib/format';
import { riskScore, totalOf } from '@/lib/severity';
import { Button } from '../atoms/Button';
import { Select, TextInput, type Option } from '../atoms/Field';
import { DataTable, type Column } from '../molecules/DataTable';
import { Pagination } from '../molecules/Pagination';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import { VersionChange } from '../molecules/VersionChange';
import cells from './cells.module.css';
import styles from './HotspotTable.module.css';

const PAGE_SIZE = 25;
const LINES_SHOWN = 3;

type SortKey = 'risk' | 'critical' | 'total' | 'advisories' | 'repos' | 'easy' | 'major' | 'noFix' | 'lines' | 'name';
type Direction = 'asc' | 'desc';
type EffortFilter = 'all' | 'sameMajorOnly' | 'major' | 'noFix';

const artifactOf = (name: string) => name.slice(name.indexOf(':') + 1);

/** Share of affected repositories that can fix the package without leaving their major line. */
const easyShare = (h: PackageHotspot) => (h.projectsAffected ? h.fixEffort.sameMajor / h.projectsAffected : 0);

const SORT_VALUE: Record<Exclude<SortKey, 'name'>, (h: PackageHotspot) => number> = {
  risk: (h) => riskScore(h.open),
  critical: (h) => h.open.critical,
  total: (h) => totalOf(h.open),
  advisories: (h) => h.advisories,
  repos: (h) => h.projectsAffected,
  easy: (h) => h.fixEffort.sameMajor,
  major: (h) => h.fixEffort.major,
  noFix: (h) => h.fixEffort.noFix,
  lines: (h) => new Set(h.upgradeLines.map((l) => l.line)).size,
};

const SORT_OPTIONS: Option<SortKey>[] = [
  { value: 'risk', label: 'Weighted risk' },
  { value: 'critical', label: 'Critical issues' },
  { value: 'total', label: 'Total open issues' },
  { value: 'advisories', label: 'Distinct vulnerabilities' },
  { value: 'repos', label: 'Repositories affected' },
  { value: 'easy', label: 'Repos fixable in same major' },
  { value: 'major', label: 'Repos needing a major upgrade' },
  { value: 'noFix', label: 'Repos with no fix' },
  { value: 'lines', label: 'Version lines in use' },
  { value: 'name', label: 'Package name' },
];

const EFFORT_OPTIONS: Option<EffortFilter>[] = [
  { value: 'all', label: 'Any fix effort' },
  { value: 'sameMajorOnly', label: 'All repos fixable in same major' },
  { value: 'major', label: 'Needs a major upgrade somewhere' },
  { value: 'noFix', label: 'Has repos with no fix' },
];

const MATCHES: Record<EffortFilter, (h: PackageHotspot) => boolean> = {
  all: () => true,
  sameMajorOnly: (h) => easyShare(h) === 1,
  major: (h) => h.fixEffort.major > 0,
  noFix: (h) => h.fixEffort.noFix > 0,
};

const percent = (ratio: number) => (ratio > 0 && ratio < 0.001 ? '<0.1%' : `${(ratio * 100).toFixed(1)}%`);

function EffortCell({ row }: { row: PackageHotspot }) {
  const parts = [
    { label: 'same major', count: row.fixEffort.sameMajor, className: styles.sameMajor },
    { label: 'major', count: row.fixEffort.major, className: styles.major },
    { label: 'no fix', count: row.fixEffort.noFix, className: styles.noFix },
  ].filter((p) => p.count > 0);
  const planned = parts.reduce((sum, p) => sum + p.count, 0);
  if (!planned) return <span className={cells.muted}>no upgrade data</span>;
  return (
    <div className={cells.stack}>
      <span className={styles.effort} aria-hidden>
        {parts.map((p) => (
          <span key={p.label} className={p.className} style={{ width: `${(p.count / planned) * 100}%` }} />
        ))}
      </span>
      <span className={styles.legend}>
        {parts.map((p) => (
          <span key={p.label}>
            <i className={p.className} />
            {formatNumber(p.count)} {p.label}
          </span>
        ))}
      </span>
    </div>
  );
}

function UpgradeLines({ row }: { row: PackageHotspot }) {
  if (!row.upgradeLines.length) return <span className={cells.muted}>—</span>;
  const hidden = row.upgradeLines.slice(LINES_SHOWN);
  return (
    <div className={cells.stack}>
      {row.upgradeLines.slice(0, LINES_SHOWN).map((l) => (
        <span key={`${l.line}-${l.majorJump}-${l.target === null}`} className={styles.line}>
          <VersionChange from={`${l.line}.x`} to={l.target} major={l.majorJump} />
          <span className={cells.muted}>
            {formatNumber(l.projects)} {l.projects === 1 ? 'repo' : 'repos'}
          </span>
        </span>
      ))}
      {hidden.length > 0 && (
        <span
          className={cells.muted}
          title={hidden.map((l) => `${l.line}.x → ${l.target ?? 'no fix'} (${l.projects})`).join('\n')}
        >
          +{hidden.length} more upgrade {hidden.length === 1 ? 'path' : 'paths'}
        </span>
      )}
    </div>
  );
}

/** Every vulnerable package in the selection, sortable and filterable, to decide which upgrade to do next. */
export function HotspotTable({
  rows,
  loading,
  totalProjects,
}: {
  rows: PackageHotspot[] | undefined;
  loading: boolean;
  totalProjects: number | undefined;
}) {
  const navigate = useNavigate();
  const [search, setSearch] = useState('');
  const [effort, setEffort] = useState<EffortFilter>('all');
  const [sort, setSort] = useState<SortKey>('risk');
  const [direction, setDirection] = useState<Direction>('desc');
  const [page, setPage] = useState(0);

  // A new portfolio selection brings a different package list, so start again at its first page.
  useEffect(() => setPage(0), [rows]);

  // Share of risk is measured against all packages, so it does not change while the table is filtered.
  const allRisk = useMemo(() => (rows ?? []).reduce((sum, h) => sum + riskScore(h.open), 0), [rows]);

  const visible = useMemo(() => {
    if (!rows) return undefined;
    const term = search.trim().toLowerCase();
    const sign = direction === 'asc' ? 1 : -1;
    return rows
      .filter((h) => MATCHES[effort](h) && h.packageName.toLowerCase().includes(term))
      .sort((a, b) => {
        const byName = artifactOf(a.packageName).localeCompare(artifactOf(b.packageName));
        if (sort === 'name') return sign * byName;
        return sign * (SORT_VALUE[sort](a) - SORT_VALUE[sort](b)) || riskScore(b.open) - riskScore(a.open) || byName;
      });
  }, [rows, search, effort, sort, direction]);

  const shownRisk = (visible ?? []).reduce((sum, h) => sum + riskScore(h.open), 0);
  const lastPage = Math.max(0, Math.ceil((visible?.length ?? 0) / PAGE_SIZE) - 1);
  const currentPage = Math.min(page, lastPage);

  const choose = (key: SortKey) => {
    setSort(key);
    setDirection(key === 'name' ? 'asc' : 'desc');
    setPage(0);
  };
  const flip = () => {
    setDirection((d) => (d === 'asc' ? 'desc' : 'asc'));
    setPage(0);
  };

  const columns: Column<PackageHotspot>[] = [
    {
      key: 'pkg',
      header: 'Package',
      sortKey: 'name',
      render: (h) => (
        <div className={cells.stack}>
          <span className={cells.pkg}>{artifactOf(h.packageName)}</span>
          <span className={cells.muted}>{h.packageName.includes(':') ? h.packageName.split(':')[0] : ''}</span>
        </div>
      ),
    },
    {
      key: 'repos',
      header: 'Repos',
      sortKey: 'repos',
      render: (h) => (
        <div className={cells.stack}>
          <span className={cells.num}>
            {formatNumber(h.projectsAffected)}
            {totalProjects ? <span className={cells.muted}> of {formatNumber(totalProjects)}</span> : null}
          </span>
          {totalProjects ? (
            <span className={styles.meter} aria-hidden>
              <span style={{ width: `${Math.min(100, (h.projectsAffected / totalProjects) * 100)}%` }} />
            </span>
          ) : null}
        </div>
      ),
    },
    {
      key: 'risk',
      header: 'Risk share',
      sortKey: 'risk',
      render: (h) => (
        <span className={cells.num} title={`Weighted risk ${formatNumber(riskScore(h.open))} of ${formatNumber(allRisk)}`}>
          {percent(allRisk ? riskScore(h.open) / allRisk : 0)}
        </span>
      ),
    },
    {
      key: 'open',
      header: <SeverityHeader label="Open issues" />,
      sortKey: 'critical',
      render: (h) => (
        <div className={cells.stack}>
          <SeverityStrip counts={h.open} />
          <span className={cells.muted}>
            {formatNumber(totalOf(h.open))} issues · {formatNumber(h.advisories)} distinct
          </span>
        </div>
      ),
    },
    { key: 'paths', header: 'Upgrade path', sortKey: 'lines', render: (h) => <UpgradeLines row={h} /> },
    { key: 'effort', header: 'Fix effort', sortKey: 'easy', render: (h) => <EffortCell row={h} /> },
  ];

  return (
    <>
      <div className={styles.toolbar}>
        <TextInput
          className={styles.search}
          icon={<Search size={14} />}
          placeholder="Search package or group"
          aria-label="Search packages"
          value={search}
          onChange={(e) => {
            setSearch(e.target.value);
            setPage(0);
          }}
        />
        <Select
          aria-label="Filter by fix effort"
          options={EFFORT_OPTIONS}
          value={effort}
          onChange={(e) => {
            setEffort(e.target.value as EffortFilter);
            setPage(0);
          }}
        />
        {visible && (
          <span className={cells.muted} role="status">
            {formatNumber(visible.length)} of {formatNumber(rows!.length)} packages ·{' '}
            {percent(allRisk ? shownRisk / allRisk : 0)} of package risk
          </span>
        )}
        <span className={styles.sortControls}>
          Sort by
          <Select aria-label="Sort by" options={SORT_OPTIONS} value={sort} onChange={(e) => choose(e.target.value as SortKey)} />
          <Button
            size="sm"
            variant="ghost"
            icon={direction === 'asc' ? <ArrowUpNarrowWide size={14} /> : <ArrowDownWideNarrow size={14} />}
            onClick={flip}
          >
            {direction === 'asc' ? 'Ascending' : 'Descending'}
          </Button>
        </span>
      </div>
      <DataTable
        columns={columns}
        rows={visible?.slice(currentPage * PAGE_SIZE, (currentPage + 1) * PAGE_SIZE)}
        rowKey={(h) => h.packageId}
        loading={loading}
        dense
        sort={sort}
        sortDirection={direction}
        onSort={(key) => (key === sort ? flip() : choose(key as SortKey))}
        onRowClick={(h) =>
          navigate(`/packages?name=${encodeURIComponent(h.packageName)}${h.versionsInUse[0] ? `&from=${encodeURIComponent(h.versionsInUse[0])}` : ''}`)
        }
        empty={rows?.length ? 'No packages match these filters.' : 'No vulnerable packages in this selection.'}
      />
      {(visible?.length ?? 0) > PAGE_SIZE && (
        <Pagination page={currentPage} size={PAGE_SIZE} total={visible!.length} onPage={setPage} />
      )}
    </>
  );
}
