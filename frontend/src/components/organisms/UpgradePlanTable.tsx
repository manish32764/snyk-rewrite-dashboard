import { ChevronRight } from 'lucide-react';
import type { UpgradeImpact, UpgradePlanRow } from '@/api/types';
import { Badge } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { DataTable, type Column } from '../molecules/DataTable';
import { JdkRequirement } from '../molecules/JdkRequirement';
import { NetImpactBadge } from '../molecules/NetImpactBadge';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import { VerdictBadge } from '../molecules/VerdictBadge';
import { VersionChange } from '../molecules/VersionChange';
import cells from './cells.module.css';

export const impactKey = (pkg: string, from: string, to: string) => `${pkg}|${from}|${to}`;

interface Props {
  rows: UpgradePlanRow[] | undefined;
  loading: boolean;
  impacts: Map<string, UpgradeImpact>;
  impactsLoading: boolean;
  onAnalyse: (row: UpgradePlanRow) => void;
  onOpenAnalysis: (analysisId: number) => void;
  onExplore: (row: UpgradePlanRow) => void;
  analysing: boolean;
  empty?: string;
}

/**
 * The upgrade plan as a merge-confidence style table: package, change, what it fixes per the report,
 * vulnerability net gain/loss per the intelligence source, JDK requirement, and the compatibility verdict.
 */
export function UpgradePlanTable({ rows, loading, impacts, impactsLoading, onAnalyse, onOpenAnalysis, onExplore, analysing, empty }: Props) {
  const columns: Column<UpgradePlanRow>[] = [
    {
      key: 'pkg',
      header: 'Package',
      render: (r) => {
        const [group, artifact] = r.packageName.includes(':') ? r.packageName.split(':', 2) : ['', r.packageName];
        return (
          <div className={cells.stack}>
            <span className={cells.inline}>
              <span className={cells.pkg}>{artifact}</span>
              {r.direct === false && <Badge title={r.introducedThrough ?? undefined}>transitive</Badge>}
            </span>
            <span className={`${cells.muted} ${cells.truncate}`} title={`${group} · module ${r.module}`} style={{ maxWidth: 220 }}>
              {group}
              {r.module !== '(root)' ? ` · ${r.module.split('/').pop()}` : ''}
            </span>
          </div>
        );
      },
    },
    { key: 'change', header: 'Change', render: (r) => <VersionChange from={r.currentVersion} to={r.targetVersion} major={r.majorVersionJump} /> },
    { key: 'fixes', header: <SeverityHeader label="Fixes (report)" />, render: (r) => <SeverityStrip counts={r.fixes} compact /> },
    {
      key: 'net',
      header: 'Net vulns',
      render: (r) =>
        r.targetVersion ? (
          <NetImpactBadge impact={impacts.get(impactKey(r.packageName, r.currentVersion, r.targetVersion))} loading={impactsLoading} />
        ) : (
          <span className={cells.muted}>—</span>
        ),
    },
    {
      key: 'confidence',
      header: 'Compatibility',
      render: (r) => (
        <div className={cells.stack} style={{ alignItems: 'flex-start', gap: 4 }}>
          <VerdictBadge status={r.analysisStatus} verdict={r.verdict} />
          {r.requiredJavaRelease && <JdkRequirement required={r.requiredJavaRelease} project={r.projectJavaRelease} />}
        </div>
      ),
    },
    {
      key: 'actions',
      header: '',
      align: 'right',
      render: (r) => (
        <span className={cells.inline} onClick={(e) => e.stopPropagation()}>
          <Button size="sm" variant="ghost" onClick={() => onExplore(r)} title="Compare other versions">
            Versions
          </Button>
          {r.analysisId && r.analysisStatus !== 'FAILED' ? (
            <Button
              size="sm"
              variant="ghost"
              icon={<ChevronRight size={16} />}
              onClick={() => onOpenAnalysis(r.analysisId!)}
              title="Open details: why, where in your code, how to fix"
              aria-label={`Open details for ${r.packageName}`}
            />
          ) : (
            r.targetVersion &&
            r.ecosystem === 'maven' && (
              <Button size="sm" variant="primary" onClick={() => onAnalyse(r)} disabled={analysing}>
                {r.analysisId ? 'Retry' : 'Analyse'}
              </Button>
            )
          )}
        </span>
      ),
    },
  ];
  return (
    <DataTable
      columns={columns}
      rows={rows}
      rowKey={(r) => r.id}
      loading={loading}
      onRowClick={(r) => (r.analysisId ? onOpenAnalysis(r.analysisId) : onExplore(r))}
      empty={empty ?? 'This project has no dependency upgrades in its latest report.'}
    />
  );
}
