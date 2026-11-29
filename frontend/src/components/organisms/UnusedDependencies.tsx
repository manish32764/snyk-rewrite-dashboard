import clsx from 'clsx';
import { FlaskConical, Loader2, PackageMinus, Play } from 'lucide-react';
import { useState } from 'react';
import type { DependencyFinding, UsageVerdict } from '@/api/decisions';
import { useProveRemoval, useRunDependencyAnalysis, useUnusedDependencies } from '@/hooks/decisions';
import { formatDate } from '@/lib/format';
import { totalOf } from '@/lib/severity';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { SeverityStrip } from '../molecules/SeverityStrip';
import styles from './UnusedDependencies.module.css';

const VERDICT: Record<UsageVerdict, { label: string; tone: BadgeTone }> = {
  REMOVE: { label: 'probably removable', tone: 'ok' },
  CHECK: { label: 'check', tone: 'warn' },
  KEEP_CHANGE_SCOPE: { label: 'keep - change scope', tone: 'brand' },
  KEEP: { label: 'keep - needed at run time', tone: 'neutral' },
  DECLARE: { label: 'declare it', tone: 'neutral' },
};

const PROOF: Record<string, { label: string; tone: BadgeTone }> = {
  REMOVABLE: { label: 'proven removable', tone: 'ok' },
  NEEDED: { label: 'needed', tone: 'bad' },
  INCONCLUSIVE: { label: 'inconclusive', tone: 'warn' },
  FAILED: { label: 'proof failed', tone: 'bad' },
};

function Row({ f, onProve, proving }: { f: DependencyFinding; onProve: () => void; proving: boolean }) {
  const name = f.coordinate.split(':')[1];
  const v = VERDICT[f.verdict];
  const running = f.proofStatus === 'QUEUED' || f.proofStatus === 'RUNNING';
  const proof = f.proofStatus && PROOF[f.proofStatus];
  return (
    <li className={styles.row}>
      <div className={styles.main}>
        <span className={styles.title}>
          <b>{name}</b> <small>{f.coordinate.split(':')[0]}</small> {f.version && <code>{f.version}</code>}
          <Badge tone={v.tone}>{v.label}</Badge>
          <small className={styles.module}>module {f.module}</small>
        </span>
        <span className={styles.reason}>{f.reason}</span>
        {f.removesJars.length > 0 && (
          <span className={styles.brings} title={f.removesJars.join('\n')}>
            Removing it also removes {f.removesJars.length} jar{f.removesJars.length === 1 ? '' : 's'} only it brings: {f.removesJars.slice(0, 4).map((j) => j.split(':')[1]).join(', ')}
            {f.removesJars.length > 4 ? ` +${f.removesJars.length - 4} more` : ''}
          </span>
        )}
        {(running || proof) && (
          <span className={styles.proof}>
            {running ? (
              <>
                <Loader2 size={12} className={styles.spin} /> building and testing a copy without it…
              </>
            ) : (
              <>
                <Badge tone={proof!.tone}>{proof!.label}</Badge> {f.proof?.summary}
              </>
            )}
          </span>
        )}
      </div>
      <span className={styles.vulns} title="Open vulnerabilities that disappear with it">
        {totalOf(f.removesVulns) > 0 ? (
          <>
            <b>−{totalOf(f.removesVulns)}</b>
            <SeverityStrip counts={f.removesVulns} compact />
          </>
        ) : (
          <small className={styles.muted}>no vulnerabilities</small>
        )}
      </span>
      <span className={styles.action}>
        {f.finding === 'UNUSED_DECLARED' && f.verdict !== 'KEEP' && (
          <Button size="sm" variant={f.verdict === 'REMOVE' ? 'primary' : 'secondary'} icon={<FlaskConical size={13} />} loading={proving || running} onClick={onProve}
            title="Remove it in a copy of the repository, compile and run the tests">
            Try removing it
          </Button>
        )}
      </span>
    </li>
  );
}

/**
 * Declared dependencies the repository does not use - removing one removes its vulnerable jars with no upgrade risk.
 * Found by Maven (dependency:analyze), sorted for what Maven cannot see, provable by removing it in a copy.
 */
export function UnusedDependencies({ projectId }: { projectId: number }) {
  const q = useUnusedDependencies(projectId);
  const run = useRunDependencyAnalysis(projectId);
  const prove = useProveRemoval(projectId);
  const [showAll, setShowAll] = useState(false);
  const a = q.data;
  const unused = (a?.findings ?? []).filter((f) => f.finding === 'UNUSED_DECLARED');
  const undeclared = (a?.findings ?? []).filter((f) => f.finding === 'USED_UNDECLARED');
  const actionable = unused.filter((f) => f.verdict === 'REMOVE' || f.verdict === 'CHECK' || f.verdict === 'KEEP_CHANGE_SCOPE');
  const shown = showAll ? unused : actionable;
  const gain = unused.filter((f) => f.verdict === 'REMOVE').reduce((n, f) => n + totalOf(f.removesVulns), 0);

  return (
    <div className={styles.wrap}>
      <div className={styles.bar}>
        {a?.status === 'NOT_RUN' || !a ? (
          <span className={styles.muted}>Not analysed yet. Maven compiles a copy of the repository and lists what it declares but never uses (a few minutes).</span>
        ) : a.status === 'RUNNING' ? (
          <span className={styles.muted}>
            <Loader2 size={13} className={styles.spin} /> Maven is compiling a copy and analysing it… (started {a.startedAt ? formatDate(a.startedAt) : 'now'})
          </span>
        ) : a.status === 'DONE' ? (
          <span>
            <b>{unused.length}</b> declared but unused in {a.modules} module{a.modules === 1 ? '' : 's'} · <b className={styles.ok}>{unused.filter((f) => f.verdict === 'REMOVE').length}</b> probably removable
            {gain > 0 && <> (−{gain} vulnerabilities)</>} · {undeclared.length} used but not declared
            {a.error && <small className={styles.warn}> · {a.error}</small>}
          </span>
        ) : (
          <span className={styles.warn}>{a.status === 'UNSUPPORTED' ? a.error : `Analysis failed: ${a.error}`}</span>
        )}
        <Button size="sm" icon={a?.status === 'DONE' ? <Play size={13} /> : <PackageMinus size={13} />} loading={run.isPending || a?.status === 'RUNNING'} onClick={() => run.mutate()}>
          {a?.status === 'DONE' ? 'Analyse again' : 'Find unused dependencies'}
        </Button>
      </div>
      {a?.status === 'DONE' && (
        <>
          <ol className={styles.rows}>
            {shown.map((f) => (
              <Row key={f.id} f={f} onProve={() => prove.mutate(f.id)} proving={prove.isPending && prove.variables === f.id} />
            ))}
          </ol>
          {unused.length > actionable.length && (
            <button type="button" className={styles.more} onClick={() => setShowAll((s) => !s)}>
              {showAll ? 'Hide the ones to keep' : `Show ${unused.length - actionable.length} more that are needed at run time (drivers, logging, servers…)`}
            </button>
          )}
          {undeclared.length > 0 && (
            <details className={clsx(styles.undeclared)}>
              <summary>
                {undeclared.length} used but not declared - your code uses them, but they only arrive through another dependency
              </summary>
              <ul>
                {undeclared.map((f) => (
                  <li key={f.id}>
                    <b>{f.coordinate.split(':')[1]}</b> {f.version} <small>module {f.module}</small>
                  </li>
                ))}
              </ul>
            </details>
          )}
        </>
      )}
    </div>
  );
}
