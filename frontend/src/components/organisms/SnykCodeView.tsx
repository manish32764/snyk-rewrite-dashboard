import clsx from 'clsx';
import { ChevronRight, FlaskConical, ShieldAlert, Wand2 } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { RuleGroup } from '@/api/decisions';
import { useCodeIssues, useCreateChangeSet } from '@/hooks/decisions';
import { formatNumber } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { EmptyState } from '../molecules/EmptyState';
import styles from './SnykCodeView.module.css';

const SEV_TONE = { CRITICAL: 'bad', HIGH: 'bad', MEDIUM: 'warn', LOW: 'neutral' } as const;

/**
 * Snyk Code (SAST) findings grouped by rule - what Snyk flags, why it matters and Snyk's standard fix - with the
 * flagged lines. Select issues (or a whole rule) and Claude writes the fixes as a reviewable patch.
 */
export function SnykCodeView({ projectId, onOpenChanges }: { projectId: number; onOpenChanges: () => void }) {
  const code = useCodeIssues(projectId);
  const create = useCreateChangeSet(projectId);
  const [selected, setSelected] = useState<Set<number>>(new Set());
  const [showTests, setShowTests] = useState(false);
  const [open, setOpen] = useState<string | null>(null);

  const rules = useMemo(() => (code.data?.rules ?? []).filter((r) => showTests || !r.tests), [code.data, showTests]);
  if (code.isLoading) return <Skeleton height={300} />;
  if (!code.data || code.data.open === 0) {
    return <EmptyState icon={<ShieldAlert size={24} />} title="No Snyk Code issues" body="The latest code scan of this repository has no open issues." />;
  }
  const d = code.data;
  const toggle = (ids: number[], on: boolean) =>
    setSelected((prev) => {
      const next = new Set(prev);
      ids.forEach((id) => (on ? next.add(id) : next.delete(id)));
      return next;
    });
  const fix = () => create.mutate({ kind: 'CODE_FIX', issueIds: [...selected] }, { onSuccess: () => { setSelected(new Set()); onOpenChanges(); } });

  return (
    <div className={styles.wrap}>
      <div className={styles.summary}>
        <div>
          <strong>{formatNumber(d.inProduction)}</strong> in application code
          <span className={styles.sep}>·</span>
          <strong>{formatNumber(d.inTests)}</strong> in tests
          <span className={styles.sep}>·</span>
          {(['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'] as const).map((s) =>
            d.bySeverity[s] ? (
              <Badge key={s} tone={SEV_TONE[s]}>
                {d.bySeverity[s]} {s.toLowerCase()}
              </Badge>
            ) : null,
          )}
        </div>
        <label className={styles.toggle}>
          <input type="checkbox" checked={showTests} onChange={(e) => setShowTests(e.target.checked)} /> show test-only rules
        </label>
        <Button variant="primary" icon={<Wand2 size={14} />} disabled={selected.size === 0 || !d.sourcesFound} loading={create.isPending} onClick={fix}
          title={d.sourcesFound ? 'Claude fixes the selected issues on a copy, compiles it and gives you a patch' : 'Sources not found on disk'}>
          Fix {selected.size || ''} with Claude
        </Button>
      </div>
      {create.isError && <p className={styles.error}>{(create.error as Error).message}</p>}

      <ol className={styles.rules}>
        {rules.map((r) => (
          <Rule key={r.ruleId} r={r} open={open === r.ruleId} onOpen={() => setOpen(open === r.ruleId ? null : r.ruleId)} selected={selected} onToggle={toggle} />
        ))}
      </ol>
    </div>
  );
}

function Rule({ r, open, onOpen, selected, onToggle }: {
  r: RuleGroup;
  open: boolean;
  onOpen: () => void;
  selected: Set<number>;
  onToggle: (ids: number[], on: boolean) => void;
}) {
  const ids = r.issues.map((i) => i.id).slice(0, 60);
  const all = ids.every((id) => selected.has(id));
  const some = ids.some((id) => selected.has(id));
  return (
    <li className={clsx(styles.rule, open && styles.ruleOpen)}>
      <div className={styles.ruleHead}>
        <input type="checkbox" checked={all} ref={(el) => { if (el) el.indeterminate = some && !all; }} onChange={() => onToggle(ids, !all)}
          aria-label={`Select ${r.title}`} title={r.count > 60 ? 'Selects the first 60 - one change set stays reviewable' : undefined} />
        <button type="button" className={styles.ruleMain} onClick={onOpen} aria-expanded={open}>
          <span className={styles.ruleTitle}>
            <strong>{r.title}</strong>
            <small>
              {r.ruleId}
              {r.cwe && ` · ${r.cwe}`}
              {r.tests && (
                <>
                  {' '}
                  · <FlaskConical size={11} /> tests
                </>
              )}
            </small>
          </span>
          {r.fix && <span className={styles.fixHint}>{r.fix}</span>}
          <Badge tone={SEV_TONE[r.severity]}>{r.severity.toLowerCase()}</Badge>
          <span className={styles.count}>
            <b>{r.count}</b> in {r.files} file{r.files === 1 ? '' : 's'}
          </span>
          <ChevronRight size={16} className={styles.chev} />
        </button>
      </div>
      {open && (
        <div className={styles.ruleBody}>
          {r.risk && (
            <p>
              <b>Why Snyk flags it:</b> {r.risk}
            </p>
          )}
          {r.fix && (
            <p>
              <b>Fix:</b> {r.fix}
            </p>
          )}
          <ul className={styles.issues}>
            {r.issues.slice(0, 100).map((i) => (
              <li key={i.id}>
                <label className={styles.issueHead}>
                  <input type="checkbox" checked={selected.has(i.id)} onChange={(e) => onToggle([i.id], e.target.checked)} />
                  <code>
                    {i.file}
                    {i.line ? `:${i.line}` : ''}
                  </code>
                </label>
                {i.snippet.length > 0 && (
                  <pre className={styles.snippet}>
                    {i.snippet.map((l) => (
                      <span key={l.number} className={clsx(l.flagged && styles.flagged)}>
                        <i>{l.number}</i>
                        {l.text}
                        {'\n'}
                      </span>
                    ))}
                  </pre>
                )}
              </li>
            ))}
            {r.issues.length > 100 && <li className={styles.more}>+{r.issues.length - 100} more</li>}
          </ul>
        </div>
      )}
    </li>
  );
}
