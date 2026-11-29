import clsx from 'clsx';
import { CheckCircle2, CircleDashed, TriangleAlert } from 'lucide-react';
import styles from './EvidenceLadder.module.css';

export type EvidenceState = 'done' | 'warn' | 'missing';

export interface EvidenceRung {
  label: string;
  state: EvidenceState;
  detail: string;
}

const ICON = { done: CheckCircle2, warn: TriangleAlert, missing: CircleDashed };

/**
 * How sure are we that a change is safe? Each rung is a different kind of proof - from reading code to actually
 * running the application. Nothing claims more than was checked.
 */
export function EvidenceLadder({ rungs }: { rungs: EvidenceRung[] }) {
  return (
    <div className={styles.ladder}>
      <span className={styles.title}>How sure are we?</span>
      <ol>
        {rungs.map((r) => {
          const Icon = ICON[r.state];
          return (
            <li key={r.label} className={clsx(styles[r.state])} title={r.detail}>
              <Icon size={14} />
              <span>
                <strong>{r.label}</strong>
                <small>{r.detail}</small>
              </span>
            </li>
          );
        })}
      </ol>
    </div>
  );
}
