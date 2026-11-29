import { EyeOff, RotateCcw } from 'lucide-react';
import type { IssueView, Page } from '@/api/types';
import { formatRelative } from '@/lib/format';
import { severityLabel } from '@/lib/severity';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { DataTable, type Column } from '../molecules/DataTable';
import { Pagination } from '../molecules/Pagination';
import { VersionChange } from '../molecules/VersionChange';
import cells from './cells.module.css';

const statusTone: Record<IssueView['status'], BadgeTone> = { OPEN: 'bad', RESOLVED: 'ok', IGNORED: 'neutral' };

export function IssueTable({
  data,
  loading,
  onPage,
  onTriage,
}: {
  data: Page<IssueView> | undefined;
  loading: boolean;
  onPage: (page: number) => void;
  onTriage: (issue: IssueView, ignore: boolean) => void;
}) {
  const columns: Column<IssueView>[] = [
    {
      key: 'severity',
      header: 'Severity',
      width: 96,
      render: (i) => <Badge tone={i.severity.toLowerCase() as BadgeTone}>{severityLabel[i.severity]}</Badge>,
    },
    {
      key: 'issue',
      header: 'Issue',
      render: (i) => (
        <div className={cells.stack}>
          <span className={`${cells.primary} ${cells.truncate}`} title={i.title}>
            {i.advisoryUrl ? (
              <a href={i.advisoryUrl} target="_blank" rel="noreferrer">
                {i.title}
              </a>
            ) : (
              i.title
            )}
          </span>
          <span className={cells.muted}>
            {[i.cves.slice(0, 2).join(', '), i.cvss ? `CVSS ${i.cvss}` : null, i.module !== '(root)' ? i.module : null]
              .filter(Boolean)
              .join(' · ')}
          </span>
        </div>
      ),
    },
    {
      key: 'where',
      header: 'Where',
      render: (i) =>
        i.type === 'DEPENDENCY' ? (
          <div className={cells.stack}>
            <span className={cells.pkg}>{i.packageName}</span>
            {i.installedVersion && <VersionChange from={i.installedVersion} to={i.recommendedVersion} />}
          </div>
        ) : (
          <div className={cells.stack}>
            <span className={`${cells.mono} ${cells.truncate}`} title={i.filePath ?? ''}>
              {i.filePath}
              {i.line ? `:${i.line}` : ''}
            </span>
            <span className={cells.muted}>{i.ruleId}</span>
          </div>
        ),
    },
    { key: 'status', header: 'Status', render: (i) => <Badge tone={statusTone[i.status]}>{i.status.toLowerCase()}</Badge> },
    {
      key: 'seen',
      header: 'Seen',
      render: (i) => (
        <span className={cells.muted}>
          {i.status === 'RESOLVED' ? `resolved ${formatRelative(i.resolvedAt)}` : `since ${formatRelative(i.firstSeenAt)}`}
        </span>
      ),
    },
    {
      key: 'triage',
      header: '',
      align: 'right',
      render: (i) =>
        i.status === 'OPEN' ? (
          <Button size="sm" variant="ghost" icon={<EyeOff size={13} />} onClick={() => onTriage(i, true)}>
            Ignore
          </Button>
        ) : i.status === 'IGNORED' ? (
          <Button size="sm" variant="ghost" icon={<RotateCcw size={13} />} onClick={() => onTriage(i, false)}>
            Restore
          </Button>
        ) : null,
    },
  ];
  return (
    <>
      <DataTable columns={columns} rows={data?.items} rowKey={(i) => i.id} loading={loading} empty="No issues match these filters." />
      {data && <Pagination page={data.page} size={data.size} total={data.total} onPage={onPage} />}
    </>
  );
}
