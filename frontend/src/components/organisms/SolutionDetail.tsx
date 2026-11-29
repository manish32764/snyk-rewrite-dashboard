import { Check, Coffee, Copy, Lightbulb, Link2 } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import type { SolutionMember } from '@/api/types';
import { useUpgradeImpacts } from '@/hooks/queries';
import { type ImpactIndex, indexImpacts } from '@/lib/impact';
import { Badge } from '../atoms/Badge';
import { SolutionMembersTable } from './SolutionMembersTable';
import styles from './SolutionDetail.module.css';

function CopyButton({ text }: { text: string }) {
  const [done, setDone] = useState(false);
  return (
    <button
      type="button"
      className={styles.copy}
      onClick={(e) => {
        e.stopPropagation();
        void navigator.clipboard?.writeText(text).then(() => {
          setDone(true);
          setTimeout(() => setDone(false), 1500);
        });
      }}
      aria-label="Copy the build change"
    >
      {done ? <Check size={13} /> : <Copy size={13} />}
      {done ? 'Copied' : 'Copy'}
    </button>
  );
}

/**
 * Everything a developer needs to make one grouped change: the build-file edit, the vulnerable jars it fixes with
 * their vulnerability counts before and after, and what to watch out for. When the caller has no impact data, it
 * is fetched here (only once the detail is opened).
 */
export function SolutionDetail({ how, members, notes, requiredJava, jakarta, after, impacts, title, extra }: {
  how: string | null;
  members: SolutionMember[];
  notes: string[];
  requiredJava?: number | null;
  jakarta?: boolean;
  /** Human description of the item that must land first, if any. */
  after?: string | null;
  impacts?: ImpactIndex;
  title?: string;
  /** Extra content above the build change (e.g. Claude's decision). */
  extra?: ReactNode;
}) {
  const rows = useMemo(
    () => (impacts ? [] : members.filter((m) => m.toVersion).map((m) => ({ packageName: m.packageName, fromVersion: m.fromVersion, toVersion: m.toVersion! }))),
    [impacts, members],
  );
  const fetched = useUpgradeImpacts(rows);
  const index = useMemo(() => impacts ?? indexImpacts(fetched.data), [impacts, fetched.data]);

  return (
    <div className={styles.detail} onClick={(e) => e.stopPropagation()}>
      {(after || requiredJava || jakarta) && (
        <div className={styles.facts}>
          {after && (
            <span className={styles.after}>
              <Link2 size={13} /> After: {after}
            </span>
          )}
          {requiredJava && (
            <Badge tone="neutral" icon={<Coffee size={11} />}>
              runs on Java {requiredJava}+
            </Badge>
          )}
          {jakarta && <Badge tone="warn">javax → jakarta</Badge>}
        </div>
      )}
      {extra}
      {how && (
        <div className={styles.how}>
          <div className={styles.howHead}>
            <span>Change in your build</span>
            <CopyButton text={how} />
          </div>
          <pre>{how}</pre>
        </div>
      )}
      {members.length > 0 && <SolutionMembersTable members={members} impacts={index} title={title} />}
      {notes.length > 0 && (
        <ul className={styles.notes}>
          {notes.map((n) => (
            <li key={n}>
              <Lightbulb size={13} />
              {n}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
