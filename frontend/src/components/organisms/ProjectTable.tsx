import { useNavigate } from 'react-router-dom';
import type { Page, ProjectRow } from '@/api/types';
import { formatNumber, formatPercent, formatRelative } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { ProgressBar } from '../atoms/ProgressBar';
import { DataTable, type Column } from '../molecules/DataTable';
import { InProgressToggle } from '../molecules/InProgressToggle';
import { Pagination } from '../molecules/Pagination';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import cells from './cells.module.css';

interface Props {
  data: Page<ProjectRow> | undefined;
  loading: boolean;
  sort: string;
  onSort: (sort: string) => void;
  onPage: (page: number) => void;
  selected: Set<number>;
  onToggle: (id: number) => void;
}

/** Portfolio table: selectable rows feed the multi-project comparison. */
export function ProjectTable({ data, loading, sort, onSort, onPage, selected, onToggle }: Props) {
  const navigate = useNavigate();
  const columns: Column<ProjectRow>[] = [
    {
      key: 'select',
      header: <span className="visually-hidden">Select</span>,
      width: 36,
      render: (p) => (
        <input
          type="checkbox"
          className={cells.checkbox}
          checked={selected.has(p.id)}
          onClick={(e) => e.stopPropagation()}
          onChange={() => onToggle(p.id)}
          aria-label={`Select ${p.slug}`}
        />
      ),
    },
    {
      key: 'wip',
      header: <span title="Work in progress">WIP</span>,
      width: 44,
      render: (p) => <InProgressToggle projectId={p.id} compact />,
    },
    {
      key: 'name',
      header: 'Repository',
      sortKey: 'name',
      render: (p) => {
        const [owner, name] = p.slug.includes('/') ? p.slug.split('/', 2) : ['', p.slug];
        return (
          <div className={cells.stack}>
            <span className={cells.primary}>
              {owner && <span className={cells.owner}>{owner} / </span>}
              {name}
            </span>
            <span className={cells.muted}>
              {[p.buildTool === 'UNKNOWN' ? null : p.buildTool.toLowerCase(), p.javaRelease ? `Java ${p.javaRelease}` : null].filter(Boolean).join(' · ')}
            </span>
          </div>
        );
      },
    },
    { key: 'open', header: <SeverityHeader label="Open issues" />, sortKey: 'critical', render: (p) => <SeverityStrip counts={p.open} compact /> },
    {
      key: 'split',
      header: 'Deps / Code',
      align: 'right',
      sortKey: 'open',
      render: (p) => (
        <span className={cells.num}>
          {formatNumber(p.openDependency)} <span className={cells.muted}>/ {formatNumber(p.openCode)}</span>
        </span>
      ),
    },
    { key: 'risk', header: 'Risk', align: 'right', sortKey: 'risk', render: (p) => <span className={cells.num}>{formatNumber(p.riskScore)}</span> },
    {
      key: 'resolved',
      header: 'Resolved',
      sortKey: 'resolution',
      render: (p) => (
        <span className={cells.inline}>
          <ProgressBar value={p.resolutionRate} label={`${p.slug} resolution rate`} />
          <span className={cells.num}>{formatPercent(p.resolutionRate)}</span>
          <span className={cells.muted}>({formatNumber(p.resolved)})</span>
        </span>
      ),
    },
    {
      key: 'scanned',
      header: 'Last scan',
      sortKey: 'scanned',
      render: (p) => (p.lastScannedAt ? <span className={cells.muted}>{formatRelative(p.lastScannedAt)}</span> : <Badge>never</Badge>),
    },
  ];
  return (
    <>
      <DataTable
        columns={columns}
        rows={data?.items}
        rowKey={(p) => p.id}
        loading={loading}
        sort={sort}
        onSort={onSort}
        selectedKeys={selected}
        onRowClick={(p) => navigate(`/projects/${p.id}`)}
        empty="No repositories match these filters."
      />
      {data && <Pagination page={data.page} size={data.size} total={data.total} onPage={onPage} />}
    </>
  );
}
