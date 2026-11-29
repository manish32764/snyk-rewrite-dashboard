import type { AnalysisDetail, AnalysisView } from '@/api/types';
import { useChangeRisk } from '@/hooks/queries';
import { formatDate, formatNumber } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { Card } from '../atoms/Card';
import { VerdictBadge } from '../molecules/VerdictBadge';
import { VersionChange } from '../molecules/VersionChange';
import { FindingsExplorer } from './FindingsExplorer';
import styles from './CompatibilityReport.module.css';

function Fact({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <div className={styles.fact}>
      <span>{label}</span>
      <strong>{value}</strong>
    </div>
  );
}

/**
 * Does the repository's own code use the jar this analysis is about? Answered from the jar's real packages (read from
 * the jar itself), not from everything the code imports: other libraries do not matter for this change.
 */
function YourCodeAndThisJar({ a }: { a: AnalysisView }) {
  const jars = [{ packageName: a.packageName, version: a.fromVersion }];
  const risk = useChangeRisk(a.projectId, jars);
  const r = risk.data?.[0];
  const name = a.packageName.split(':').pop();
  return (
    <Card title={`Does your code use ${name}?`} subtitle="Only this jar's packages - other libraries your code imports do not matter for this change">
      {!r ? (
        <p className={styles.muted}>{risk.isError ? 'Could not check the sources.' : 'Checking your sources…'}</p>
      ) : r.usage === 'NO_SOURCES' ? (
        <p className={styles.muted}>The repository's sources were not found, so code usage is unknown.</p>
      ) : r.usage === 'NOT_USED' ? (
        <p>
          <Badge tone="ok">not used by your code</Badge> No file of yours imports {r.packages.length ? <code>{r.packages.slice(0, 3).join(', ')}</code> : name}
          {r.packages.length > 3 ? ` and ${r.packages.length - 3} more packages` : ''}. Only other jars use it, so the risk is in those jars (see Problems above).
        </p>
      ) : (
        <>
          <p>
            <Badge tone="warn">used in {formatNumber(r.files)} file{r.files === 1 ? '' : 's'}</Badge> Your code imports it directly - check these places after the upgrade.
          </p>
          <ul className={styles.imports}>
            {r.samples.slice(0, 12).map((x) => (
              <li key={`${x.file}:${x.line}`}>
                <code>
                  {x.file}:{x.line}
                </code>
                <span>{x.evidence}</span>
              </li>
            ))}
          </ul>
        </>
      )}
      {r && r.settings.length > 0 && (
        <p className={styles.muted}>
          {r.settings.length} of your application settings configure it: {r.settings.slice(0, 6).map((x) => x.key).join(', ')}
          {r.settings.length > 6 ? '…' : ''}
        </p>
      )}
    </Card>
  );
}

/** Full compatibility report: verdict and how it was established, the problems explorer, and the inputs used. */
export function CompatibilityReport({ detail, focusFindingId }: { detail: AnalysisDetail; focusFindingId?: number }) {
  const a = detail.analysis;
  const s = detail.summary as {
    api?: { removedClasses: number; removedMembers: number; addedClasses: number; classesBefore: number; classesAfter: number };
    classpath?: { method: string; complete: boolean; jars: number; diagnostics: string[] };
    sources?: { files: number; firstPartyPackages: number; topExternalPackages: { package: string; files: number }[] };
    compiledClassDirectories?: number;
    checks?: Record<string, string>;
  };

  return (
    <div className={styles.report}>
      <Card>
        <div className={styles.hero}>
          <div>
            <h2 className={styles.title}>{a.packageName}</h2>
            <VersionChange from={a.fromVersion} to={a.toVersion} />
          </div>
          <div className={styles.verdict}>
            <VerdictBadge status={a.status} verdict={a.verdict} />
            {a.confidence && <Badge tone="brand">confidence: {a.confidence.toLowerCase()}</Badge>}
          </div>
        </div>
        {a.errorMessage && <p className={styles.error}>{a.errorMessage}</p>}
        <div className={styles.facts}>
          {a.plannedJavaRelease && a.plannedJavaRelease !== a.projectJavaRelease ? (
            <Fact
              label="Java: today → your plan · new version needs"
              value={`${a.projectJavaRelease ?? '?'} → ${a.plannedJavaRelease} · ${a.requiredJavaRelease ?? '?'}`}
            />
          ) : (
            <Fact label="Java: project → new version needs" value={`${a.projectJavaRelease ?? '?'} → ${a.requiredJavaRelease ?? '?'}`} />
          )}
          {s.api && <Fact label="Removed API (classes / members)" value={`${formatNumber(s.api.removedClasses)} / ${formatNumber(s.api.removedMembers)}`} />}
          {s.classpath && <Fact label="Dependency jars checked" value={`${formatNumber(s.classpath.jars)}${s.classpath.complete ? '' : ' (partial)'}`} />}
          {s.sources && <Fact label="Source files indexed" value={formatNumber(s.sources.files)} />}
          <Fact label="Compiled class dirs" value={s.compiledClassDirectories ?? 0} />
          <Fact label="Completed" value={formatDate(a.completedAt)} />
        </div>
      </Card>

      <Card
        id="problems"
        title="Problems"
        subtitle="Grouped like an IDE inspection: select a problem to see why it fails, where it is in your code, who calls it, and how to fix it."
        padded={false}
      >
        <FindingsExplorer key={`${a.id}-${focusFindingId ?? ''}`} findings={detail.findings} analysis={a} initialFindingId={focusFindingId} />
      </Card>

      <div className={styles.twoCol}>
        <YourCodeAndThisJar a={a} />
        {s.checks && (
          <Card title="How this was checked" subtitle="jdeps, javap and source introspection steps">
            <ul className={styles.imports}>
              {Object.entries(s.checks).map(([k, v]) => (
                <li key={k}>
                  <code>{k}</code>
                  <span>{v}</span>
                </li>
              ))}
              {s.classpath?.diagnostics.map((d, i) => (
                <li key={`d${i}`} className={styles.diag}>
                  {d}
                </li>
              ))}
            </ul>
          </Card>
        )}
      </div>
    </div>
  );
}
