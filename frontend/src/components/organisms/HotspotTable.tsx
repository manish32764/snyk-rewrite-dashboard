import { useNavigate } from 'react-router-dom';
import type { PackageHotspot } from '@/api/types';
import { formatNumber } from '@/lib/format';
import { DataTable, type Column } from '../molecules/DataTable';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import { VersionChange } from '../molecules/VersionChange';
import cells from './cells.module.css';

/** Packages that cause the most open risk across the selection - where one upgrade pays off many times. */
export function HotspotTable({ rows, loading }: { rows: PackageHotspot[] | undefined; loading: boolean }) {
  const navigate = useNavigate();
  const columns: Column<PackageHotspot>[] = [
    {
      key: 'pkg',
      header: 'Package',
      render: (h) => {
        const [group, artifact] = h.packageName.includes(':') ? h.packageName.split(':', 2) : ['', h.packageName];
        return (
          <div className={cells.stack}>
            <span className={cells.pkg}>{artifact}</span>
            <span className={cells.muted}>{group}</span>
          </div>
        );
      },
    },
    {
      key: 'change',
      header: 'Typical change',
      render: (h) =>
        h.versionsInUse.length ? (
          <div className={cells.stack}>
            <VersionChange
              from={h.versionsInUse.length === 1 ? h.versionsInUse[0]! : `${h.versionsInUse.length} versions`}
              to={h.mostCommonTarget}
              major={h.majorJumpNeeded && h.versionsInUse.length === 1}
            />
            {h.versionsInUse.length > 1 && (
              <span className={`${cells.muted} ${cells.truncate}`} title={h.versionsInUse.join(', ')}>
                in use: {h.versionsInUse.slice(0, 4).join(', ')}
                {h.versionsInUse.length > 4 ? '…' : ''}
              </span>
            )}
          </div>
        ) : (
          <span className={cells.muted}>—</span>
        ),
    },
    { key: 'open', header: <SeverityHeader label="Open issues" />, render: (h) => <SeverityStrip counts={h.open} compact /> },
    { key: 'repos', header: 'Repos', align: 'right', render: (h) => <span className={cells.num}>{formatNumber(h.projectsAffected)}</span> },
  ];
  return (
    <DataTable
      columns={columns}
      rows={rows}
      rowKey={(h) => h.packageId}
      loading={loading}
      dense
      onRowClick={(h) =>
        navigate(`/packages?name=${encodeURIComponent(h.packageName)}${h.versionsInUse[0] ? `&from=${encodeURIComponent(h.versionsInUse[0])}` : ''}`)
      }
      empty="No vulnerable packages in this selection."
    />
  );
}
