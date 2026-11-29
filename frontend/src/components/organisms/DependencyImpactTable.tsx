import { ArrowRight } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import type { DependencyImpactRow } from '@/hooks/useDependencyImpact';
import { kindInfo, momentOf, momentText, severityName } from '@/lib/findingKinds';
import { prettySymbol } from '@/lib/jvm';
import { DataTable, type Column } from '../molecules/DataTable';
import { VersionChange } from '../molecules/VersionChange';
import { SeverityIcon } from './FindingsExplorer';
import cells from './cells.module.css';

function whatBreaks(r: DependencyImpactRow): string {
  const f = r.finding;
  if (f.evidence.apiSymbol) return prettySymbol(String(f.evidence.apiSymbol)).text;
  if (f.kind === 'JDK_LEVEL_TOO_HIGH') return `Needs Java ${String(f.evidence.requiredRelease)}; project is Java ${String(f.evidence.projectRelease)}`;
  if (f.kind === 'MISSING_TRANSITIVE_CLASS') return `Needs ${f.symbol}, which nothing on the classpath provides`;
  if (f.kind === 'DEPENDENCY_VERSION_CONFLICT') return `Built against ${f.symbol.split(' ')[0]} ${String(f.evidence.required)}; project has ${String(f.evidence.resolved)}`;
  return f.symbol;
}

/**
 * Project-wide answer to "which jars break, under which upgrade, and why": one row per breaking link,
 * each opening the full analysis (call hierarchy, fix).
 */
export function DependencyImpactTable({ rows, loading }: { rows: DependencyImpactRow[]; loading: boolean }) {
  const navigate = useNavigate();
  const columns: Column<DependencyImpactRow>[] = [
    {
      key: 'sev',
      header: '',
      width: 34,
      render: (r) => <SeverityIcon severity={r.finding.severity} />,
    },
    {
      key: 'affected',
      header: 'What breaks',
      render: (r) => {
        const parts = r.affected.split(':');
        const name = parts.length >= 2 ? parts[1] : r.affected;
        return (
          <div className={cells.stack}>
            <span className={cells.pkg}>{name}</span>
            <span className={cells.muted}>{parts.length >= 3 ? `${parts[0]} · ${parts[2]}` : kindInfo(r.finding.kind).group}</span>
          </div>
        );
      },
    },
    {
      key: 'when',
      header: 'When you upgrade',
      render: (r) => {
        const artifact = r.analysis.packageName.split(':')[1] ?? r.analysis.packageName;
        return (
          <div className={cells.stack}>
            <span className={cells.primary}>{artifact}</span>
            <VersionChange from={r.analysis.fromVersion} to={r.analysis.toVersion} />
          </div>
        );
      },
    },
    {
      key: 'why',
      header: 'Because',
      render: (r) => (
        <div className={cells.stack}>
          <span className={`${cells.mono} ${cells.truncate}`} title={whatBreaks(r)} style={{ maxWidth: 380 }}>
            {whatBreaks(r)}
          </span>
          <span className={cells.muted}>
            {severityName[r.finding.severity]} · {momentText[momentOf(r.finding)]}
          </span>
        </div>
      ),
    },
    {
      key: 'open',
      header: '',
      align: 'right',
      render: () => (
        <span className={cells.viewLink}>
          Details <ArrowRight size={12} style={{ verticalAlign: '-2px' }} />
        </span>
      ),
    },
  ];
  return (
    <DataTable
      columns={columns}
      rows={rows}
      rowKey={(r) => r.key}
      loading={loading}
      onRowClick={(r) => navigate(`/analyses/${r.analysis.id}?finding=${r.finding.id}`)}
      empty="No breaking dependency links found. Run “Analyse all upgrades” in the Upgrade plan tab first."
    />
  );
}
