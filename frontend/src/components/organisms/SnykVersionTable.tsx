import clsx from 'clsx';
import { ChevronRight, ExternalLink, RefreshCw } from 'lucide-react';
import { Fragment, useMemo, useState } from 'react';
import type { JarVersion, VersionVulns } from '@/api/decisions';
import { useRefreshSnykVersions, useSnykVersions } from '@/hooks/decisions';
import { formatDate } from '@/lib/format';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import styles from './SnykVersionTable.module.css';

const SEV = [
  { key: 'critical', short: 'C', label: 'critical' },
  { key: 'high', short: 'H', label: 'high' },
  { key: 'medium', short: 'M', label: 'medium' },
  { key: 'low', short: 'L', label: 'low' },
] as const;

/** "1 H  4 M  2 L" - only the severities present, coloured. */
function Counts({ r }: { r: VersionVulns }) {
  if (r.total === 0) return <span className={styles.clean}>none</span>;
  return (
    <span className={styles.counts}>
      {SEV.filter((s) => r[s.key] > 0).map((s) => (
        <span key={s.key} className={clsx(styles.chip, styles[s.key])} title={`${r[s.key]} ${s.label}`}>
          {r[s.key]} {s.short}
        </span>
      ))}
      <b className={styles.total}>{r.total}</b>
    </span>
  );
}

/** One cell: "2 fewer - better" / "3 more - worse" / "same", with the severities that changed. */
function Change({ r, base }: { r: VersionVulns; base: VersionVulns }) {
  const net = r.total - base.total;
  const parts = SEV.map((s) => ({ s, n: r[s.key] - base[s.key] })).filter((p) => p.n !== 0);
  return (
    <span className={styles.change}>
      <b className={net < 0 ? styles.gain : net > 0 ? styles.loss : styles.same}>
        {net < 0 ? `${-net} fewer · better` : net > 0 ? `${net} more · worse` : 'same count'}
      </b>
      {parts.length > 0 && (
        <small className={styles.parts}>
          {parts.map((p) => `${p.n > 0 ? '+' : '−'}${Math.abs(p.n)} ${p.s.label}`).join(', ')}
        </small>
      )}
    </span>
  );
}

function Advisories({ title, tone, list }: { title: string; tone?: string; list: VersionVulns['vulns'] }) {
  return (
    <div>
      <b className={tone}>{title}</b>
      {list.length === 0 ? (
        <p className={styles.none}>none</p>
      ) : (
        <ul>
          {list.map((v) => (
            <li key={v.id}>
              <span className={clsx(styles.chip, styles[v.severity.toLowerCase() as 'high'])}>{v.severity.toLowerCase()}</span>{' '}
              <a href={`https://security.snyk.io/vuln/${v.id}`} target="_blank" rel="noreferrer">
                {v.title}
              </a>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/**
 * Every version of a jar with its Snyk vulnerabilities (Snyk's public database, fetched on request), each compared with
 * the version you pick: how many fewer or more, and which advisories it fixes or adds.
 */
export function SnykVersionTable({ coordinate, versions }: { coordinate: string; versions: JarVersion[] }) {
  const list = useMemo(() => versions.map((v) => v.version), [versions]);
  const repos = useMemo(() => new Map(versions.map((v) => [v.version, v.repositories])), [versions]);
  const recommended = useMemo(() => new Map(versions.map((v) => [v.version, v.recommendedFor])), [versions]);
  const [only, setOnly] = useState<'all' | 'recommended' | 'used'>('all');
  const stored = useSnykVersions(coordinate, list);
  const refresh = useRefreshSnykVersions();
  const [base, setBase] = useState<string | null>(null);
  const [open, setOpen] = useState<string | null>(null);

  const all = stored.data ?? [];
  const rows = all.filter((r) => only === 'all' || (only === 'recommended' ? (recommended.get(r.version) ?? 0) > 0 : (repos.get(r.version) ?? 0) > 0));
  const recCount = versions.filter((v) => v.recommendedFor > 0).length;
  const fetched = all.filter((r) => r.status === 'OK');
  // Default comparison: the version most repositories run today.
  const mostUsed = [...fetched].sort((a, b) => (repos.get(b.version) ?? 0) - (repos.get(a.version) ?? 0))[0];
  const baseline = fetched.find((r) => r.version === base) ?? mostUsed ?? null;
  const missing = all.filter((r) => r.status === 'NOT_FETCHED').length;
  const last = fetched.map((r) => r.fetchedAt).filter(Boolean).sort().pop();

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <div>
          <h3>Snyk vulnerabilities per version</h3>
          <p>
            From Snyk&rsquo;s vulnerability database (security.snyk.io): every version the portfolio runs, plus the versions Snyk recommends upgrading to (even when no repository runs
            them yet). Click a row to see which advisories it fixes or adds.
          </p>
        </div>
        <div className={styles.actions}>
          <Button variant={missing > 0 ? 'primary' : 'secondary'} icon={<RefreshCw size={14} />} loading={refresh.isPending} onClick={() => refresh.mutate({ coordinate, versions: list })}>
            {missing > 0 ? `Fetch from Snyk (${missing} versions)` : 'Refresh from Snyk'}
          </Button>
          <small>
            {refresh.isPending ? 'fetching, about a second per version…' : last ? `last fetched ${formatDate(last)}` : 'not fetched yet'}
          </small>
        </div>
      </header>
      {refresh.isError && <p className={styles.error}>{(refresh.error as Error).message}</p>}
      {fetched.length > 0 && (
        <div className={styles.toolbar}>
        <label className={styles.picker}>
          Compare every version with
          <select value={baseline?.version ?? ''} onChange={(e) => setBase(e.target.value)}>
            {fetched.map((r) => (
              <option key={r.version} value={r.version}>
                {r.version} ({repos.get(r.version) ?? 0} repos, {r.total} vulnerabilities{(recommended.get(r.version) ?? 0) > 0 ? ', Snyk recommends' : ''})
              </option>
            ))}
          </select>
        </label>
        <div className={styles.filter} role="group" aria-label="Which versions">
          {([['all', 'All'], ['recommended', 'Snyk recommends (' + recCount + ')'], ['used', 'In use']] as const).map(([k, label]) => (
            <button key={k} type="button" className={clsx(styles.fbtn, only === k && styles.fOn)} onClick={() => setOnly(k)}>
              {label}
            </button>
          ))}
        </div>
        </div>
      )}
      {stored.isLoading ? (
        <Skeleton height={200} />
      ) : (
        <div className={styles.scroll}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th>Version</th>
                <th>Used by</th>
                <th>Snyk vulnerabilities</th>
                <th>Compared with {baseline?.version ?? '—'}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => {
                const isBase = baseline?.version === r.version;
                const canOpen = r.status === 'OK' && baseline && !isBase;
                const ids = new Set(r.vulns.map((v) => v.id));
                const baseIds = new Set(baseline?.vulns.map((v) => v.id) ?? []);
                return (
                  <Fragment key={r.version}>
                    <tr className={clsx(isBase && styles.baseRow, canOpen && styles.clickable)} onClick={() => canOpen && setOpen(open === r.version ? null : r.version)}>
                      <td>
                        <span className={styles.ver}>
                          {canOpen && <ChevronRight size={12} className={clsx(styles.chev, open === r.version && styles.chevOpen)} />}
                          {r.version}
                          <a href={r.url} target="_blank" rel="noreferrer" title="Open on Snyk" onClick={(e) => e.stopPropagation()}>
                            <ExternalLink size={11} />
                          </a>
                        </span>
                      </td>
                      <td>
                        <span className={styles.usage}>
                          {(repos.get(r.version) ?? 0) > 0 ? (
                            <span>{repos.get(r.version)} repo{repos.get(r.version) === 1 ? '' : 's'}</span>
                          ) : (
                            <span className={styles.muted}>no repo yet</span>
                          )}
                          {(recommended.get(r.version) ?? 0) > 0 && (
                            <span className={styles.rec} title={'Snyk recommends upgrading to this version in ' + recommended.get(r.version) + ' repositories'}>
                              Snyk recommends · {recommended.get(r.version)} repo{recommended.get(r.version) === 1 ? '' : 's'}
                            </span>
                          )}
                        </span>
                      </td>
                      <td>
                        {r.status === 'OK' ? (
                          <Counts r={r} />
                        ) : (
                          <span className={styles.muted}>{r.status === 'NOT_FETCHED' ? 'not fetched yet' : r.status === 'NOT_FOUND' ? 'not in Snyk’s database' : 'fetch failed'}</span>
                        )}
                      </td>
                      <td>{isBase ? <span className={styles.muted}>this is the comparison version</span> : canOpen ? <Change r={r} base={baseline} /> : null}</td>
                    </tr>
                    {open === r.version && canOpen && (
                      <tr className={styles.detailRow}>
                        <td colSpan={4}>
                          <div className={styles.lists}>
                            <Advisories title={`Fixed compared with ${baseline.version}`} tone={styles.gain} list={baseline.vulns.filter((v) => !ids.has(v.id))} />
                            <Advisories title={`New compared with ${baseline.version}`} tone={styles.loss} list={r.vulns.filter((v) => !baseIds.has(v.id))} />
                          </div>
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
