import { CheckCircle2, CircleAlert, Copy } from 'lucide-react';
import type { UploadView } from '@/api/types';
import { formatBytes, formatNumber, formatRelative } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { Spinner } from '../atoms/Spinner';
import { DataTable, type Column } from '../molecules/DataTable';
import cells from './cells.module.css';

function Status({ u }: { u: UploadView }) {
  if (u.status === 'COMPLETED') return <Badge tone="ok" icon={<CheckCircle2 size={12} />}>processed</Badge>;
  if (u.status === 'FAILED') return <Badge tone="bad" icon={<CircleAlert size={12} />}>failed</Badge>;
  return <Badge tone="brand" icon={<Spinner size={10} />}>{u.status === 'PARSING' ? 'parsing' : 'queued'}</Badge>;
}

export function UploadHistoryTable({ rows, loading }: { rows: UploadView[] | undefined; loading: boolean }) {
  const columns: Column<UploadView>[] = [
    {
      key: 'file',
      header: 'File',
      render: (u) => (
        <div className={cells.stack}>
          <span className={cells.primary}>{u.fileName}</span>
          <span className={cells.muted}>
            {formatBytes(u.sizeBytes)}
            {u.format ? ` · ${u.format.replaceAll('_', ' ').toLowerCase()}` : ''}
            {u.projectHint ? ` · for ${u.projectHint}` : ''}
          </span>
        </div>
      ),
    },
    { key: 'status', header: 'Status', render: (u) => <Status u={u} /> },
    {
      key: 'result',
      header: 'Result',
      render: (u) =>
        u.status === 'FAILED' ? (
          <span className={`${cells.bad} ${cells.truncate}`} title={u.errorMessage ?? ''}>
            {u.errorMessage}
          </span>
        ) : (
          <div className={cells.stack}>
            <span>
              <span className={cells.num}>{formatNumber(u.findingsParsed)}</span> findings ·{' '}
              <span className={cells.num}>{formatNumber(u.projectsAffected)}</span> repositories
            </span>
            {u.warnings.length > 0 && (
              <span className={`${cells.muted} ${cells.truncate}`} title={u.warnings.join('\n')}>
                {u.warnings.length} note(s): {u.warnings[0]}
              </span>
            )}
          </div>
        ),
    },
    {
      key: 'when',
      header: 'Uploaded',
      render: (u) => (
        <span className={cells.inline}>
          <span className={cells.muted}>{formatRelative(u.uploadedAt)}</span>
          {u.duplicate && <Badge icon={<Copy size={11} />}>already uploaded</Badge>}
        </span>
      ),
    },
  ];
  return <DataTable columns={columns} rows={rows} rowKey={(u) => u.id} loading={loading} empty="No reports uploaded yet." />;
}
