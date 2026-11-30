import clsx from 'clsx';
import { ArrowDown } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { CatalogEntry } from '@/api/decisions';
import { VulnCount, vulnScore } from '../molecules/VulnCount';
import styles from './VulnerableJarsTable.module.css';

type SortKey = 'vulns' | 'repos' | 'brings';
const SORT: Record<SortKey, (e: CatalogEntry) => number> = {
  vulns: (e) => vulnScore(e.vulns),
  repos: (e) => e.vulnerableRepositories * 1000 + e.repositories,
  brings: (e) => vulnScore(e.brings),
};

const artifact = (c: string) => c.split(':')[1] ?? c;

/** Every vulnerable jar (or jar bringing vulnerable ones) of the chosen framework: versions in use, Snyk counts, Snyk's advice. */
export function VulnerableJarsTable({ catalog, family, onPick }: { catalog: CatalogEntry[]; family: string; onPick: (coordinate: string) => void }) {
  const [sort, setSort] = useState<SortKey>('vulns');
  const [limit, setLimit] = useState(100);
  const rows = useMemo(
    () =>
      catalog
        .filter((e) => (!family || e.family === family) && (e.vulns.total > 0 || e.brings.total > 0))
        .sort((a, b) => SORT[sort](b) - SORT[sort](a) || a.coordinate.localeCompare(b.coordinate)),
    [catalog, family, sort],
  );
  const own = rows.filter((r) => r.vulns.total > 0).length;
  const th = (k: SortKey, label: string) => (
    <th>
      <button type="button" className={clsx(styles.sort, sort === k && styles.sorted)} onClick={() => setSort(k)}>
        {label} {sort === k && <ArrowDown size={11} />}
      </button>
    </th>
  );

  return (
    <section>
      <p className={styles.summary}>
        <b>{own}</b> vulnerable jars{family ? ` in ${family}` : ''} in the latest Snyk reports, plus <b>{rows.length - own}</b> clean jars that bring vulnerable ones in. Pick one to see its
        dependency tree and compare versions.
      </p>
      <div className={styles.scroll}>
        <table className={styles.table}>
          <thead>
            <tr>
              <th>Jar</th>
              {th('vulns', 'Open vulnerabilities (all versions)')}
              <th>Vulnerable versions in use</th>
              {th('repos', 'Repositories')}
              <th>Snyk recommends</th>
              {th('brings', 'Brings in (transitive)')}
            </tr>
          </thead>
          <tbody>
            {rows.slice(0, limit).map((e) => (
              <tr key={e.coordinate} onClick={() => onPick(e.coordinate)} className={styles.row}>
                <td>
                  <b className={styles.name}>{artifact(e.coordinate)}</b>
                  <small className={styles.muted}>
                    {e.coordinate.split(':')[0]}
                    {!family && <> · {e.family}</>}
                  </small>
                </td>
                <td>{e.vulns.total > 0 ? <VulnCount v={e.vulns} /> : <span className={styles.muted}>none</span>}</td>
                <td>
                  <span className={styles.versions}>
                    {e.vulnerableVersions.slice(0, 5).map((v) => (
                      <span key={v.version} className={styles.vchip} title={`${v.vulns.total} vulnerabilities, ${v.repositories} repositories`}>
                        {v.version} <small>{v.vulns.total}</small>
                      </span>
                    ))}
                    {e.vulnerableVersions.length > 5 && <small className={styles.muted}>+{e.vulnerableVersions.length - 5}</small>}
                  </span>
                </td>
                <td className={styles.num}>
                  {e.vulnerableRepositories > 0 && <b>{e.vulnerableRepositories}</b>}
                  {e.vulnerableRepositories > 0 && <small className={styles.muted}> vulnerable of </small>}
                  {e.repositories}
                  <small className={styles.muted}> · {e.directRepositories > 0 ? `direct in ${e.directRepositories}` : 'transitive only'}</small>
                </td>
                <td>
                  <span className={styles.recs}>
                    {e.recommended.slice(0, 3).map((r) => (
                      <span key={r.via + r.toVersion} title={`Snyk recommends this in ${r.repositories} repositories`}>
                        {r.via === e.coordinate ? '' : `${artifact(r.via)} `}→ <b>{r.toVersion}</b> <small className={styles.muted}>({r.repositories})</small>
                      </span>
                    ))}
                    {e.recommended.length > 3 && <small className={styles.muted}>+{e.recommended.length - 3} more</small>}
                  </span>
                </td>
                <td>
                  {e.brings.total > 0 ? (
                    <span className={styles.brings}>
                      <VulnCount v={e.brings} compact /> <small className={styles.muted}>via {e.bringsJars} jars</small>
                    </span>
                  ) : (
                    <span className={styles.muted}>—</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {rows.length > limit && (
          <button type="button" className={styles.moreBtn} onClick={() => setLimit((l) => l + 200)}>
            Show more ({rows.length - limit} left)
          </button>
        )}
        {rows.length === 0 && <p className={styles.empty}>No vulnerable jar{family ? ` in ${family}` : ''}.</p>}
      </div>
    </section>
  );
}
