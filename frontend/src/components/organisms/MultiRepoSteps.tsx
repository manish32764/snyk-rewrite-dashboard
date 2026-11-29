import clsx from 'clsx';
import { CheckCircle2, ExternalLink } from 'lucide-react';
import { useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQueries } from '@tanstack/react-query';
import { projectApi } from '@/api/endpoints';
import type { FixSolution, RepoFixPlan, Scenario, UpgradeScenarios } from '@/api/types';
import { keys } from '@/hooks/queries';
import { formatNumber, formatPercent } from '@/lib/format';
import { totalOf } from '@/lib/severity';
import { Badge } from '../atoms/Badge';
import { Skeleton } from '../atoms/Skeleton';
import { SeverityStrip } from '../molecules/SeverityStrip';
import styles from './MultiRepoSteps.module.css';

const MAX = 12;
const artifact = (c: string) => c.split(':').pop() ?? c;
const isCloud = (g: FixSolution['group']) => g.lead.endsWith(':spring-cloud-dependencies');

/** The same decisions the repository planner uses: the saved Java and Spring Boot targets, else the best ones. */
function scenarioOf(sc: UpgradeScenarios): { scenario: Scenario; javaDecided: boolean; bootDecided: boolean } {
  const java = sc.java.find((j) => sc.javaTarget != null && j.release === sc.javaTarget) ?? sc.java.find((j) => j.current) ?? sc.java[0]!;
  const saved = java.boot.find((b) => b.target === sc.bootTarget && b.allowed);
  return {
    scenario: { java: java.release, boot: saved?.target ?? java.bestBoot ?? null },
    javaDecided: sc.javaTarget != null,
    bootDecided: !!saved,
  };
}

type Kind = 'patch' | 'library' | 'pin';
const KIND_OF = (g: FixSolution['group']): Kind => (g.kind === 'BOOT_PROPERTY' ? 'patch' : g.kind === 'VERSION_PIN' ? 'pin' : 'library');
const KIND_TITLE: Record<Kind, { title: string; hint: string }> = {
  patch: { title: 'Patch a library Spring Boot ships', hint: 'same release line, one property - lowest risk' },
  library: { title: 'Upgrade a library you declare', hint: 'vulnerable itself, or it brings vulnerable jars in' },
  pin: { title: 'Force a version - last resort', hint: 'no release of the library that brings the jar has the fix' },
};

interface LibRow {
  key: string;
  kind: Kind;
  name: string;
  cells: Map<number, FixSolution>;
}

/**
 * Several repositories' plans side by side, in the planner's steps: Java, Spring Boot (with Spring Cloud), then each
 * library change on its own row - the same library lines up across repositories, so a change needed everywhere, at
 * the same target, is decided once.
 */
export function MultiRepoSteps({ projectIds }: { projectIds: number[] }) {
  const ids = projectIds.slice(0, MAX);
  const scenarios = useQueries({
    queries: ids.map((id) => ({ queryKey: [...keys.project(id), 'scenarios'], queryFn: () => projectApi.scenarios(id), staleTime: 60_000 })),
  });
  const decided = scenarios.map((q) => (q.data && q.data.java.length ? scenarioOf(q.data) : null));
  const plans = useQueries({
    queries: ids.map((id, i) => ({
      queryKey: [...keys.project(id), 'fix-plan', decided[i]?.scenario ?? null],
      queryFn: () => projectApi.fixPlan(id, decided[i]!.scenario),
      enabled: !!decided[i],
      staleTime: 60_000,
    })),
  });

  const ready = plans.every((p, i) => p.data || (scenarios[i]?.data && !decided[i]));
  const repos = ids.map((id, i) => ({ id, sc: scenarios[i]?.data, d: decided[i], plan: plans[i]?.data as RepoFixPlan | undefined }));

  const libRows = useMemo(() => {
    const rows = new Map<string, LibRow>();
    repos.forEach((r) =>
      r.plan?.solutions
        .filter((s) => s.group.kind !== 'SPRING_BOOT' && !isCloud(s.group))
        .forEach((s) => {
          const kind = KIND_OF(s.group);
          const name = artifact(s.group.lead.replace(/-(bom|dependencies)$/, ''));
          const key = `${kind}:${name}`;
          const row = rows.get(key) ?? { key, kind, name, cells: new Map() };
          row.cells.set(r.id, s);
          rows.set(key, row);
        }),
    );
    // Changes most repositories share first, then the ones that fix the most.
    return [...rows.values()].sort(
      (a, b) =>
        b.cells.size - a.cells.size ||
        [...b.cells.values()].reduce((n, s) => n + totalOf(s.group.fixes), 0) - [...a.cells.values()].reduce((n, s) => n + totalOf(s.group.fixes), 0),
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [plans.map((p) => p.dataUpdatedAt).join()]);

  if (!ready) return <Skeleton height={360} />;
  const n = repos.length;
  const sameTarget = (row: LibRow) => row.cells.size === n && new Set([...row.cells.values()].map((s) => s.group.toVersion)).size === 1;
  const after = (r: (typeof repos)[number]) => {
    if (!r.plan) return null;
    const fixed = r.plan.solutions.reduce((m, s) => m + totalOf(s.group.fixes), 0);
    return { open: totalOf(r.plan.openNow), fixed };
  };

  const section = (title: string, hint?: string) => (
    <tr className={styles.section}>
      <th colSpan={n + 1}>
        {title} {hint && <small>{hint}</small>}
      </th>
    </tr>
  );

  return (
    <div className={styles.wrap}>
      {projectIds.length > MAX && <p className={styles.muted}>Showing the first {MAX} of {projectIds.length} repositories side by side.</p>}
      <div className={styles.scroll}>
        <table className={styles.table}>
          <thead>
            <tr>
              <th className={styles.corner}>Step</th>
              {repos.map((r) => (
                <th key={r.id} className={styles.repoHead}>
                  <Link to={`/projects/${r.id}`} title="Open its planner">
                    {r.sc?.slug ?? r.id} <ExternalLink size={11} />
                  </Link>
                  <small>
                    today: Java {r.sc?.javaNow ?? '?'}
                    {r.sc?.bootNow ? ` · Boot ${r.sc.bootNow}` : ''}
                  </small>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {section('1. Java')}
            <tr>
              <th className={styles.stepHead}>Java the code runs on</th>
              {repos.map((r) => {
                const j = r.sc?.java.find((x) => x.release === r.d?.scenario.java);
                return (
                  <td key={r.id}>
                    {!r.sc || !j ? (
                      '—'
                    ) : j.current ? (
                      <span className={styles.line}>
                        <b>Java {j.release}</b> <small className={styles.muted}>stay</small>
                      </span>
                    ) : (
                      <span className={styles.line}>
                        {r.sc.javaNow} → <b>Java {j.release}</b>
                      </span>
                    )}
                    {r.d && <Badge tone={r.d.javaDecided ? 'brand' : 'neutral'}>{r.d.javaDecided ? 'decided' : 'default'}</Badge>}
                  </td>
                );
              })}
            </tr>

            {repos.some((r) => r.sc?.bootNow) && (
              <>
                {section('2. Spring Boot', 'moves Spring Framework, Security, Tomcat, Jackson, Netty… together')}
                <tr>
                  <th className={styles.stepHead}>Spring Boot</th>
                  {repos.map((r) => {
                    const g = r.plan?.solutions.find((s) => s.group.kind === 'SPRING_BOOT')?.group;
                    return (
                      <td key={r.id}>
                        {!r.sc?.bootNow ? (
                          <span className={styles.muted}>no Spring Boot</span>
                        ) : g ? (
                          <>
                            <span className={styles.line}>
                              {g.fromVersion} → <b>{g.toVersion}</b>
                            </span>
                            <span className={styles.fix}>
                              −{formatNumber(totalOf(g.fixes))}
                              {g.step === 'NEXT_MAJOR' && <Badge tone="warn">major</Badge>}
                              {g.jakarta && <Badge tone="warn">jakarta</Badge>}
                            </span>
                          </>
                        ) : (
                          <span className={styles.line}>
                            <b>stay on {r.sc.bootNow}</b>
                          </span>
                        )}
                        {r.d && r.sc?.bootNow && <Badge tone={r.d.bootDecided ? 'brand' : 'neutral'}>{r.d.bootDecided ? 'decided' : 'default'}</Badge>}
                      </td>
                    );
                  })}
                </tr>
                {repos.some((r) => r.plan?.solutions.some((s) => isCloud(s.group))) && (
                  <tr>
                    <th className={styles.stepHead}>Spring Cloud</th>
                    {repos.map((r) => {
                      const g = r.plan?.solutions.find((s) => isCloud(s.group))?.group;
                      return (
                        <td key={r.id}>
                          {g ? (
                            <>
                              <span className={styles.line}>
                                → <b>{g.toVersion}</b>
                              </span>
                              <span className={styles.fix}>−{formatNumber(totalOf(g.fixes))}</span>
                            </>
                          ) : (
                            <span className={styles.muted}>—</span>
                          )}
                        </td>
                      );
                    })}
                  </tr>
                )}
              </>
            )}

            {(['patch', 'library', 'pin'] as Kind[]).map((kind) => {
              const rows = libRows.filter((r) => r.kind === kind);
              if (rows.length === 0) return null;
              return (
                <FragmentRows key={kind}>
                  {section(`3. ${KIND_TITLE[kind].title}`, KIND_TITLE[kind].hint)}
                  {rows.map((row) => (
                    <tr key={row.key}>
                      <th className={styles.stepHead}>
                        {row.name}
                        <small>
                          in {row.cells.size} of {n}
                          {sameTarget(row) && n > 1 && (
                            <>
                              {' '}
                              · <CheckCircle2 size={11} /> same target everywhere
                            </>
                          )}
                        </small>
                      </th>
                      {repos.map((r) => {
                        const s = row.cells.get(r.id);
                        return (
                          <td key={r.id} className={clsx(!s && styles.empty)}>
                            {s ? (
                              <>
                                <span className={styles.line}>
                                  {s.group.fromVersion} → <b>{s.group.toVersion}</b>
                                </span>
                                <span className={styles.fix} title={s.group.action}>
                                  −{formatNumber(totalOf(s.group.fixes))}
                                  {s.group.members.length > 1 && <small> · {s.group.members.length} jars</small>}
                                </span>
                              </>
                            ) : (
                              '—'
                            )}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </FragmentRows>
              );
            })}

            {section('Result')}
            <tr>
              <th className={styles.stepHead}>Still open (no fix within these decisions)</th>
              {repos.map((r) => (
                <td key={r.id}>{r.plan ? `${r.plan.noFix.length} jar${r.plan.noFix.length === 1 ? '' : 's'}` : '—'}</td>
              ))}
            </tr>
            <tr className={styles.total}>
              <th className={styles.stepHead}>Open → after</th>
              {repos.map((r) => {
                const a = after(r);
                return (
                  <td key={r.id}>
                    {a ? (
                      <>
                        <span className={styles.line}>
                          {formatNumber(a.open)} → <b>{formatNumber(a.open - a.fixed)}</b>
                        </span>
                        <span className={styles.fix}>
                          −{formatNumber(a.fixed)} ({formatPercent(a.fixed / Math.max(1, a.open))})
                        </span>
                        {r.plan && <SeverityStrip counts={r.plan.fixable} compact />}
                      </>
                    ) : (
                      '—'
                    )}
                  </td>
                );
              })}
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  );
}

function FragmentRows({ children }: { children: React.ReactNode }) {
  return <>{children}</>;
}
