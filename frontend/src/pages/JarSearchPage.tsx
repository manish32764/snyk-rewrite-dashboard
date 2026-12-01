import { FileJson, GitCompareArrows, ListTree, Server, ShieldAlert, Sigma } from 'lucide-react';
import { useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import type { JarVersion } from '@/api/decisions';
import { Skeleton } from '@/components/atoms/Skeleton';
import { Tabs } from '@/components/molecules/Tabs';
import { VulnCount } from '@/components/molecules/VulnCount';
import { DependencyTreeView, type TreeLayout } from '@/components/organisms/DependencyTreeView';
import { VersionRollupTable } from '@/components/organisms/VersionRollupTable';
import { JarPicker, familiesOf } from '@/components/organisms/JarPicker';
import { JarRepositoriesTable } from '@/components/organisms/JarRepositoriesTable';
import { SnykVersionTable } from '@/components/organisms/SnykVersionTable';
import { VersionCompare } from '@/components/organisms/VersionCompare';
import { VersionLandscapeChart } from '@/components/organisms/VersionLandscapeChart';
import { VulnerableJarsTable } from '@/components/organisms/VulnerableJarsTable';
import { PageLayout } from '@/components/templates/PageLayout';
import { useJarCatalog, useJarLandscape, useJarVersions } from '@/hooks/decisions';
import styles from './JarSearchPage.module.css';

type Tab = 'tree' | 'versions' | 'compare' | 'repos' | 'snyk';
const artifact = (c: string) => c.split(':')[1] ?? c;

/** The version most repositories run (newest on a tie). */
function mostUsed(versions: JarVersion[]) {
  return [...versions].filter((v) => v.repositories > 0).sort((a, b) => b.repositories - a.repositories)[0]?.version ?? null;
}

/**
 * Jar explorer. Pick a framework and a jar (vulnerable ones first) - or browse the vulnerable jars of a framework - then:
 * the dependency tree around a version (what brings it in, what it brings in, vulnerabilities on every node), every
 * version on a chart with its vulnerabilities and Snyk's recommendations, side-by-side comparison with a suggested pick,
 * and where it runs in the repositories.
 */
export function JarSearchPage() {
  const [params, setParams] = useSearchParams();
  const coordinate = params.get('jar');
  const family = params.get('family') ?? '';
  const vulnerableOnly = params.get('all') !== 'true';
  const tab = (params.get('tab') as Tab | null) ?? 'versions';
  const treeVersion = params.get('v');
  const compareParam = params.get('cmp');
  const catalog = useJarCatalog();
  const versions = useJarVersions(coordinate);
  const landscape = useJarLandscape(tab === 'compare' ? coordinate : null);

  const set = (changes: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    for (const [k, v] of Object.entries(changes)) {
      if (v === null || v === '') next.delete(k);
      else next.set(k, v);
    }
    setParams(next, { replace: true });
  };

  const entry = catalog.data?.find((e) => e.coordinate === coordinate);
  const vulnByVersion = useMemo(() => new Map((entry?.vulnerableVersions ?? []).map((v) => [v.version, v.vulns.total])), [entry]);
  const options = useMemo(
    () =>
      (versions.data ?? []).map((v) => ({
        version: v.version,
        label: [
          v.version,
          v.repositories > 0 ? `${v.repositories} repos` : 'no repo yet',
          vulnByVersion.has(v.version) ? `${vulnByVersion.get(v.version)} vulns` : null,
          v.recommendedFor > 0 ? `★ Snyk recommends (${v.recommendedFor})` : null,
        ]
          .filter(Boolean)
          .join(' · '),
      })),
    [versions.data, vulnByVersion],
  );
  const current = useMemo(() => mostUsed(versions.data ?? []), [versions.data]);

  // Default comparison: what most repositories run against Snyk's two most recommended versions (else the newest in use).
  const defaultCompare = useMemo(() => {
    const list = versions.data ?? [];
    const recs = [...list].filter((v) => v.recommendedFor > 0).sort((a, b) => b.recommendedFor - a.recommendedFor).slice(0, 2).map((v) => v.version);
    const out = [current, ...recs].filter((v): v is string => !!v);
    if (out.length < 2 && list[0]) out.push(list[0].version);
    return [...new Set(out)];
  }, [versions.data, current]);
  const compareVersions = compareParam != null ? compareParam.split(',').filter(Boolean) : defaultCompare;
  const setCompare = (v: string[]) => set({ cmp: v.join(',') || ',' });
  const toggleCompare = (v: string) => setCompare(compareVersions.includes(v) ? compareVersions.filter((x) => x !== v) : [...compareVersions, v].slice(-6));

  const pickJar = (c: string | null, v: string | null = null) => set({ jar: c, family: null, v, cmp: null, version: null, tab: c && tab !== 'versions' ? tab : null });
  const familySummary = useMemo(() => (catalog.data && family ? familiesOf(catalog.data).find((f) => f.name === family) : undefined), [catalog.data, family]);

  return (
    <PageLayout
      trail={[{ label: 'Jar search' }]}
      title="Jar search"
      description="Pick a framework family or a jar to see its vulnerabilities per version."
      actions={
        <a className={styles.exportAll} href="/api/jars/rollup/export-all" download title="Every family and jar version with vulnerabilities, as JSON trees in one zip (with index.json)">
          <FileJson size={15} /> Export all jars (JSON)
        </a>
      }
    >
      {catalog.isLoading || !catalog.data ? (
        <Skeleton height={60} />
      ) : (
        <JarPicker
          catalog={catalog.data}
          family={family}
          jar={coordinate}
          onFamily={(f) => set({ family: f, jar: null, v: null, cmp: null, version: null, tab: null })}
          onJar={(c) => pickJar(c)}
          onClear={() => set({ family: null, jar: null, v: null, cmp: null, version: null, tab: null })}
          vulnerableOnly={vulnerableOnly}
          onVulnerableOnly={(v) => set({ all: v ? null : 'true' })}
        />
      )}

      {!coordinate ? (
        catalog.data &&
        (family ? (
          <div className={styles.stack}>
            {familySummary && (
              <div className={styles.jarCard}>
                <div>
                  <h2>
                    <span className={styles.famTag}>Family</span> {family}
                  </h2>
                  <p>
                    {familySummary.jars} jars · {familySummary.vulnerable} vulnerable
                  </p>
                </div>
                <div className={styles.cardStats}>
                  <div>
                    <span>Open vulnerabilities (all jars, all versions in use)</span>
                    <VulnCount v={familySummary.vulns} />
                  </div>
                </div>
              </div>
            )}
            <VersionRollupTable key={family} scope={{ family }} title={family} />
          </div>
        ) : (
          <VulnerableJarsTable catalog={catalog.data} family="" onPick={(c) => pickJar(c)} />
        ))
      ) : (
        <>
          <div className={styles.jarCard}>
            <div>
              <h2>
                {artifact(coordinate)} <small>{coordinate.split(':')[0]}</small>
              </h2>
              {catalog.isLoading ? (
                <p>Loading…</p>
              ) : entry ? (
                <p>
                  {entry.family} · runs in {entry.repositories} repositories ({entry.directRepositories > 0 ? `declared directly in ${entry.directRepositories}` : 'always transitive'}) ·{' '}
                  {entry.versions} versions
                </p>
              ) : (
                <p>Not in any resolved dependency tree or Snyk report.</p>
              )}
            </div>
            {entry && (
              <div className={styles.cardStats}>
                <div>
                  <span>Own (all versions in use)</span>
                  <VulnCount v={entry.vulns} />
                  {entry.vulnerableRepositories > 0 && <small>in {entry.vulnerableRepositories} repositories</small>}
                </div>
                {entry.brings.total > 0 && (
                  <div>
                    <span>Brought in through it</span>
                    <VulnCount v={entry.brings} />
                    <small>in {entry.bringsJars} jars</small>
                  </div>
                )}
                {entry.recommended.length > 0 && (
                  <div>
                    <span>Snyk recommends</span>
                    <span className={styles.recs}>
                      {entry.recommended.slice(0, 4).map((r) => (
                        <span key={r.via + r.toVersion} title={`In ${r.repositories} repositories`}>
                          {r.via === coordinate ? 'upgrade' : `upgrade ${artifact(r.via)}`} to <b>{r.toVersion}</b> <small>({r.repositories})</small>
                        </span>
                      ))}
                    </span>
                  </div>
                )}
              </div>
            )}
          </div>

          <Tabs<Tab>
            items={[
              { key: 'versions', label: 'Versions', icon: <Sigma size={14} /> },
              { key: 'tree', label: 'Dependency tree', icon: <ListTree size={14} /> },
              { key: 'compare', label: 'Compare versions', icon: <GitCompareArrows size={14} /> },
              { key: 'repos', label: 'Repositories', icon: <Server size={14} />, count: entry?.repositories },
              { key: 'snyk', label: 'Snyk per version', icon: <ShieldAlert size={14} /> },
            ]}
            active={tab}
            onChange={(t) => set({ tab: t === 'versions' ? null : t })}
          />
          <div className={styles.tabBody}>
            {tab === 'tree' && (
              <DependencyTreeView
                coordinate={coordinate}
                version={treeVersion}
                versions={options}
                layout={(params.get('view') as TreeLayout | null) ?? 'map'}
                onLayout={(l) => set({ view: l === 'map' ? null : l })}
                onVersion={(v) => set({ v })}
                onPickJar={(c, v) => (c === coordinate ? set({ v }) : pickJar(c, v))}
              />
            )}
            {tab === 'versions' && (
              <VersionRollupTable key={coordinate} scope={{ coordinate }} title={artifact(coordinate)} onPickVersion={(v) => set({ tab: 'tree', v })} />
            )}
            {tab === 'compare' && (
              <div className={styles.stack}>
                {landscape.isLoading ? (
                  <Skeleton height={300} />
                ) : (
                  landscape.data && landscape.data.length > 0 && <VersionLandscapeChart coordinate={coordinate} points={landscape.data} selected={compareVersions} onToggle={toggleCompare} />
                )}
                {versions.isLoading ? <Skeleton height={200} /> : <VersionCompare coordinate={coordinate} selected={compareVersions} onChange={setCompare} options={options} current={current} />}
              </div>
            )}
            {tab === 'repos' && (
              <JarRepositoriesTable
                coordinate={coordinate}
                versions={versions.data ?? []}
                version={params.get('version') ?? ''}
                onVersion={(v) => set({ version: v })}
                forcedOnly={params.get('forced') === 'true'}
                onForcedOnly={(v) => set({ forced: v ? 'true' : null })}
              />
            )}
            {tab === 'snyk' && versions.data && versions.data.length > 0 && (
              <SnykVersionTable coordinate={coordinate} versions={versions.data.filter((v, i) => i < 60 || v.recommendedFor > 0)} />
            )}
          </div>
        </>
      )}
    </PageLayout>
  );
}
