import clsx from 'clsx';
import { CheckCircle2, Download, FileCode2, Loader2, Wand2, XCircle } from 'lucide-react';
import { useState } from 'react';
import { decisionsApi, type ChangeSet } from '@/api/decisions';
import { useChangeSets, usePatch } from '@/hooks/decisions';
import { formatDate } from '@/lib/format';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Skeleton } from '../atoms/Skeleton';
import { EmptyState } from '../molecules/EmptyState';
import styles from './ChangeSetsView.module.css';

const VERDICT: Record<string, { tone: BadgeTone; label: string }> = {
  COMPILES: { tone: 'ok', label: 'compiles' },
  DOES_NOT_COMPILE: { tone: 'bad', label: 'does not compile yet' },
  NOT_BUILT: { tone: 'neutral', label: 'not compiled (not Maven)' },
  NO_CHANGE: { tone: 'neutral', label: 'no change needed' },
};

/** Code changes written by Claude: the patch to review and apply, whether it compiles, and what is left to a person. */
export function ChangeSetsView({ projectId }: { projectId: number }) {
  const sets = useChangeSets(projectId);
  const [openId, setOpenId] = useState<number | null>(null);
  if (sets.isLoading) return <Skeleton height={240} />;
  if (!sets.data?.length) {
    return (
      <EmptyState
        icon={<Wand2 size={24} />}
        title="No code changes yet"
        body="In the Upgrade planner, “Write the code changes” makes Claude apply your decisions (build files and code). In Snyk findings → Code, select issues and “Fix with Claude”. Each run gives a patch that compiles - or the errors still left."
      />
    );
  }
  const current = openId ?? sets.data[0]!.id;
  return (
    <div className={styles.layout}>
      <ol className={styles.list}>
        {sets.data.map((c) => (
          <li key={c.id}>
            <button type="button" className={clsx(styles.item, c.id === current && styles.active)} onClick={() => setOpenId(c.id)}>
              <Status c={c} />
              <span>
                <strong>{c.title}</strong>
                <small>
                  #{c.id} · {formatDate(c.requestedAt)}
                  {c.costUsd ? ` · $${c.costUsd.toFixed(2)}` : ''}
                </small>
              </span>
            </button>
          </li>
        ))}
      </ol>
      <Detail c={sets.data.find((c) => c.id === current)!} />
    </div>
  );
}

function Status({ c }: { c: ChangeSet }) {
  if (c.status === 'QUEUED' || c.status === 'RUNNING') return <Loader2 size={16} className={styles.spin} />;
  if (c.status === 'FAILED' || c.verdict === 'DOES_NOT_COMPILE') return <XCircle size={16} className={styles.bad} />;
  return <CheckCircle2 size={16} className={styles.ok} />;
}

function Detail({ c }: { c: ChangeSet }) {
  const patch = usePatch(c.hasPatch && c.status === 'COMPLETED' ? c.id : null);
  const r = c.result;
  const v = c.verdict ? VERDICT[c.verdict] : null;
  return (
    <section className={styles.detail}>
      <header>
        <h3>{c.title}</h3>
        {v && <Badge tone={v.tone}>{v.label}</Badge>}
        {c.status !== 'COMPLETED' && <Badge tone={c.status === 'FAILED' ? 'bad' : 'brand'}>{c.status.toLowerCase()}</Badge>}
        {c.hasPatch && (
          <a className={styles.download} href={decisionsApi.patchUrl(c.id)} download>
            <Download size={14} /> change-set-{c.id}.patch
          </a>
        )}
      </header>
      {c.progress && <p className={styles.progress}><Loader2 size={13} className={styles.spin} /> {c.progress}</p>}
      {c.error && <p className={styles.errorText}>{c.error}</p>}
      {r?.summary && <p className={styles.summary}>{r.summary}</p>}
      {c.hasPatch && (
        <p className={styles.howto}>
          Apply in the repository: <code>git apply change-set-{c.id}.patch</code> - then run the tests and review like any pull request.
        </p>
      )}
      {r?.report?.manualFollowUps && r.report.manualFollowUps.length > 0 && (
        <div className={styles.box}>
          <h4>Still for a person to check</h4>
          <ul>{r.report.manualFollowUps.map((m, i) => <li key={i}>{m}</li>)}</ul>
        </div>
      )}
      {r?.report?.risks && r.report.risks.length > 0 && (
        <div className={styles.box}>
          <h4>Risks Claude sees</h4>
          <ul>{r.report.risks.map((m, i) => <li key={i}>{m}</li>)}</ul>
        </div>
      )}
      {r?.report?.fixes && (
        <div className={styles.box}>
          <h4>Snyk Code issues</h4>
          <ul>
            {r.report.fixes.map((f) => (
              <li key={f.issueId}>
                <Badge tone={f.fixed ? 'ok' : 'warn'}>{f.fixed ? 'fixed' : 'left'}</Badge> <code>{f.file}</code> {f.change || f.reason}
              </li>
            ))}
          </ul>
        </div>
      )}
      {r?.build && !r.build.ok && r.build.errors.length > 0 && (
        <div className={styles.box}>
          <h4>Compiler errors left</h4>
          <pre className={styles.log}>{r.build.errors.join('\n')}</pre>
        </div>
      )}
      {r?.files && r.files.length > 0 && (
        <div className={styles.files}>
          <FileCode2 size={14} /> {r.files.length} files ·{' '}
          <span className={styles.add}>+{r.files.reduce((n, f) => n + f.added, 0)}</span>{' '}
          <span className={styles.del}>−{r.files.reduce((n, f) => n + f.removed, 0)}</span>
        </div>
      )}
      {patch.data && <Diff text={patch.data} />}
    </section>
  );
}

/** A unified diff, per file, coloured. */
function Diff({ text }: { text: string }) {
  const files = text.split(/^diff --git /m).filter(Boolean).map((chunk) => {
    const lines = chunk.split('\n');
    const name = /b\/(.+)$/.exec(lines[0] ?? '')?.[1] ?? lines[0];
    return { name, lines: lines.slice(1).filter((l) => !/^(index |--- |\+\+\+ |new file|deleted file|similarity|rename )/.test(l)) };
  });
  return (
    <div className={styles.diff}>
      {files.map((f) => (
        <details key={f.name} open={files.length <= 12}>
          <summary>{f.name}</summary>
          <pre>
            {f.lines.map((l, i) => (
              <span key={i} className={l.startsWith('+') ? styles.add : l.startsWith('-') ? styles.del : l.startsWith('@@') ? styles.hunk : undefined}>
                {l}
                {'\n'}
              </span>
            ))}
          </pre>
        </details>
      ))}
    </div>
  );
}
