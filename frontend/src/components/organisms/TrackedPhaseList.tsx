import clsx from 'clsx';
import { ArrowUpRight, CheckCircle2, ChevronRight, ScanLine } from 'lucide-react';
import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import type { ItemStatus, TrackedItem, TrackedPhase } from '@/api/types';
import { formatPercent, formatRelative } from '@/lib/format';
import { SeverityStrip } from '../molecules/SeverityStrip';
import { SolutionBadge } from '../molecules/SolutionBadge';
import { StatusSwitch } from '../molecules/StatusSwitch';
import { VersionChange } from '../molecules/VersionChange';
import { SolutionDetail } from './SolutionDetail';
import styles from './TrackedPhaseList.module.css';

const closed = (s: ItemStatus) => s === 'DONE' || s === 'SKIPPED';

function Row({ item, readOnly, onStatus, after }: {
  item: TrackedItem;
  readOnly: boolean;
  onStatus: (id: number, s: ItemStatus) => void;
  after: (key: string) => string | null;
}) {
  const [open, setOpen] = useState(false);
  const jars = item.solution.members.length;
  const prerequisite = item.prerequisites.map(after).filter(Boolean).join('; ') || null;
  return (
    <div className={clsx(styles.itemWrap, open && styles.itemOpen)}>
    <div className={clsx(styles.item, closed(item.status) && styles.closed)}>
      <button type="button" className={styles.what} onClick={() => setOpen((o) => !o)} aria-expanded={open} title="Show the change and the jars it fixes">
        <ChevronRight size={14} className={styles.itemChevron} />
        <span className={styles.repo}>{item.projectSlug.split('/').pop()}</span>
        <span className={styles.whatText}>
          <strong>{item.title}</strong>
          {item.kind === 'UPGRADE' && (
            <span className={styles.sub}>
              <SolutionBadge type={item.solution.type} />
              {jars > 0 && <small>{jars} vulnerable jar{jars === 1 ? '' : 's'}</small>}
              {item.fromVersion && item.toVersion && item.solution.type !== 'JAVA_MIGRATION' && (
                <VersionChange from={item.fromVersion} to={item.toVersion} />
              )}
            </span>
          )}
        </span>
      </button>
      <SeverityStrip counts={item.fixes} />
      <span className={styles.cost} title={item.reasons.join('\n')}>
        {item.cost} pt
      </span>
      <span className={styles.state}>
        <StatusSwitch value={item.status} disabled={readOnly} onChange={(s) => onStatus(item.id, s)} />
        {item.resolvedByScan && (
          <span className={styles.scan} title={`Confirmed by a scan ${formatRelative(item.statusChangedAt)}`}>
            <ScanLine size={13} /> scan
          </span>
        )}
      </span>
    </div>
      {open && (
        <>
          <SolutionDetail
            how={item.solution.how}
            members={item.solution.members}
            notes={item.solution.notes}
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
              Repository fix plan <ArrowUpRight size={13} />
            </Link>
          </div>
        </>
      )}
    </div>
  );
}

/** Phases with live completion; the current phase opens by default and finished work can be hidden. */
export function TrackedPhaseList({ phases, currentPhase, baselineRisk, readOnly, onStatus }: {
  phases: TrackedPhase[];
  currentPhase: number;
  baselineRisk: number;
  readOnly: boolean;
  onStatus: (itemId: number, status: ItemStatus) => void;
}) {
  const [open, setOpen] = useState<Set<number>>(() => new Set([currentPhase]));
  const [hideClosed, setHideClosed] = useState(false);
  const after = useMemo(() => {
    const m = new Map<string, string>();
    phases.forEach((p) => p.items.forEach((i) => m.set(i.itemKey, `${i.title.split(' - ')[0]} (phase ${p.number})`)));
    return (key: string) => m.get(key) ?? null;
  }, [phases]);
  const toggle = (n: number) =>
    setOpen((prev) => {
      const next = new Set(prev);
      if (next.has(n)) next.delete(n);
      else next.add(n);
      return next;
    });

  return (
    <div>
      <label className={styles.filter}>
        <input type="checkbox" checked={hideClosed} onChange={(e) => setHideClosed(e.target.checked)} />
        Hide finished items and phases
      </label>
      <ol className={styles.list}>
        {phases
          .filter((p) => !hideClosed || p.itemsDone < p.itemsTotal)
          .map((p) => {
            const complete = p.itemsDone === p.itemsTotal;
            const isOpen = open.has(p.number);
            return (
              <li key={p.number} className={clsx(styles.phase, p.number === currentPhase && styles.current, complete && styles.complete)}>
                <button type="button" className={styles.summary} onClick={() => toggle(p.number)} aria-expanded={isOpen}>
                  <span className={styles.name}>
                    <ChevronRight size={15} className={clsx(styles.chevron, isOpen && styles.chevronOpen)} />
                    {complete ? <CheckCircle2 size={16} className={styles.doneIcon} /> : null}
                    Phase {p.number}
                    {p.number === currentPhase && <span className={styles.now}>current</span>}
                  </span>
                  <span className={styles.progress}>
                    <span className={styles.bar}>
                      <span style={{ width: `${(p.itemsDone / Math.max(1, p.itemsTotal)) * 100}%` }} />
                    </span>
                    {p.itemsDone}/{p.itemsTotal} items
                  </span>
                  <span className={styles.meta}>
                    {p.pointsDone}/{p.pointsTotal} pt
                  </span>
                  <span className={styles.meta} title="Weighted risk the plan expects to remain after this phase">
                    plan: {formatPercent(p.plannedRiskAfter / Math.max(1, baselineRisk))} risk left
                  </span>
                </button>
                {isOpen && (
                  <div className={styles.items}>
                    {p.items
                      .filter((i) => !hideClosed || !closed(i.status))
                      .map((i) => (
                        <Row key={i.id} item={i} readOnly={readOnly} onStatus={onStatus} after={after} />
                      ))}
                  </div>
                )}
              </li>
            );
          })}
      </ol>
    </div>
  );
}
