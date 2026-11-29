import clsx from 'clsx';
import { ChevronRight, Info, RefreshCw, Star, Users } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import type { Cohort } from '@/api/decisions';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Skeleton } from '@/components/atoms/Skeleton';
import { PageLayout } from '@/components/templates/PageLayout';
import { useCohorts } from '@/hooks/decisions';
import { formatNumber, formatPercent } from '@/lib/format';
import { CohortMatrixDialog, SimilaritySettingsPanel } from '@/components/organisms/SimilarityViews';
import styles from './WavesPage.module.css';

/**
 * Which repositories to tackle first: the portfolio split into cohorts that share the same upgrade problem, each
 * with a pilot whose decisions and outcomes the others reuse, ordered by vulnerability reduction per effort.
 */
export function WavesPage() {
  const [refresh, setRefresh] = useState(false);
  const data = useCohorts(refresh);
  const [open, setOpen] = useState<number | null>(1);
  const d = data.data;
  const totalEffort = d ? d.cohorts.reduce((n, c) => n + c.effort, 0) : 0;
  const waves = [1, 2, 3].map((w) => {
    const list = d?.cohorts.filter((c) => c.wave === w) ?? [];
    return {
      wave: w,
      cohorts: list.length,
      repos: list.reduce((n, c) => n + c.members.length, 0),
      fixed: list.reduce((n, c) => n + c.fixable, 0),
      effort: list.reduce((n, c) => n + c.effort, 0),
    };
  });

  return (
    <PageLayout
      trail={[{ label: 'Migration waves' }]}
      title="Migration waves"
      description="Repositories that share vulnerabilities, Spring Boot line and Java are one cohort: migrate its pilot first, then the rest reuse its decisions, its code changes and what broke. Cohorts are ordered by vulnerabilities removed per unit of effort."
      actions={
        <Button variant="ghost" icon={<RefreshCw size={15} />} loading={data.isFetching} onClick={() => setRefresh(true)}>
          Recompute
        </Button>
      }
    >
      <SimilaritySettingsPanel />
      {!d ? (
        <Skeleton height={420} />
      ) : (
        <div className={styles.stack}>
          <div className={styles.kpis}>
            <div>
              <span>Repositories</span>
              <strong>{formatNumber(d.repositories)}</strong>
            </div>
            <div>
              <span>Cohorts</span>
              <strong>{formatNumber(d.cohorts.length)}</strong>
              <small>{d.cohorts.filter((c) => c.members.length > 1).length} with 2+ repositories</small>
            </div>
            <div>
              <span>Open today</span>
              <strong>{formatNumber(d.open)}</strong>
            </div>
            <div>
              <span>Removed by the recommended plans</span>
              <strong className={styles.good}>−{formatNumber(d.fixable)}</strong>
              <small>{formatPercent(d.fixable / Math.max(1, d.open))} of open</small>
            </div>
          </div>

          <section className={styles.waves}>
            <h3>Where each wave gets you</h3>
            <div className={styles.waveBar} role="img" aria-label="Effort share of each wave">
              {waves.map((w) =>
                w.effort > 0 ? (
                  <span key={w.wave} className={styles[`w${w.wave}`]} style={{ width: `${(w.effort / Math.max(1, totalEffort)) * 100}%` }}
                    title={`Wave ${w.wave}: ${w.repos} repositories, ${formatPercent(w.effort / Math.max(1, totalEffort))} of the effort, −${w.fixed} vulnerabilities`} />
                ) : null,
              )}
            </div>
            <div className={styles.waveLegend}>
              {waves.map((w) => (
                <div key={w.wave}>
                  <i className={styles[`w${w.wave}`]} />
                  <b>Wave {w.wave}</b>
                  <span>
                    {w.cohorts} cohorts · {w.repos} repos · {formatPercent(w.effort / Math.max(1, totalEffort))} of effort →{' '}
                    <b className={styles.good}>−{formatNumber(w.fixed)}</b> ({formatPercent(w.fixed / Math.max(1, d.fixable))} of reachable)
                  </span>
                </div>
              ))}
            </div>
          </section>

          <ol className={styles.cohorts}>
            {d.cohorts.map((c) => (
              <CohortCard key={c.rank} c={c} open={open === c.rank} onOpen={() => setOpen(open === c.rank ? null : c.rank)} />
            ))}
          </ol>

          <details className={styles.method}>
            <summary>
              <Info size={14} /> How cohorts, pilots and the order are computed
            </summary>
            <dl>
              {Object.entries(d.method).map(([k, v]) => (
                <div key={k}>
                  <dt>{k}</dt>
                  <dd>{v}</dd>
                </div>
              ))}
            </dl>
          </details>
        </div>
      )}
    </PageLayout>
  );
}

function CohortCard({ c, open, onOpen }: { c: Cohort; open: boolean; onOpen: () => void }) {
  const [matrix, setMatrix] = useState(false);
  const decided = c.members.filter((m) => m.decidedJava || m.decidedBoot).length;
  return (
    <li className={clsx(styles.cohort, open && styles.cohortOpen)}>
      <button type="button" className={styles.cohortHead} onClick={onOpen} aria-expanded={open}>
        <span className={styles.rank}>{c.rank}</span>
        <span className={styles.cohortTitle}>
          <strong>{c.name}</strong>
          <small>
            <Users size={11} /> {c.members.length} repositor{c.members.length === 1 ? 'y' : 'ies'} · pilot <b>{c.pilotSlug}</b>
            {c.target && <> · target {c.target}</>}
          </small>
        </span>
        <span className={styles.tags}>
          <Badge tone={c.wave === 1 ? 'brand' : 'neutral'}>wave {c.wave}</Badge>
          {c.jakarta && <Badge tone="warn">javax → jakarta</Badge>}
          {c.members.length > 1 && <Badge tone="ok">{formatPercent(c.sharedRatio)} vulns shared</Badge>}
          {decided > 0 && <Badge>{decided} decided</Badge>}
        </span>
        <span className={styles.num} title="Vulnerabilities the recommended plans remove">
          <b className={styles.good}>−{formatNumber(c.fixable)}</b>
          <small>of {formatNumber(c.open)}</small>
        </span>
        <span className={styles.num} title="Effort points (about one engineer-day each), pilot full price, followers discounted by similarity">
          <b>{c.effort.toFixed(1)}</b>
          <small>effort</small>
        </span>
        <span className={styles.num} title="Severity-weighted reduction per effort point: the sort key">
          <b>{formatNumber(Math.round(c.ratio))}</b>
          <small>value / effort</small>
        </span>
        <ChevronRight size={16} className={styles.chev} />
      </button>
      {open && (
        <div className={styles.cohortBody}>
          <p className={styles.cohortLinks}>
            {c.members.length > 1 && (
              <Button size="sm" onClick={() => setMatrix(true)}>
                How similar are they? (matrix)
              </Button>
            )}
            <Link to={`/similar?anchor=${c.pilotId}&cohort=${c.rank}`}>Open in Similar repositories to sort and choose →</Link>
          </p>
          {matrix && <CohortMatrixDialog rank={c.rank} onClose={() => setMatrix(false)} />}
          {c.sharedJars.length > 0 && (
            <p>
              <b>Vulnerable jars most members share</b> (fix once, reuse): {c.sharedJars.join(' · ')}
            </p>
          )}
          <table className={styles.members}>
            <thead>
              <tr>
                <th>Repository</th>
                <th>Today</th>
                <th>Recommended</th>
                <th>Decided</th>
                <th className={styles.r}>Fixed / open</th>
                <th className={styles.r}>Known API breaks</th>
                <th className={styles.r}>Code issues</th>
                <th className={styles.r}>Like pilot</th>
              </tr>
            </thead>
            <tbody>
              {c.members.map((m) => (
                <tr key={m.projectId} className={clsx(m.pilot && styles.pilot)}>
                  <td>
                    {m.pilot && <Star size={12} className={styles.star} />}
                    <Link to={`/projects/${m.projectId}`}>{m.slug}</Link>
                    {m.pilot && <small> pilot - do first</small>}
                  </td>
                  <td>
                    Java {m.javaNow ?? '?'}
                    {m.bootNow && ` · Boot ${m.bootNow}`}
                  </td>
                  <td>
                    {m.recJava ? `Java ${m.recJava}` : ''}
                    {m.recBoot && m.recBoot !== 'current' ? ` · Boot ${m.recBoot}` : m.recBoot ? ' · stay' : ''}
                  </td>
                  <td>
                    {m.decidedJava || m.decidedBoot
                      ? `${m.decidedJava ? `Java ${m.decidedJava}` : ''}${m.decidedBoot ? ` · ${m.decidedBoot === 'current' ? 'stay' : `Boot ${m.decidedBoot}`}` : ''}`
                      : '—'}
                  </td>
                  <td className={styles.r}>
                    {m.fixable} / {m.open}
                  </td>
                  <td className={styles.r}>{m.breaking || '—'}</td>
                  <td className={styles.r}>{m.codeOpen || '—'}</td>
                  <td className={styles.r}>{m.pilot ? '—' : formatPercent(m.similarityToPilot)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </li>
  );
}
