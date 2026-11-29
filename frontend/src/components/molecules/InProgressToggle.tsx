import clsx from 'clsx';
import { CircleCheck, CirclePlay, Pencil } from 'lucide-react';
import { useEffect, useRef, useState, type MouseEvent } from 'react';
import type { InProgressMark } from '@/api/types';
import { useInProgressActions, useInProgressMarks } from '@/hooks/queries';
import { formatDate } from '@/lib/format';
import { Button } from '../atoms/Button';
import styles from './InProgressToggle.module.css';

/**
 * Mark a repository "in progress" (with an optional note about what is being done), edit the note, or stop
 * tracking it. `compact` is the icon-only form used in tables.
 */
export function InProgressToggle({ projectId, compact }: { projectId: number; compact?: boolean }) {
  const marks = useInProgressMarks();
  const mark: InProgressMark | undefined = marks.data?.find((m) => m.projectId === projectId);
  const { mark: save, unmark } = useInProgressActions();
  const [open, setOpen] = useState(false);
  const [note, setNote] = useState('');
  const [confirmStop, setConfirmStop] = useState(false);
  const ref = useRef<HTMLSpanElement>(null);

  useEffect(() => {
    if (!open) return;
    const close = (e: globalThis.MouseEvent) => !ref.current?.contains(e.target as Node) && setOpen(false);
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    window.addEventListener('mousedown', close);
    window.addEventListener('keydown', esc);
    return () => {
      window.removeEventListener('mousedown', close);
      window.removeEventListener('keydown', esc);
    };
  }, [open]);

  const show = (e: MouseEvent) => {
    e.stopPropagation();
    setNote(mark?.note ?? '');
    setConfirmStop(false);
    setOpen((o) => !o);
  };
  const submit = () => save.mutate({ projectId, note: note.trim() || null }, { onSuccess: () => setOpen(false) });
  const title = mark ? `In progress since ${formatDate(mark.startedAt)}${mark.note ? ` - ${mark.note}` : ''}` : 'Mark as in progress';

  return (
    <span className={styles.wrap} ref={ref} onClick={(e) => e.stopPropagation()}>
      {compact ? (
        <button type="button" className={clsx(styles.icon, mark && styles.on)} onClick={show} title={title} aria-label={title} aria-pressed={!!mark}>
          {mark ? <CircleCheck size={17} /> : <CirclePlay size={17} />}
        </button>
      ) : (
        <Button
          variant={mark ? 'secondary' : 'primary'}
          icon={mark ? <Pencil size={14} /> : <CirclePlay size={15} />}
          onClick={show}
          title={title}
        >
          {mark ? 'In progress' : 'Mark in progress'}
        </Button>
      )}
      {open && (
        <div className={styles.popover} role="dialog" aria-label="Work in progress">
          <strong>{mark ? 'Work in progress' : 'Start working on this repository'}</strong>
          <p>
            {mark
              ? `Since ${formatDate(mark.startedAt)}. Progress is measured against the open vulnerabilities on that day.`
              : 'Today’s open vulnerabilities become the starting point for progress.'}
          </p>
          <textarea
            value={note}
            maxLength={500}
            rows={3}
            placeholder="What are you doing? e.g. Boot 3.5.16 upgrade, PR in review (optional)"
            onChange={(e) => setNote(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) submit();
            }}
            autoFocus
          />
          <div className={styles.actions}>
            {mark &&
              (confirmStop ? (
                <Button variant="danger" size="sm" loading={unmark.isPending} onClick={() => unmark.mutate(projectId, { onSuccess: () => setOpen(false) })}>
                  Confirm: stop and discard start
                </Button>
              ) : (
                <Button variant="ghost" size="sm" onClick={() => setConfirmStop(true)}>
                  Stop tracking
                </Button>
              ))}
            <Button variant="primary" size="sm" loading={save.isPending} onClick={submit}>
              {mark ? 'Save note' : 'Mark in progress'}
            </Button>
          </div>
          {(save.error || unmark.error) && <span className={styles.error}>{((save.error ?? unmark.error) as Error).message}</span>}
        </div>
      )}
    </span>
  );
}
