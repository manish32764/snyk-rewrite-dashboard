import { Sparkles } from 'lucide-react';
import type { VersionCandidate } from '@/api/types';
import { formatNumber } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { DataTable, type Column } from '../molecules/DataTable';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import cells from './cells.module.css';

/**
 * Newer releases scored by known vulnerabilities, so the choice is "least risky reachable version", not merely
 * "first version that fixes the reported CVE". The best same-major candidate is highlighted.
 */
export function VersionExplorer({
  rows,
  loading,
  recommended,
  onPick,
}: {
  rows: VersionCandidate[] | undefined;
  loading: boolean;
  recommended?: string | null;
  onPick?: (version: string) => void;
}) {
  const best = rows?.filter((r) => r.sameMajor).sort((a, b) => b.riskReduction - a.riskReduction || (a.clean ? -1 : 1))[0];
  const columns: Column<VersionCandidate>[] = [
    {
      key: 'version',
      header: 'Version',
      render: (v) => (
        <span className={cells.inline}>
          <code className={cells.mono}>{v.version}</code>
          {v.version === recommended && <Badge tone="brand">recommended by report</Badge>}
          {best && v.version === best.version && (
            <Badge tone="ok" icon={<Sparkles size={11} />}>
              best on this major
            </Badge>
          )}
          {!v.sameMajor && <Badge tone="warn">new major</Badge>}
        </span>
      ),
    },
    { key: 'open', header: <SeverityHeader label="Known vulnerabilities" />, render: (v) => (v.clean ? <Badge tone="ok">none known</Badge> : <SeverityStrip counts={v.counts} compact />) },
    {
      key: 'gain',
      header: 'Risk reduction',
      align: 'right',
      render: (v) => <span className={v.riskReduction > 0 ? cells.good : v.riskReduction < 0 ? cells.bad : cells.muted}>{formatNumber(v.riskReduction)}</span>,
    },
    { key: 'src', header: 'Source', render: (v) => <span className={cells.muted}>{v.source.toLowerCase()}</span> },
  ];
  return (
    <DataTable
      columns={columns}
      rows={rows}
      rowKey={(v) => v.version}
      loading={loading}
      dense
      onRowClick={onPick ? (v) => onPick(v.version) : undefined}
      empty="No newer releases found (or no intelligence source is reachable)."
    />
  );
}
