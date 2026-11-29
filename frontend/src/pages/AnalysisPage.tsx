import { RefreshCw } from 'lucide-react';
import { useEffect } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Skeleton } from '@/components/atoms/Skeleton';
import { AnalysisPager } from '@/components/organisms/AnalysisPager';
import { CompatibilityReport } from '@/components/organisms/CompatibilityReport';
import { PageLayout } from '@/components/templates/PageLayout';
import { useAnalysisDetail, useProject, useRequestAnalysis } from '@/hooks/queries';
import { repositoriesLink } from '@/hooks/useRepositoriesLink';

export function AnalysisPage() {
  const id = Number(useParams().id);
  const detail = useAnalysisDetail(id);
  const a = detail.data?.analysis;
  const project = useProject(a?.projectId ?? 0);
  const rerun = useRequestAnalysis(a?.projectId ?? 0);
  const focusParam = Number(useSearchParams()[0].get('finding'));
  const focusFindingId = Number.isFinite(focusParam) && focusParam > 0 ? focusParam : undefined;
  const loaded = Boolean(detail.data);

  // Opened from "Dependency impact": jump straight to the selected problem.
  useEffect(() => {
    if (loaded && focusFindingId) document.getElementById('problems')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }, [loaded, focusFindingId]);

  return (
    <PageLayout
      trail={[
        { label: 'Repositories', to: repositoriesLink() },
        ...(a
          ? [
              { label: project.data?.summary.slug ?? 'Repository', to: `/projects/${a.projectId}` },
              { label: 'Compatibility analyses', to: `/projects/${a.projectId}?tab=analyses` },
              { label: `${a.packageName.split(':').pop()} ${a.fromVersion} → ${a.toVersion}` },
            ]
          : [{ label: 'Compatibility analysis' }]),
      ]}
      title="Compatibility analysis"
      description="Will this upgrade compile and run?"
      actions={
        a && (
          <Button
            icon={<RefreshCw size={15} />}
            loading={rerun.isPending}
            disabled={a.status === 'QUEUED' || a.status === 'RUNNING'}
            onClick={() => rerun.mutate({ packageName: a.packageName, fromVersion: a.fromVersion, toVersion: a.toVersion, force: true })}
          >
            Run again
          </Button>
        )
      }
    >
      {a && <AnalysisPager projectId={a.projectId} analysisId={a.id} />}
      {detail.data ? (
        <CompatibilityReport detail={detail.data} focusFindingId={focusFindingId} />
      ) : (
        <Card>
          <Skeleton height={140} />
        </Card>
      )}
    </PageLayout>
  );
}
