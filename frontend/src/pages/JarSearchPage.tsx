import clsx from 'clsx';
import { ArrowDown, ArrowUp, Search } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import type { How, JarHit } from '@/api/decisions';
import { Badge, type BadgeTone } from '@/components/atoms/Badge';
import { TextInput } from '@/components/atoms/Field';
import { Skeleton } from '@/components/atoms/Skeleton';
import { PageLayout } from '@/components/templates/PageLayout';
import { SnykVersionTable } from '@/components/organisms/SnykVersionTable';
import { useInventoryStatus, useJarSearch, useJarSuggest, useJarVersions } from '@/hooks/decisions';
import styles from './JarSearchPage.module.css';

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
 * Where a jar runs in the portfolio: type a jar (and optionally a version or an a.b line) and see every repository
 * that has it, whether it forces it or gets it from Spring Boot / a library, and which Spring and frameworks it uses.
 */
export function JarSearchPage() {
  const [params, setParams] = useSearchParams();
  const coordinate = params.get('jar');
  const [typed, setTyped] = useState(coordinate ?? '');
  const [version, setVersion] = useState(params.get('version') ?? '');
  const [forcedOnly, setForcedOnly] = useState(params.get('forced') === 'true');
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: 'version', desc: true });
  const suggest = useJarSuggest(coordinate === typed ? '' : typed);
  const versions = useJarVersions(coordinate);
  const hits = useJarSearch(coordinate, version, forcedOnly);
  const inventory = useInventoryStatus();

  const choose = (c: string) => {
    setTyped(c);
    const next = new URLSearchParams(params);
    next.set('jar', c);
    setParams(next, { replace: true });
  };
  const setVer = (v: string) => {
    setVersion(v);
    const next = new URLSearchParams(params);
    if (v) next.set('version', v);
    else next.delete('version');
    setParams(next, { replace: true });
  };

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
    <PageLayout
      trail={[{ label: 'Jar search' }]}
      title="Jar search"
      description="Type a jar and, if you like, a version (1.5.36) or a release line (1.5). See every repository that runs it, whether it forces that version or gets it from Spring Boot or a library, and which Spring and frameworks it uses."
    >
      <div className={styles.form}>
        <div className={styles.jarBox}>
          <TextInput icon={<Search size={15} />} placeholder="Jar name, e.g. logback-core or tomcat-embed-core" value={typed} onChange={(e) => setTyped(e.target.value)} aria-label="Jar name" />
          {typed && typed !== coordinate && (suggest.data?.length ?? 0) > 0 && (
            <ul className={styles.suggest}>
              {suggest.data!.map((s) => (
                <li key={s.coordinate}>
                  <button type="button" onClick={() => choose(s.coordinate)}>
                    <b>{s.coordinate.split(':')[1]}</b> <small>{s.coordinate.split(':')[0]}</small>
                    <span>
                      {s.repositories} repos · {s.versions} versions
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
        <TextInput placeholder="Version or line (optional): 1.5.36 or 1.5" value={version} onChange={(e) => setVer(e.target.value.trim())} aria-label="Version" />
        <label className={styles.check}>
          <input
            type="checkbox"
            checked={forcedOnly}
            onChange={(e) => {
              setForcedOnly(e.target.checked);
              const next = new URLSearchParams(params);
              if (e.target.checked) next.set('forced', 'true');
              else next.delete('forced');
              setParams(next, { replace: true });
            }}
          />
          Only where the version is forced
        </label>
        {inventory.data && (
          <small className={styles.muted}>
            {inventory.data.done} of {inventory.data.repositories} repositories resolved (mvn dependency:tree)
          </small>
        )}
      </div>

      {coordinate && versions.data && versions.data.length > 0 && (
        <div className={styles.versions}>
          <span>Versions of {coordinate.split(':')[1]} in the portfolio:</span>
          {versions.data.filter((v) => v.repositories > 0).slice(0, 30).map((v) => (
            <button key={v.version} type="button" className={clsx(styles.vChip, version === v.version && styles.vOn)} onClick={() => setVer(version === v.version ? '' : v.version)}>
              {v.version} <small>{v.repositories}</small>
            </button>
          ))}
        </div>
      )}

      {coordinate && versions.data && versions.data.length > 0 && <SnykVersionTable coordinate={coordinate} versions={versions.data.filter((v, i) => i < 60 || v.recommendedFor > 0)} />}

      {!coordinate ? (
        <p className={styles.muted}>Start typing a jar name and pick it from the list.</p>
      ) : hits.isLoading ? (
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
    </PageLayout>
  );
}
