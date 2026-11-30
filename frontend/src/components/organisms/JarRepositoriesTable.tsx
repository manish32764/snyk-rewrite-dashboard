import clsx from 'clsx';
import { ArrowDown, ArrowUp } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import type { How, JarHit, JarVersion } from '@/api/decisions';
import { Badge, type BadgeTone } from '@/components/atoms/Badge';
import { TextInput } from '@/components/atoms/Field';
import { Skeleton } from '@/components/atoms/Skeleton';
import { useJarSearch } from '@/hooks/decisions';
import styles from '@/pages/JarSearchPage.module.css';

const HOW: Record<How, { label: string; tone: BadgeTone; hint: string }> = {
  FORCED: { label: 'forced', tone: 'warn', hint: 'Runs a different version than its Spring Boot (or the jar that brings it in) would give it' },
  MANAGED: { label: 'from Spring Boot', tone: 'brand', hint: 'The version its Spring Boot release manages' },
  FROM_PARENT: { label: 'from a library', tone: 'neutral', hint: 'The version the jar that brings it in asks for' },
  DIRECT: { label: 'declared', tone: 'neutral', hint: 'Declared in its own build, not managed by Spring Boot' },
};

type SortKey = 'slug' | 'version' | 'how' | 'boot' | 'spring';
const vkey = (v: string | null) => (v ? v.split(/[.-]/).map((x) => (parseInt(x, 10) || 0).toString().padStart(6, '0')).join('.') : '');
const SORT: Record<SortKey, (h: JarHit) => string> = {
  slug: (h) => h.slug.toLowerCase(),
  version: (h) => vkey(h.version),
  how: (h) => h.how,
  boot: (h) => vkey(h.bootVersion),
  spring: (h) => vkey(h.springVersion),
};

/**
 * Every repository that runs the jar (optionally one version or a.b line): whether it forces that version or gets it
 * from Spring Boot or a library, and which Spring and frameworks it uses.
 */
export function JarRepositoriesTable({
  coordinate,
  versions,
  version,
  onVersion,
  forcedOnly,
  onForcedOnly,
}: {
  coordinate: string;
  versions: JarVersion[];
  version: string;
  onVersion: (v: string) => void;
  forcedOnly: boolean;
  onForcedOnly: (v: boolean) => void;
}) {
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: 'version', desc: true });
  const hits = useJarSearch(coordinate, version, forcedOnly);
  const rows = useMemo(() => {
    const f = SORT[sort.key];
    return [...(hits.data ?? [])].sort((a, b) => (sort.desc ? -1 : 1) * f(a).localeCompare(f(b)) || a.slug.localeCompare(b.slug));
  }, [hits.data, sort]);
  const repos = new Set(rows.map((r) => r.projectId)).size;
  const forced = new Set(rows.filter((r) => r.how === 'FORCED').map((r) => r.projectId)).size;
  const th = (k: SortKey, label: ReactNode) => (
    <th>
      <button type="button" className={clsx(styles.sort, sort.key === k && styles.sorted)} onClick={() => setSort((s) => ({ key: k, desc: s.key === k ? !s.desc : k !== 'slug' }))}>
        {label}
        {sort.key === k && (sort.desc ? <ArrowDown size={11} /> : <ArrowUp size={11} />)}
      </button>
    </th>
  );

  return (
    <>
      <div className={styles.form}>
        <TextInput placeholder="Version or line (optional): 1.5.36 or 1.5" value={version} onChange={(e) => onVersion(e.target.value.trim())} aria-label="Version" />
        <label className={styles.check}>
          <input type="checkbox" checked={forcedOnly} onChange={(e) => onForcedOnly(e.target.checked)} />
          Only where the version is forced
        </label>
      </div>
      {versions.length > 0 && (
        <div className={styles.versions}>
          <span>Versions in the portfolio:</span>
          {versions
            .filter((v) => v.repositories > 0)
            .slice(0, 30)
            .map((v) => (
              <button key={v.version} type="button" className={clsx(styles.vChip, version === v.version && styles.vOn)} onClick={() => onVersion(version === v.version ? '' : v.version)}>
                {v.version} <small>{v.repositories}</small>
              </button>
            ))}
        </div>
      )}
      {hits.isLoading ? (
        <Skeleton height={300} />
      ) : (
        <>
          <p className={styles.summary}>
            <b>{repos}</b> repositories run <b>{coordinate.split(':')[1]}</b>
            {version ? ` ${version}${version.split('.').length <= 2 ? '.x' : ''}` : ''} · <b>{forced}</b> of them force it
            {version && version.split('.').length > 2 ? ' · exact matches first, then the same a.b line' : ''}
          </p>
          <div className={styles.scroll}>
            <table className={styles.table}>
              <thead>
                <tr>
                  {th('slug', 'Repository')}
                  {th('version', 'Version')}
                  {th('how', 'How it gets this version')}
                  {th('boot', 'Spring Boot')}
                  {th('spring', 'Spring Framework')}
                  <th>Other frameworks</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((h) => (
                  <tr key={`${h.projectId}-${h.version}`}>
                    <td>
                      <Link to={`/projects/${h.projectId}`} className={styles.name}>
                        {h.slug}
                      </Link>
                    </td>
                    <td>
                      <b>{h.version}</b> {version && h.match !== 'EXACT' && <small className={styles.muted}>same line</small>}
                    </td>
                    <td>
                      <Badge tone={HOW[h.how].tone} title={HOW[h.how].hint}>
                        {HOW[h.how].label}
                      </Badge>
                      {h.how === 'FORCED' && h.expected && <small className={styles.muted}> {h.expectedFrom} gives {h.expected}</small>}
                      {h.parent && h.how !== 'FORCED' && <small className={styles.muted}> via {h.parent.split(':')[1]} {h.parentVersion}</small>}
                    </td>
                    <td>{h.bootVersion ?? <span className={styles.muted}>—</span>}</td>
                    <td>{h.springVersion ?? <span className={styles.muted}>—</span>}</td>
                    <td className={styles.fw}>
                      {h.frameworks
                        .filter((f) => f.name !== 'Spring Boot' && f.name !== 'Spring Framework')
                        .map((f) => (
                          <span key={f.name}>
                            {f.name} <small>{f.version}</small>
                          </span>
                        ))}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {rows.length === 0 && <p className={styles.empty}>No repository runs this jar{version ? ' on this version or line' : ''}{forcedOnly ? ' as a forced version' : ''}.</p>}
          </div>
        </>
      )}
    </>
  );
}
