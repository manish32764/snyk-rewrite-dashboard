import clsx from 'clsx';
import { useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Grid3x3, Hourglass, Route, Star, Target, X } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { decisionsApi, type CohortMember, type SimilarRepo } from '@/api/decisions';
import { inProgressApi, projectApi } from '@/api/endpoints';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Select, TextInput } from '@/components/atoms/Field';
import { Skeleton } from '@/components/atoms/Skeleton';
import { PageLayout } from '@/components/templates/PageLayout';
import { useCohorts, useSimilarRepos } from '@/hooks/decisions';
import { formatNumber } from '@/lib/format';
import { CohortMatrixDialog, PairMathDialog, SimilaritySettingsPanel } from '@/components/organisms/SimilarityViews';
import styles from './SimilarReposPage.module.css';

/** One repository with its cohort facts and - when an anchor is chosen - how similar it is to the anchor. */
interface Row extends CohortMember {
  cohortRank: number;
  cohortName: string;
  wave: number;
  sim: SimilarRepo | null;
}

type SortKey =
  | 'slug' | 'similarity' | 'vulns' | 'jars' | 'platform' | 'shared' | 'cohort' | 'java' | 'boot'
  | 'open' | 'fixable' | 'breaking' | 'code' | 'effort';

const SORTS: Record<SortKey, (r: Row) => number | string> = {
  slug: (r) => r.slug.toLowerCase(),
  similarity: (r) => r.sim?.similarity.total ?? -1,
  vulns: (r) => r.sim?.similarity.vulnerabilities ?? -1,
  jars: (r) => r.sim?.similarity.jars ?? -1,
  platform: (r) => r.sim?.similarity.platform ?? -1,
  shared: (r) => r.sim?.sharedAdvisories ?? -1,
  cohort: (r) => r.cohortRank,
  java: (r) => r.javaNow ?? 0,
  boot: (r) => bootRank(r.bootNow),
  open: (r) => r.open,
  fixable: (r) => r.fixable,
  breaking: (r) => r.breaking,
  code: (r) => r.codeOpen,
  effort: (r) => r.effort,
};

function bootRank(v: string | null) {
  if (!v) return -1;
  const [a = 0, b = 0, c = 0] = v.split(/[.-]/).map((x) => parseInt(x, 10) || 0);
  return a * 10_000 + b * 100 + c;
}
const pct = (n: number | undefined) => (n == null ? '—' : `${Math.round(n * 100)}%`);
const decision = (java: number | null, boot: string | null) =>
  java || boot ? [java ? `Java ${java}` : null, boot ? (boot === 'current' ? 'stay on Boot' : `Boot ${boot}`) : null].filter(Boolean).join(' · ') : null;

/**
 * Every repository, sortable, with its similarity to a chosen anchor repository. Choose repositories (similar ones,
 * a cohort, a Boot line...) and act on them together: plan them, give them the anchor's decisions, mark them in progress.
 */
export function SimilarReposPage() {
  const [params, setParams] = useSearchParams();
  const anchor = Number(params.get('anchor')) || null;
  const cohortFilter = params.get('cohort') ?? '';
  const cohorts = useCohorts();
  const similar = useSimilarRepos(anchor, 1000);
  const navigate = useNavigate();
  const qc = useQueryClient();

  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: anchor ? 'similarity' : 'cohort', desc: !!anchor });
  const [query, setQuery] = useState('');
  const [bootLine, setBootLine] = useState('');
  const [minSim, setMinSim] = useState(0);
  const [selected, setSelected] = useState<Set<number>>(new Set());
  const [busy, setBusy] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [matrixOf, setMatrixOf] = useState<number | null>(null);
  const [pairWith, setPairWith] = useState<number | null>(null);

  const all: Row[] = useMemo(() => {
    const bySim = new Map((similar.data ?? []).map((s) => [s.projectId, s]));
    return (cohorts.data?.cohorts ?? []).flatMap((c) =>
      c.members.map((m) => ({ ...m, cohortRank: c.rank, cohortName: c.name, wave: c.wave, sim: bySim.get(m.projectId) ?? null })),
    );
  }, [cohorts.data, similar.data]);
  const anchorRow = all.find((r) => r.projectId === anchor);
  const bootLines = useMemo(
    () => [...new Set(all.map((r) => (r.bootNow ? r.bootNow.split('.').slice(0, 2).join('.') : 'none')))].sort((a, b) => bootRank(b) - bootRank(a)),
    [all],
  );

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    const list = all.filter(
      (r) =>
        r.projectId !== anchor &&
        (!q || r.slug.toLowerCase().includes(q)) &&
        (!cohortFilter || String(r.cohortRank) === cohortFilter) &&
        (!bootLine || (r.bootNow ? r.bootNow.split('.').slice(0, 2).join('.') : 'none') === bootLine) &&
        (!anchor || (r.sim?.similarity.total ?? 0) * 100 >= minSim),
    );
    const f = SORTS[sort.key];
    return [...list].sort((a, b) => {
      const x = f(a);
      const y = f(b);
      const c = typeof x === 'string' ? x.localeCompare(String(y)) : x - (y as number);
      return sort.desc ? -c : c;
    });
  }, [all, anchor, query, cohortFilter, bootLine, minSim, sort]);

  const toggleSort = (key: SortKey) =>
    setSort((s) => (s.key === key ? { key, desc: !s.desc } : { key, desc: !['slug', 'cohort', 'java', 'boot'].includes(key) }));
  const toggle = (id: number) =>
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  const allShown = rows.length > 0 && rows.every((r) => selected.has(r.projectId));
  const setParam = (k: string, v: string) => {
    const next = new URLSearchParams(params);
    if (v) next.set(k, v);
    else next.delete(k);
    setParams(next, { replace: true });
  };
  const chosen = all.filter((r) => selected.has(r.projectId));
  const anchorDecision = anchorRow ? decision(anchorRow.decidedJava, anchorRow.decidedBoot) : null;

  const applyDecisions = async () => {
    if (!anchorRow) return;
    setBusy('apply');
    try {
      for (const r of chosen) {
        if (anchorRow.decidedJava) await projectApi.planJava(r.projectId, anchorRow.decidedJava > (r.javaNow ?? 0) ? anchorRow.decidedJava : null);
        if (anchorRow.decidedBoot) await decisionsApi.planBoot(r.projectId, anchorRow.decidedBoot);
      }
      await qc.invalidateQueries({ queryKey: ['cohorts'] });
      await qc.invalidateQueries({ queryKey: ['project'] });
      setMessage(`Gave ${chosen.length} repositories the decisions of ${anchorRow.slug} (${anchorDecision}). Each planner falls back to its own best option where a target does not apply.`);
    } finally {
      setBusy(null);
    }
  };
  const markInProgress = async () => {
    setBusy('progress');
    try {
      for (const r of chosen) await inProgressApi.mark(r.projectId, anchorRow ? `Similar to ${anchorRow.slug}` : 'Chosen together');
      await qc.invalidateQueries({ queryKey: ['in-progress'] });
      setMessage(`Marked ${chosen.length} repositories in progress.`);
    } finally {
      setBusy(null);
    }
  };

  const th = (k: SortKey, children: ReactNode, right?: boolean) => (
    <th key={k} className={clsx(right && styles.r)}>
      <button type="button" className={clsx(styles.sort, sort.key === k && styles.sorted)} onClick={() => toggleSort(k)}>
        {children}
        {sort.key === k && (sort.desc ? <ArrowDown size={11} /> : <ArrowUp size={11} />)}
      </button>
    </th>
  );

  return (
    <PageLayout
      trail={[{ label: 'Similar repositories' }]}
      title="Similar repositories"
      description="All repositories with their cohort, platform and risk. Pick an anchor repository to rank everything by how similar it is (shared Snyk vulnerabilities, vulnerable jars, Spring Boot line and Java, code rules), then choose repositories and act on them together."
    >
      <SimilaritySettingsPanel />

      <div className={styles.toolbar}>
        <label className={styles.anchor}>
          <Target size={14} />
          <span>Anchor</span>
          <Select<string>
            aria-label="Anchor repository"
            value={anchor ? String(anchor) : ''}
            placeholder="None - show all"
            onChange={(e) => {
              setParam('anchor', e.target.value);
              setSort(e.target.value ? { key: 'similarity', desc: true } : { key: 'cohort', desc: false });
            }}
            options={[...all].sort((a, b) => a.slug.localeCompare(b.slug)).map((r) => ({ value: String(r.projectId), label: r.slug }))}
          />
        </label>
        <TextInput placeholder="Filter by name…" value={query} onChange={(e) => setQuery(e.target.value)} aria-label="Filter repositories by name" />
        <Select<string>
          aria-label="Cohort"
          value={cohortFilter}
          placeholder="All cohorts"
          onChange={(e) => setParam('cohort', e.target.value)}
          options={(cohorts.data?.cohorts ?? []).map((c) => ({ value: String(c.rank), label: `#${c.rank} ${c.name} (${c.members.length})` }))}
        />
        <Select<string>
          aria-label="Spring Boot line"
          value={bootLine}
          placeholder="Any Spring Boot"
          onChange={(e) => setBootLine(e.target.value)}
          options={bootLines.map((b) => ({ value: b, label: b === 'none' ? 'No Spring Boot' : `Spring Boot ${b}.x` }))}
        />
        {cohortFilter && (
          <Button size="sm" icon={<Grid3x3 size={13} />} onClick={() => setMatrixOf(Number(cohortFilter))}>
            How similar is this cohort?
          </Button>
        )}
        {anchor && (
          <label className={styles.min}>
            <span>Similarity ≥ {minSim}%</span>
            <input type="range" min={0} max={90} step={5} value={minSim} onChange={(e) => setMinSim(Number(e.target.value))} />
          </label>
        )}
      </div>

      {anchorRow && (
        <div className={styles.anchorCard}>
          <Star size={14} />
          <Link to={`/projects/${anchorRow.projectId}`}>
            <strong>{anchorRow.slug}</strong>
          </Link>
          <span>
            Java {anchorRow.javaNow ?? '?'}
            {anchorRow.bootNow && ` · Spring Boot ${anchorRow.bootNow}`} · cohort #{anchorRow.cohortRank} {anchorRow.cohortName}
          </span>
          <span className={styles.muted}>{anchorDecision ? `decided: ${anchorDecision}` : 'no decision saved yet - decide in its planner to reuse it here'}</span>
        </div>
      )}

      <div className={clsx(styles.selection, selected.size > 0 && styles.selectionOn)} aria-live="polite">
        <span>
          <b>{selected.size}</b> chosen{selected.size > 0 && <small> · {formatNumber(chosen.reduce((n, r) => n + r.fixable, 0))} vulnerabilities their plans remove</small>}
        </span>
        <Button size="sm" variant="primary" icon={<Route size={13} />} disabled={!selected.size} onClick={() => navigate(`/plan?projects=${[...selected].join(',')}`)}>
          Plan them together
        </Button>
        <Button size="sm" icon={<Target size={13} />} disabled={!selected.size || !anchorDecision} loading={busy === 'apply'} onClick={() => void applyDecisions()}
          title={anchorDecision ? `Save ${anchorDecision} as the decision of every chosen repository` : 'Choose an anchor that has a saved decision'}>
          Use {anchorRow ? `${anchorRow.slug.split('/').pop()}'s` : "the anchor's"} decisions
        </Button>
        <Button size="sm" variant="ghost" icon={<Hourglass size={13} />} disabled={!selected.size} loading={busy === 'progress'} onClick={() => void markInProgress()}>
          Mark in progress
        </Button>
        {selected.size > 0 && (
          <Button size="sm" variant="ghost" icon={<X size={13} />} onClick={() => setSelected(new Set())}>
            Clear
          </Button>
        )}
        {message && <span className={styles.message}>{message}</span>}
      </div>

      {!cohorts.data || (anchor && similar.isLoading) ? (
        <Skeleton height={420} />
      ) : (
        <div className={styles.scroll}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th className={styles.cb}>
                  <input
                    type="checkbox"
                    checked={allShown}
                    aria-label="Choose every repository shown"
                    onChange={() =>
                      setSelected((prev) => {
                        const next = new Set(prev);
                        rows.forEach((r) => (allShown ? next.delete(r.projectId) : next.add(r.projectId)));
                        return next;
                      })
                    }
                  />
                </th>
                {th('slug', 'Repository')}
                {anchor && (
                  <>
                    {th('similarity', 'Similarity')}
                    {th('vulns', 'Vulns', true)}
                    {th('jars', 'Jars', true)}
                    {th('platform', 'Platform', true)}
                    {th('shared', 'Shared vulns', true)}
                  </>
                )}
                {th('cohort', 'Cohort')}
                {th('java', 'Java')}
                {th('boot', 'Spring Boot')}
                <th>Recommended</th>
                <th>Decided</th>
                {th('open', 'Open', true)}
                {th('fixable', 'Plan fixes', true)}
                {th('breaking', 'API breaks', true)}
                {th('code', 'Code issues', true)}
                {th('effort', 'Effort', true)}
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.projectId} className={clsx(selected.has(r.projectId) && styles.chosen)} onClick={() => toggle(r.projectId)}>
                  <td className={styles.cb} onClick={(e) => e.stopPropagation()}>
                    <input type="checkbox" checked={selected.has(r.projectId)} onChange={() => toggle(r.projectId)} aria-label={`Choose ${r.slug}`} />
                  </td>
                  <td onClick={(e) => e.stopPropagation()}>
                    <Link to={`/projects/${r.projectId}`} className={styles.name}>
                      {r.slug}
                    </Link>
                    {r.pilot && <Badge tone="brand">pilot</Badge>}
                    {r.sim?.reasons.length ? <small className={styles.reasons}>{r.sim.reasons.join(' · ')}</small> : null}
                  </td>
                  {anchor && (
                    <>
                      <td>
                        <span className={styles.simCell} role="button" tabIndex={0} title="Show the math"
                          onClick={(e) => { e.stopPropagation(); setPairWith(r.projectId); }}>
                          <span className={styles.simBar}>
                            <i style={{ width: `${Math.round((r.sim?.similarity.total ?? 0) * 100)}%` }} />
                          </span>
                          <b>{pct(r.sim?.similarity.total)}</b>
                        </span>
                      </td>
                      <td className={styles.r}>{pct(r.sim?.similarity.vulnerabilities)}</td>
                      <td className={styles.r}>{pct(r.sim?.similarity.jars)}</td>
                      <td className={styles.r}>{pct(r.sim?.similarity.platform)}</td>
                      <td className={styles.r}>{r.sim ? formatNumber(r.sim.sharedAdvisories) : '—'}</td>
                    </>
                  )}
                  <td>
                    <span className={styles.cohort} title={`${r.cohortName} - click for the cohort's similarity matrix`} role="button" tabIndex={0}
                      onClick={(e) => { e.stopPropagation(); setMatrixOf(r.cohortRank); }}>
                      #{r.cohortRank} <small>w{r.wave}</small>
                      {anchorRow && r.cohortRank === anchorRow.cohortRank && <Badge tone="ok">same</Badge>}
                    </span>
                  </td>
                  <td>{r.javaNow ?? '—'}</td>
                  <td>{r.bootNow ?? '—'}</td>
                  <td className={styles.muted}>{decision(r.recJava, r.recBoot) ?? '—'}</td>
                  <td>{decision(r.decidedJava, r.decidedBoot) ?? <span className={styles.muted}>—</span>}</td>
                  <td className={styles.r}>{formatNumber(r.open)}</td>
                  <td className={clsx(styles.r, styles.good)}>−{formatNumber(r.fixable)}</td>
                  <td className={styles.r}>{r.breaking || '—'}</td>
                  <td className={styles.r}>{r.codeOpen || '—'}</td>
                  <td className={styles.r}>{r.effort.toFixed(1)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {rows.length === 0 && <p className={styles.empty}>No repository matches these filters.</p>}
        </div>
      )}
      {matrixOf != null && <CohortMatrixDialog rank={matrixOf} onClose={() => setMatrixOf(null)} />}
      {pairWith != null && anchor && <PairMathDialog a={anchor} b={pairWith} onClose={() => setPairWith(null)} />}
    </PageLayout>
  );
}
