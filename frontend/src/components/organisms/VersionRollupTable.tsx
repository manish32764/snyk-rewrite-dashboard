import clsx from 'clsx';
import { ArrowDown, ChevronRight } from 'lucide-react';
import { Fragment, useMemo, useState } from 'react';
import type { RollupJar, RollupScope, RollupVersion, Vulns } from '@/api/decisions';
import { useRollup, useRollupDetail } from '@/hooks/decisions';
import { Skeleton } from '../atoms/Skeleton';
import { VulnCount, vulnScore } from '../molecules/VulnCount';
import styles from './VersionRollupTable.module.css';

const SEV = ['critical', 'high', 'medium', 'low'] as const;
const artifact = (c: string) => c.split(':')[1] ?? c;
const vkey = (v: string) => v.split(/[.-]/).map((x) => (parseInt(x, 10) || 0).toString().padStart(6, '0')).join('.');

type Sort = 'version' | 'total' | 'repos';

/** A thin stacked bar: the version's Σ by severity, scaled to the largest Σ in the table. */
function Bar({ v, max }: { v: Vulns; max: number }) {
  if (max <= 0) return null;
  return (
    <span className={styles.bar} aria-hidden>
      {SEV.map((s) => (v[s] > 0 ? <span key={s} className={styles[s]} style={{ width: `${(v[s] / max) * 100}%` }} /> : null))}
    </span>
  );
}

function Detail({ scope, version }: { scope: RollupScope; version: string }) {
  const detail = useRollupDetail(scope, version);
  if (detail.isLoading) return <Skeleton height={80} />;
  const list = detail.data ?? [];
  const own = list.filter((j) => j.own);
  const brought = list.filter((j) => !j.own);
  const group = (title: string, jars: RollupJar[]) =>
    jars.length > 0 && (
      <div className={styles.group}>
        <h5>
          {title} <small>({jars.length} jar{jars.length === 1 ? '' : 's'})</small>
        </h5>
        {jars.map((j) => (
          <div key={`${j.coordinate}@${j.version}`} className={styles.jar}>
            <div className={styles.jarHead}>
              <b>{artifact(j.coordinate)}</b> <span className={styles.ver}>{j.version}</span>
              <VulnCount v={j.vulns} showSource />
              {!j.own && (
                <small className={styles.muted}>
                  via {artifact(j.via)} · level {j.depth + 1}
                </small>
              )}
              <small className={styles.muted}>{j.repositories} repos</small>
            </div>
            {j.advisories.length > 0 && (
              <ul className={styles.advs}>
                {j.advisories.map((a) => (
                  <li key={a.id}>
                    <span className={clsx(styles.sev, styles[`s${a.severity.toLowerCase()}`])}>{a.severity[0]}</span>
                    {a.id.startsWith('SNYK-') ? (
                      <a href={`https://security.snyk.io/vuln/${a.id}`} target="_blank" rel="noreferrer">
                        {a.title}
                      </a>
                    ) : (
                      <span>{a.title}</span>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </div>
        ))}
      </div>
    );
  return (
    <div className={styles.detail}>
      {list.length === 0 && <p className={styles.muted}>No known vulnerability in this version or anything it brings in.</p>}
      {group('Own', own)}
      {group('Brought in (transitive)', brought)}
    </div>
  );
}

/**
 * Every version of a jar - or of a framework, meaning all its jars at that version - with Σ = the vulnerabilities of
 * those jars plus every distinct jar version they bring in, however deep. Expand a version to see each vulnerable jar and
 * its advisories.
 */
export function VersionRollupTable({ scope, title, onPickVersion }: { scope: RollupScope; title: string; onPickVersion?: (version: string) => void }) {
  const rollup = useRollup(scope);
  const [sort, setSort] = useState<Sort>('version');
  const [open, setOpen] = useState<string | null>(null);
  const [onlyUsed, setOnlyUsed] = useState(false);
  const isFamily = 'family' in scope;

  const rows = useMemo(() => {
    const list = (rollup.data ?? []).filter((r) => !onlyUsed || r.total.total > 0);
    const f: Record<Sort, (r: RollupVersion) => number | string> = {
      version: (r) => vkey(r.version),
      total: (r) => vulnScore(r.total),
      repos: (r) => r.repositories,
    };
    return [...list].sort((a, b) => {
      const x = f[sort](a);
      const y = f[sort](b);
      return x < y ? 1 : x > y ? -1 : 0;
    });
  }, [rollup.data, sort, onlyUsed]);
  const max = Math.max(0, ...rows.map((r) => r.total.total));

  if (rollup.isLoading) return <Skeleton height={200} />;
  if (!rollup.data || rollup.data.length === 0) return <p className={styles.muted}>No version of {title} runs in a repository with a resolved dependency tree.</p>;

  const th = (k: Sort, label: string) => (
    <th>
      <button type="button" className={clsx(styles.sort, sort === k && styles.sorted)} onClick={() => setSort(k)}>
        {label} {sort === k && <ArrowDown size={11} />}
      </button>
    </th>
  );

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <div>
          <h3>{title} - vulnerabilities per version, including what each version brings in</h3>
          <p>
            Σ = {isFamily ? `every ${title} jar at that version` : 'the jar'} plus every distinct jar version it brings in (each counted once, however many paths lead to it). Click a version to
            see every vulnerability behind its Σ.
          </p>
        </div>
        <label className={styles.check}>
          <input type="checkbox" checked={onlyUsed} onChange={(e) => setOnlyUsed(e.target.checked)} /> Only versions with vulnerabilities
        </label>
      </header>
      <table className={styles.table}>
        <thead>
          <tr>
            {th('version', 'Version')}
            {th('repos', 'Repositories')}
            {isFamily && <th>Jars</th>}
            {th('total', 'Σ total')}
            <th className={styles.barCol} />
            <th>Own</th>
            <th>Brought in</th>
            <th>Vulnerable jars</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <Fragment key={r.version}>
              <tr className={clsx(styles.row, open === r.version && styles.rowOpen)} onClick={() => setOpen(open === r.version ? null : r.version)}>
                <td>
                  <span className={styles.vcell}>
                    <ChevronRight size={12} className={clsx(styles.chev, open === r.version && styles.chevOpen)} />
                    <b>{r.version}</b>
                    {onPickVersion && (
                      <button
                        type="button"
                        className={styles.link}
                        onClick={(e) => {
                          e.stopPropagation();
                          onPickVersion(r.version);
                        }}
                      >
                        tree
                      </button>
                    )}
                  </span>
                </td>
                <td className={styles.num}>{r.repositories}</td>
                {isFamily && <td className={styles.num}>{r.jars}</td>}
                <td className={styles.total}>{r.total.total > 0 ? <VulnCount v={r.total} /> : <span className={styles.clean}>none</span>}</td>
                <td className={styles.barCol}>
                  <Bar v={r.total} max={max} />
                </td>
                <td>{r.own.total > 0 ? <VulnCount v={r.own} compact /> : <span className={styles.muted}>0</span>}</td>
                <td>{r.transitive.total > 0 ? <VulnCount v={r.transitive} compact /> : <span className={styles.muted}>0</span>}</td>
                <td className={styles.num}>
                  {r.vulnerableJars}
                  {r.unknownJars > 0 && <small className={styles.muted}> · {r.unknownJars} unknown</small>}
                </td>
              </tr>
              {open === r.version && (
                <tr className={styles.detailRow}>
                  <td colSpan={isFamily ? 8 : 7}>
                    <Detail scope={scope} version={r.version} />
                  </td>
                </tr>
              )}
            </Fragment>
          ))}
        </tbody>
      </table>
    </section>
  );
}
