import clsx from 'clsx';
import { ArrowUpRight, ChevronRight, PartyPopper } from 'lucide-react';
import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import type { PlanPhase, WorkItem } from '@/api/types';
import { formatNumber, formatPercent } from '@/lib/format';
import { Button } from '../atoms/Button';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import { SolutionBadge } from '../molecules/SolutionBadge';
import { VerdictBadge } from '../molecules/VerdictBadge';
import { VersionChange } from '../molecules/VersionChange';
import { SolutionDetail } from './SolutionDetail';
import styles from './PlanPhaseList.module.css';

const PAGE = 8;

/** One line per solution; opens to the build change and the vulnerable jars it fixes. */
export function ItemRow({ item, after }: { item: WorkItem; after: (id: string) => string | null }) {
  const [open, setOpen] = useState(false);
  const repo = item.projectSlug.split('/').pop();
  const upgrade = item.kind === 'UPGRADE';
  const jars = item.solution.members.length;
  const prerequisite = item.prerequisites.map(after).filter(Boolean).join('; ') || null;
  return (
    <div className={clsx(styles.itemWrap, open && styles.itemOpen)}>
      <button type="button" className={styles.item} onClick={() => setOpen((o) => !o)} aria-expanded={open}>
        <span className={styles.repo} title={item.projectSlug}>
          {repo}
        </span>
        <span className={styles.work}>
          <ChevronRight size={14} className={styles.itemChevron} />
          <span className={styles.workText}>
            <strong title={item.title}>{item.title}</strong>
            <span className={styles.sub}>
              {upgrade ? (
                <>
                  <SolutionBadge type={item.solution.type} />
                  {jars > 0 && <small>{jars} vulnerable jar{jars === 1 ? '' : 's'}</small>}
                  {item.fromVersion && item.toVersion && item.solution.type !== 'JAVA_MIGRATION' && (
                    <VersionChange from={item.fromVersion} to={item.toVersion} />
                  )}
                </>
              ) : (
                <small>code change · {item.packageName}</small>
              )}
              <span className={styles.outcome}>
                <SeverityStrip counts={item.fixes} />
                {upgrade && <VerdictBadge status={item.verdict ? 'COMPLETED' : null} verdict={item.verdict} />}
              </span>
            </span>
          </span>
        </span>
        <span className={styles.cost} title={item.reasons.join('\n')}>
          {item.cost} pt
        </span>
      </button>
      {open && (
        <>
          <SolutionDetail
            how={item.solution.how}
            members={item.solution.members}
            notes={[...item.solution.notes, ...item.reasons.map((r) => `Effort: ${r}`)]}
            requiredJava={item.solution.requiredJava}
            jakarta={item.solution.jakarta}
            after={prerequisite}
          />
          <div className={styles.links}>
            {item.analysisId && (
              <Link to={`/analyses/${item.analysisId}`}>
                Compatibility analysis <ArrowUpRight size={13} />
              </Link>
            )}
            <Link to={`/projects/${item.projectId}?tab=fixes`}>
              {repo} fix plan <ArrowUpRight size={13} />
            </Link>
          </div>
        </>
      )}
    </div>
  );
}

/** Title of every item by id, to say what an item waits for. */
function useTitles(phases: { number: number; items: { id: string; title: string }[] }[]) {
  return useMemo(() => {
    const m = new Map<string, string>();
    phases.forEach((p) => p.items.forEach((i) => m.set(i.id, `${i.title.split(' - ')[0]} (phase ${p.number})`)));
    return (id: string) => m.get(id) ?? null;
  }, [phases]);
}

/** Phases as an expandable list: what each delivers, what it costs, and which repositories it finishes. */
export function PlanPhaseList({ phases, capacity, riskNow }: { phases: PlanPhase[]; capacity: number; riskNow: number }) {
  const [open, setOpen] = useState<Set<number>>(() => new Set([1]));
  const [shown, setShown] = useState(PAGE);
  const after = useTitles(phases);
  const toggle = (n: number) =>
    setOpen((prev) => {
      const next = new Set(prev);
      if (next.has(n)) next.delete(n);
      else next.add(n);
      return next;
    });

  return (
    <div>
      <div className={styles.header}>
        <span>Phase</span>
        <span>Effort</span>
        <SeverityHeader label="Fixes" />
        <span>Risk left</span>
        <span>Repositories finished</span>
      </div>
      <ol className={styles.list}>
        {phases.slice(0, shown).map((p) => {
          const isOpen = open.has(p.number);
          return (
            <li key={p.number} className={clsx(styles.phase, isOpen && styles.open)}>
              <button type="button" className={styles.summary} onClick={() => toggle(p.number)} aria-expanded={isOpen}>
                <span className={styles.name}>
                  <ChevronRight size={15} className={styles.chevron} />
                  Phase {p.number}
                  <small>{p.items.length} items</small>
                </span>
                <span className={styles.effort}>
                  <span className={styles.bar}>
                    <span style={{ width: `${Math.min(100, (p.cost / capacity) * 100)}%` }} />
                  </span>
                  {p.cost}/{capacity}
                </span>
                <SeverityStrip counts={p.fixes} />
                <span className={styles.risk}>{formatPercent(p.remainingRiskAfter / (riskNow || 1))}</span>
                <span className={styles.done}>
                  {p.reposCompleted.length > 0 ? (
                    <>
                      <PartyPopper size={14} />
                      {p.reposCompleted.length <= 2
                        ? p.reposCompleted.map((s) => s.split('/').pop()).join(', ')
                        : `${p.reposCompleted.length} repositories`}
                    </>
                  ) : (
                    <span className={styles.none}>-</span>
                  )}
                </span>
              </button>
              {isOpen && (
                <div className={styles.items}>
                  {p.items.map((w) => (
                    <ItemRow key={w.id} item={w} after={after} />
                  ))}
                </div>
              )}
            </li>
          );
        })}
      </ol>
      {phases.length > shown && (
        <div className={styles.more}>
          <Button variant="ghost" onClick={() => setShown((n) => n + PAGE * 2)}>
            Show more phases ({formatNumber(phases.length - shown)} left)
          </Button>
        </div>
      )}
    </div>
  );
}
