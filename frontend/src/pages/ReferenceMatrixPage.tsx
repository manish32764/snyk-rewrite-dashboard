import clsx from 'clsx';
import { ArrowDown, ArrowUp, ChevronDown, FlaskConical, Loader2, PlayCircle } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import type { ReferenceCombination } from '@/api/types';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Select } from '@/components/atoms/Field';
import { Skeleton } from '@/components/atoms/Skeleton';
import { PageLayout } from '@/components/templates/PageLayout';
import { useReferenceActions, useReferenceMatrix } from '@/hooks/queries';
import { formatNumber, formatPercent, formatRelative } from '@/lib/format';
import styles from './ReferenceMatrixPage.module.css';

const SERVER: Record<string, string> = { tomcat: 'Tomcat', undertow: 'Undertow', jetty: 'Jetty' };
const shortStarter = (s: string) => s.replace('spring-boot-starter-', '');

type Status = 'passed' | 'failed' | 'running' | 'inconclusive' | 'notrun' | 'blocked';
const STATUS_ORDER: Status[] = ['failed', 'inconclusive', 'running', 'notrun', 'blocked', 'passed'];
const STATUS_LABEL: Record<Status, string> = {
  passed: 'Passed', failed: 'Failed', running: 'Running', inconclusive: 'Inconclusive', notrun: 'Not run', blocked: 'Cannot run',
};

function statusOf(r: ReferenceCombination): Status {
  if (r.blocked) return 'blocked';
  const run = r.latest;
  if (!run) return 'notrun';
  if (run.status === 'QUEUED' || run.status === 'RUNNING') return 'running';
  if (run.status === 'FAILED' || run.verdict === 'FAILED') return 'failed';
  return run.verdict === 'PASSED' ? 'passed' : 'inconclusive';
}
const testedAt = (r: ReferenceCombination) => (r.latest ? r.latest.finishedAt ?? r.latest.requestedAt : null);
const libraryName = (key: string) => key.replace('.version', '');

/** Orders Boot versions numerically: 3.5.16 after 3.5.9, 4.0.10 after 4.0.2. */
function compareVersions(a: string, b: string): number {
  const parts = (v: string) => v.split(/[.-]/).map((x) => parseInt(x, 10) || 0);
  const x = parts(a);
  const y = parts(b);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    const d = (x[i] ?? 0) - (y[i] ?? 0);
    if (d !== 0) return d;
  }
  return 0;
}

type SortKey = 'boot' | 'server' | 'repos' | 'steps' | 'proven' | 'libs' | 'result' | 'tested';
const COMPARE: Record<SortKey, (a: ReferenceCombination, b: ReferenceCombination) => number> = {
  boot: (a, b) => compareVersions(a.bootVersion, b.bootVersion),
  server: (a, b) => a.container.localeCompare(b.container) || compareVersions(a.bootVersion, b.bootVersion),
  repos: (a, b) => a.repos.length - b.repos.length || a.steps - b.steps,
  steps: (a, b) => a.steps - b.steps || a.repos.length - b.repos.length,
  proven: (a, b) => a.stepsProven / Math.max(1, a.steps) - b.stepsProven / Math.max(1, b.steps) || a.stepsProven - b.stepsProven,
  libs: (a, b) => a.overrides.length - b.overrides.length,
  result: (a, b) => STATUS_ORDER.indexOf(statusOf(a)) - STATUS_ORDER.indexOf(statusOf(b)),
  tested: (a, b) => (testedAt(a) ?? '').localeCompare(testedAt(b) ?? ''),
};

const COLUMNS: { key: SortKey; label: string; help: string; right?: boolean }[] = [
  { key: 'boot', label: 'Spring Boot', help: 'The Spring Boot version the repositories end up on.' },
  { key: 'server', label: 'Web server', help: 'The embedded server those repositories use.' },
  { key: 'repos', label: 'Repositories', help: 'How many repositories end up on this Spring Boot version and web server.', right: true },
  {
    key: 'proven',
    label: 'Proven changes',
    help: 'Spring Boot changes in those repositories’ plans (a Boot upgrade, or one library version set on top of Boot) that a passed run of this app proves.',
  },
  { key: 'result', label: 'Latest test', help: 'Whether the app builds, starts and serves requests with these versions, and when.' },
];

function Row({ r, onRun, starting }: { r: ReferenceCombination; onRun: () => void; starting: boolean }) {
  const [open, setOpen] = useState(false);
  const run = r.latest;
  const status = statusOf(r);
  const res = run?.result;
  const share = r.stepsProven / Math.max(1, r.steps);
  return (
    <>
      <tr className={clsx(styles.tr, open && styles.openRow)} onClick={() => setOpen((o) => !o)}>
        <td>
          <button type="button" className={styles.toggle} aria-expanded={open} onClick={(e) => { e.stopPropagation(); setOpen((o) => !o); }}>
            <ChevronDown size={15} className={clsx(styles.chev, !open && styles.closed)} />
            <strong>{r.bootVersion}</strong>
          </button>
        </td>
        <td>{SERVER[r.container] ?? r.container}</td>
        <td className={styles.r}>{formatNumber(r.repos.length)}</td>
        <td>
          <span className={styles.proven}>
            <span className={styles.meter} aria-hidden>
              <i style={{ width: `${share * 100}%` }} />
            </span>
            <span>
              {formatNumber(r.stepsProven)} of {formatNumber(r.steps)}
              {status === 'passed' && r.stepsProven < r.steps && (
                <small className={styles.rerun} title="The last passed run did not include some Spring Boot starters that repositories in this row now use. Run it again to cover them.">
                  run again for the rest
                </small>
              )}
            </span>
          </span>
        </td>
        <td>
          {status === 'blocked' ? (
            <Badge tone="warn" title={r.blocked ?? undefined}>cannot run</Badge>
          ) : status === 'notrun' ? (
            <span className={styles.muted}>not run yet</span>
          ) : status === 'running' ? (
            <span className={styles.running}>
              <Loader2 size={13} className={styles.spin} /> {run?.status === 'QUEUED' ? 'queued' : run?.progress ?? 'running'}
            </span>
          ) : (
            <span className={styles.state}>
              <Badge tone={status === 'passed' ? 'ok' : status === 'failed' ? 'bad' : 'warn'} title={run?.error ?? undefined}>
                {run?.status === 'FAILED' ? 'could not run' : status}
              </Badge>
              {testedAt(r) && <small>{formatRelative(testedAt(r)!)}</small>}
            </span>
          )}
        </td>
        <td className={styles.r} onClick={(e) => e.stopPropagation()}>
          <Button
            size="sm"
            variant={r.lastPassed ? 'secondary' : 'primary'}
            icon={<PlayCircle size={14} />}
            loading={starting}
            disabled={status === 'running' || status === 'blocked'}
            onClick={onRun}
          >
            {r.lastPassed ? 'Run again' : 'Run'}
          </Button>
        </td>
      </tr>
      {open && (
        <tr>
          <td colSpan={COLUMNS.length + 1} className={styles.detail}>
            {r.blocked && <p className={styles.blocked}>{r.blocked}</p>}
            {r.overrides.length > 0 && (
              <div>
                <span className={styles.label}>Library overrides in the test app</span>
                <table className={styles.libTable}>
                  <thead>
                    <tr>
                      <th>Library</th>
                      <th>Version tested</th>
                      <th>Versions the repository plans ask for (number of changes)</th>
                    </tr>
                  </thead>
                  <tbody>
                    {r.overrides.map((o) => (
                      <tr key={o.key}>
                        <td>{libraryName(o.key)}</td>
                        <td><b>{o.version}</b></td>
                        <td>
                          {Object.entries(o.requested).map(([v, n]) => `${v} (${n})`).join(' · ')}
                          {Object.keys(o.requested).length > 1 && <small> - the newest is tested; use it everywhere</small>}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            <div>
              <span className={styles.label}>Starters in the app ({r.starters.length}) - everything these repositories use</span>
              <div className={styles.chips}>
                {r.starters.length === 0 ? <span className={styles.muted}>web only</span> : r.starters.map((s) => <span key={s} className={styles.chip}>{shortStarter(s)}</span>)}
              </div>
            </div>
            <div>
              <span className={styles.label}>Repositories ({r.repos.length}) - the number is that repository&rsquo;s Boot changes</span>
              <div className={styles.repos}>
                {r.repos.map((p) => (
                  <Link key={p.projectId} to={`/projects/${p.projectId}`} title={`${p.steps} Boot change(s)`}>
                    {p.slug} <small>{p.steps}</small>
                  </Link>
                ))}
              </div>
            </div>
            {res && (
              <div>
                <span className={styles.label}>Latest run</span>
                <p className={styles.summary}>{res.summary}</p>
                {res.build && !res.build.ok && <pre className={styles.errors}>{(res.build.errors ?? []).join('\n')}</pre>}
                {res.startup && !res.startup.ok && <pre className={styles.errors}>{(res.startup.errors ?? []).join('\n')}</pre>}
                {Array.isArray(res.probes) && (
                  <ul className={styles.probes}>
                    {res.probes.map((p: { name: string; pass: boolean; status: number | null; ms: number; error?: string }) => (
                      <li key={p.name}>
                        {p.pass ? <Badge tone="ok">ok</Badge> : <Badge tone="bad">unexpected</Badge>} {p.name}
                        <small>
                          {' '}
                          · {p.status ?? (p.error ? 'refused' : '-')} · {p.ms} ms
                        </small>
                      </li>
                    ))}
                  </ul>
                )}
                {res.build?.seconds != null && (
                  <p className={styles.muted}>
                    Build {res.build.seconds}s{res.startup?.seconds != null ? ` · started in ${res.startup.seconds}s` : ''} · {res.jdk}
                  </p>
                )}
              </div>
            )}
            {run?.status === 'FAILED' && <pre className={styles.errors}>{run.error}</pre>}
          </td>
        </tr>
      )}
    </>
  );
}

function CombinationTable({ rows, onRun, startingKey }: { rows: ReferenceCombination[]; onRun: (key: string) => void; startingKey: string | undefined }) {
  // Newest Spring Boot first.
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: 'boot', desc: true });
  const [major, setMajor] = useState('');
  const [server, setServer] = useState('');
  const [status, setStatus] = useState('');

  const majors = useMemo(() => [...new Set(rows.map((r) => r.bootVersion.split('.')[0]!))].sort().reverse(), [rows]);
  const servers = useMemo(() => [...new Set(rows.map((r) => r.container))].sort(), [rows]);
  const shown = useMemo(
    () =>
      rows
        .filter((r) => (!major || r.bootVersion.split('.')[0] === major) && (!server || r.container === server) && (!status || statusOf(r) === status))
        // Ties: the combination most repositories use comes first, whichever way the column is sorted.
        .sort((a, b) => (sort.desc ? -1 : 1) * COMPARE[sort.key](a, b) || b.repos.length - a.repos.length),
    [rows, sort, major, server, status],
  );
  const toggleSort = (key: SortKey) =>
    setSort((s) => (s.key === key ? { key, desc: !s.desc } : { key, desc: key !== 'server' && key !== 'result' }));
  const repos = new Set(shown.flatMap((r) => r.repos.map((p) => p.projectId))).size;

  const header = (c: (typeof COLUMNS)[number]): ReactNode => (
    <th key={c.key} className={clsx(c.right && styles.r)} aria-sort={sort.key === c.key ? (sort.desc ? 'descending' : 'ascending') : 'none'}>
      <button type="button" className={clsx(styles.sort, sort.key === c.key && styles.sorted)} onClick={() => toggleSort(c.key)} title={`${c.help} Click to sort.`}>
        {c.label}
        {sort.key === c.key && (sort.desc ? <ArrowDown size={12} /> : <ArrowUp size={12} />)}
      </button>
    </th>
  );

  return (
    <Card
      title="Test apps by Spring Boot version"
      subtitle="One row = one small test app for a Spring Boot version and web server. It proves the Spring Boot changes of every repository that ends up there. Click a column to sort, a row for its libraries, starters and repositories."
      padded={false}
    >
      <div className={styles.filters}>
        <Select<string> aria-label="Spring Boot major version" value={major} placeholder="All Spring Boot versions" onChange={(e) => setMajor(e.target.value)}
          options={majors.map((m) => ({ value: m, label: `Spring Boot ${m}.x` }))} />
        <Select<string> aria-label="Web server" value={server} placeholder="All web servers" onChange={(e) => setServer(e.target.value)}
          options={servers.map((s) => ({ value: s, label: SERVER[s] ?? s }))} />
        <Select<string> aria-label="Test result" value={status} placeholder="Any result" onChange={(e) => setStatus(e.target.value)}
          options={STATUS_ORDER.map((s) => ({ value: s, label: STATUS_LABEL[s] }))} />
        <span className={styles.muted}>
          {shown.length} of {rows.length} apps · {repos} repositories
        </span>
      </div>
      <div className={styles.scroll}>
        <table className={styles.table}>
          <thead>
            <tr>
              {COLUMNS.map(header)}
              <th aria-label="Run" />
            </tr>
          </thead>
          <tbody>
            {shown.map((r) => (
              <Row key={r.key} r={r} onRun={() => onRun(r.key)} starting={startingKey === r.key} />
            ))}
          </tbody>
        </table>
        {shown.length === 0 && <p className={styles.blocked}>No test app matches these filters.</p>}
      </div>
    </Card>
  );
}

/**
 * The portfolio's compatibility matrix: every Spring Boot related fix-plan step reduced to the few combinations
 * that actually occur. One reference app per combination proves the steps of every repository it covers.
 */
export function ReferenceMatrixPage() {
  const matrix = useReferenceMatrix();
  const { run, runAll } = useReferenceActions();
  const m = matrix.data;
  const runs = m ? m.references.filter((r) => r.lastPassed).length : 0;
  const busy = m?.references.some((r) => r.latest && (r.latest.status === 'QUEUED' || r.latest.status === 'RUNNING'));

  return (
    <PageLayout
      trail={[{ label: 'Compatibility matrix' }]}
      title="Compatibility matrix"
      description="Spring Boot versions and overridden library versions are tested once for the whole portfolio, in small reference apps - not again in every repository."
      actions={
        <Button variant="primary" icon={<FlaskConical size={15} />} loading={runAll.isPending} disabled={!m || busy} onClick={() => runAll.mutate()}>
          Run all not yet proven
        </Button>
      }
    >
      {matrix.isLoading && <Skeleton height={300} />}
      {matrix.error && <Card padded>Could not compute the matrix: {(matrix.error as Error).message}</Card>}
      {runAll.error && <Card padded>{(runAll.error as Error).message}</Card>}
      {m && (
        <>
          <p className={styles.summaryLine}>
            <b>{formatNumber(m.summary.references)}</b> test apps cover the Spring Boot changes of <b>{formatNumber(m.summary.repositories)}</b> repositories ·{' '}
            <b className={styles.good}>{formatPercent(m.summary.stepsProven / Math.max(1, m.summary.steps))}</b> proven ({formatNumber(m.summary.stepsProven)} of{' '}
            {formatNumber(m.summary.steps)} changes) · {runs} of {m.summary.references} apps passed
            {m.summary.uncoveredSteps > 0 && <> · {m.summary.uncoveredSteps} not coverable (Spring Boot 1.x)</>}
          </p>
          <details className={styles.how}>
            <summary>How a change counts as proven</summary>
            <ul className={styles.rules}>
              <li>Same Spring Boot version and web server as the repository ends up on.</li>
              <li>Every library version the change sets is in the app at that patch or newer on the same line (when plans ask for different patches, the newest is tested - use it everywhere).</li>
              <li>Every Spring Boot starter the repository uses is in the app; the app builds, starts on Java 17 and serves requests (JSON, parameters, uploads).</li>
              <li>Not covered: the repository&rsquo;s own code and configuration - the repository&rsquo;s sandbox build checks that.</li>
            </ul>
          </details>

          <CombinationTable rows={m.references} onRun={(k) => run.mutate(k)} startingKey={run.isPending ? run.variables : undefined} />

          {m.uncovered.length > 0 && (
            <Card title="Not coverable by a reference app" padded={false}>
              <ul className={styles.uncovered}>
                {m.uncovered.map((u) => (
                  <li key={`${u.projectId}-${u.groupId}`}>
                    <Link to={`/projects/${u.projectId}`}>{u.slug}</Link> · {u.action} <small>- {u.reason}</small>
                  </li>
                ))}
              </ul>
            </Card>
          )}
        </>
      )}
    </PageLayout>
  );
}
