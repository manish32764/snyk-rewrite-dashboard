import clsx from 'clsx';
import { Boxes, ChevronDown, FlaskConical, Hammer, Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import type { ReferenceCoverage, VerificationKind, VerificationRun } from '@/api/types';
import { formatRelative } from '@/lib/format';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import styles from './StepProof.module.css';

const VERDICT: Record<string, { tone: BadgeTone; label: string }> = {
  PASSED: { tone: 'ok', label: 'passed' },
  FAILED: { tone: 'bad', label: 'failed' },
  INCONCLUSIVE: { tone: 'warn', label: 'inconclusive' },
};

function Elapsed({ since }: { since: string }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);
  const s = Math.max(0, Math.round((now - new Date(since).getTime()) / 1000));
  return (
    <>
      {Math.floor(s / 60)}m {String(s % 60).padStart(2, '0')}s
    </>
  );
}

function Collapsible({ title, children }: { title: string; children: React.ReactNode }) {
  const [open, setOpen] = useState(false);
  return (
    <div className={styles.collapsible}>
      <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open}>
        <ChevronDown size={14} className={clsx(styles.chev, !open && styles.closed)} /> {title}
      </button>
      {open && children}
    </div>
  );
}

function Errors({ lines }: { lines: string[] | undefined }) {
  if (!lines?.length) return null;
  return <pre className={styles.errors}>{lines.join('\n')}</pre>;
}

function TwinResult({ run }: { run: VerificationRun }) {
  const r = run.result ?? {};
  return (
    <div className={styles.result}>
      {r.bootVersion && (
        <p className={styles.meta}>
          Spring Boot {r.bootVersion} · Java {r.javaRelease} ({r.jdk}) · {r.changes?.length ?? 0} version change(s) applied
          {r.spec?.module ? ` · settings from ${r.spec.module}` : ''}
        </p>
      )}
      {r.build && !r.build.ok && <Errors lines={r.build.errors} />}
      {r.startup && !r.startup.ok && <Errors lines={r.startup.errors} />}
      {Array.isArray(r.probes) && (
        <table className={styles.table}>
          <thead>
            <tr>
              <th>Request</th>
              <th>Expected</th>
              <th>Got</th>
              <th>Time</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {r.probes.map((p: { name: string; kind: string; size: number; expectStatus: number; status: number | null; ms: number; pass: boolean; why?: string; error?: string }) => (
              <tr key={p.name}>
                <td title={p.why ?? undefined}>
                  <strong>{p.name}</strong>
                  <small>
                    {p.kind.toLowerCase()}
                    {p.kind === 'MULTIPART' ? ` · ${(p.size / 1024 / 1024).toFixed(1)} MB` : p.kind === 'PING' ? '' : ` · ${p.size}`}
                  </small>
                </td>
                <td>{p.expectStatus}</td>
                <td title={p.error ?? undefined}>{p.status ?? (p.error ? 'refused' : '-')}</td>
                <td>{p.ms} ms</td>
                <td>{p.pass ? <Badge tone="ok">ok</Badge> : <Badge tone="bad">unexpected</Badge>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {r.spec?.notes && <p className={styles.meta}>Claude's design notes: {r.spec.notes}</p>}
      {r.pom && (
        <Collapsible title="Generated twin: pom.xml and application.properties">
          <pre className={styles.code}>{r.pom}</pre>
          <pre className={styles.code}>{r.applicationProperties}</pre>
        </Collapsible>
      )}
    </div>
  );
}

function BuildResult({ run }: { run: VerificationRun }) {
  const r = run.result ?? {};
  const t = r.tests;
  return (
    <div className={styles.result}>
      {Array.isArray(r.diff) && r.diff.length > 0 && (
        <Collapsible title={`What Claude changed in the copy (${r.diff.length} file${r.diff.length === 1 ? '' : 's'})`}>
          {r.diff.map((d: { file: string; removed: string[]; added: string[] }) => (
            <div key={d.file} className={styles.diff}>
              <strong>{d.file}</strong>
              <pre>
                {d.removed.map((l) => `- ${l.trim()}`).join('\n')}
                {d.removed.length && d.added.length ? '\n' : ''}
                {d.added.map((l) => `+ ${l.trim()}`).join('\n')}
              </pre>
            </div>
          ))}
        </Collapsible>
      )}
      {r.build?.modules && Object.keys(r.build.modules).length > 0 && (
        <div className={styles.modules}>
          {Object.entries(r.build.modules as Record<string, string>).map(([m, st]) => (
            <Badge key={m} tone={st === 'SUCCESS' ? 'ok' : st === 'FAILURE' ? 'bad' : 'neutral'} title={`${m}: ${st.toLowerCase()}`}>
              {m} {st === 'SUCCESS' ? '✓' : st === 'FAILURE' ? '✗' : '–'}
            </Badge>
          ))}
        </div>
      )}
      {t && (
        <p className={styles.meta}>
          Tests: <strong>{t.run}</strong> run · {t.failures} failed · {t.errors} errors · {t.skipped} skipped
          {r.build?.seconds ? ` · build ${Math.round(r.build.seconds / 60)} min` : ''}
          {r.jdk ? ` · ${r.jdk}` : ''}
        </p>
      )}
      {t?.failed?.length > 0 && (
        <Errors
          lines={t.failed.map((f: string) =>
            r.baseline && !(r.newFailures ?? []).includes(f) ? `fails before the change too: ${f}` : `NEW failure: ${f}`,
          )}
        />
      )}
      {r.build && !r.build.ok && <Errors lines={r.build.errors} />}
      {r.baseline && (
        <p className={styles.meta}>
          Unchanged copy: {r.baseline.ok ? 'builds and passes' : 'also fails'}
          {r.newFailures?.length ? ` · new failures caused by the step: ${r.newFailures.join(', ')}` : ''}
        </p>
      )}
    </div>
  );
}

function ProofBlock({ kind, run, onStart, starting, disabled, reference }: {
  kind: VerificationKind;
  run: VerificationRun | undefined;
  reference?: ReferenceCoverage;
  onStart: () => void;
  starting: boolean;
  disabled: boolean;
}) {
  const twin = kind === 'TWIN_APP';
  const active = run && (run.status === 'QUEUED' || run.status === 'RUNNING');
  const v = run?.verdict ? VERDICT[run.verdict] : undefined;
  return (
    <div className={styles.block}>
      <div className={styles.head}>
        <span className={styles.icon}>{twin ? <Boxes size={16} /> : <Hammer size={16} />}</span>
        <div className={styles.text}>
          <strong>{twin ? 'Twin app check' : 'Sandbox build with tests'}</strong>
          <span>
            {twin
              ? 'Claude (Sonnet) designs a small Spring Boot app with this repository’s libraries and settings after the step; it is built, started and sent real requests. Proves the library combination works - not the repository’s own code. ~3-6 min.'
              : 'Claude (Sonnet) applies the step to a throwaway copy of the repository; Maven builds the copy with its tests. Runs the repository’s own build on this machine. ~5-25 min.'}
          </span>
        </div>
        <Button
          variant={run ? 'secondary' : 'primary'}
          icon={active ? <Loader2 size={15} className={styles.spin} /> : <FlaskConical size={15} />}
          disabled={disabled || !!active}
          loading={starting}
          onClick={onStart}
        >
          {active ? 'Running…' : run ? 'Run again' : twin ? (reference?.covered ? 'Run here anyway' : 'Run twin check') : 'Build a copy'}
        </Button>
      </div>
      {twin && reference && (
        <div className={reference.covered ? styles.covered : styles.notCovered}>
          {reference.covered ? (
            <>
              <strong>Already proven for the portfolio.</strong> {reference.reason} Passed {formatRelative(reference.provenAt)}. A twin here is only
              needed to test this repository's own settings.{' '}
            </>
          ) : (
            <>
              <strong>Not proven by a reference app yet:</strong> {reference.reason}{' '}
            </>
          )}
          <Link to="/matrix">Compatibility matrix</Link>
        </div>
      )}
      {active && (
        <div className={styles.running}>
          <Loader2 size={14} className={styles.spin} />
          {run.status === 'QUEUED' ? 'Queued behind another check.' : run.progress ?? 'Starting'} · <Elapsed since={run.startedAt ?? run.requestedAt} />
        </div>
      )}
      {run && run.status === 'FAILED' && (
        <div className={styles.failed}>
          Could not complete ({formatRelative(run.finishedAt ?? run.requestedAt)}): {run.error}
        </div>
      )}
      {run && run.status === 'COMPLETED' && (
        <>
          <div className={styles.verdict}>
            {v && <Badge tone={v.tone}>{v.label}</Badge>}
            <span>{run.result?.summary}</span>
            <small>
              {formatRelative(run.finishedAt ?? run.requestedAt)}
              {run.costUsd != null ? ` · Claude $${run.costUsd.toFixed(2)}` : ''}
            </small>
          </div>
          {twin ? <TwinResult run={run} /> : <BuildResult run={run} />}
          {run.logTail && run.verdict !== 'PASSED' && (
            <Collapsible title="Log (last lines)">
              <pre className={styles.code}>{run.logTail}</pre>
            </Collapsible>
          )}
        </>
      )}
    </div>
  );
}

/** "Prove it": the two levels of proof for one step, side by side with their latest results. */
export function StepProof({ twin, build, onStart, starting, disabled, reference }: {
  reference?: ReferenceCoverage;
  twin: VerificationRun | undefined;
  build: VerificationRun | undefined;
  onStart: (kind: VerificationKind) => void;
  starting: boolean;
  disabled: boolean;
}) {
  return (
    <div className={styles.proof}>
      <span className={styles.title}>Prove it</span>
      <ProofBlock kind="TWIN_APP" run={twin} reference={reference} onStart={() => onStart('TWIN_APP')} starting={starting} disabled={disabled} />
      <ProofBlock kind="REPO_BUILD" run={build} onStart={() => onStart('REPO_BUILD')} starting={starting} disabled={disabled} />
    </div>
  );
}
