import clsx from 'clsx';
import { Bot, ChevronDown, Loader2, PlayCircle, TerminalSquare, TriangleAlert } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { AgentStatus, PlanReview, ReviewDecisionKind, ReviewScope, ReviewStepDecision } from '@/api/types';
import { formatRelative } from '@/lib/format';
import { Badge, type BadgeTone } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { Markdown } from '../molecules/Markdown';
import styles from './ReviewPanel.module.css';

const DECISION: Record<ReviewDecisionKind, { label: string; tone: BadgeTone }> = {
  ACCEPT: { label: 'accept', tone: 'ok' },
  ADJUST: { label: 'adjust', tone: 'warn' },
  DEFER: { label: 'defer', tone: 'neutral' },
  REJECT: { label: 'reject', tone: 'bad' },
};

const RISK: Record<string, BadgeTone> = { LOW: 'ok', MEDIUM: 'warn', HIGH: 'bad' };

/** "Claude: adjust → 2.7.18" - Claude's call on one step, next to the computed proposal. */
export function DecisionBadge({ decision }: { decision: ReviewStepDecision }) {
  const d = DECISION[decision.decision] ?? DECISION.DEFER;
  return (
    <Badge tone={d.tone} icon={<Bot size={11} />} title={decision.reason}>
      Claude: {d.label}
      {decision.decision === 'ADJUST' && decision.targetVersion ? ` → ${decision.targetVersion}` : ''}
    </Badge>
  );
}

/** Claude's reasoning for one step: why, what code to change, what to test. */
export function DecisionCallout({ decision }: { decision: ReviewStepDecision }) {
  return (
    <div className={clsx(styles.callout, styles[decision.decision.toLowerCase()])}>
      <div className={styles.calloutHead}>
        <DecisionBadge decision={decision} />
      </div>
      <p>{decision.reason}</p>
      {!!decision.codeChanges?.length && (
        <>
          <span className={styles.sub}>Code changes</span>
          <ul>
            {decision.codeChanges.map((c, i) => (
              <li key={i}>
                <code>
                  {c.file}
                  {c.line ? `:${c.line}` : ''}
                </code>{' '}
                {c.change}
              </li>
            ))}
          </ul>
        </>
      )}
      {decision.unverified && (
        <>
          <span className={styles.sub}>Still unverified</span>
          <p className={styles.unverified}>{decision.unverified}</p>
        </>
      )}
      {!!decision.tests?.length && (
        <>
          <span className={styles.sub}>Verify with</span>
          <ul>
            {decision.tests.map((t, i) => (
              <li key={i}>{t}</li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}

function Elapsed({ since }: { since: string }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);
  const s = Math.max(0, Math.round((now - new Date(since).getTime()) / 1000));
  return (
    <span>
      {Math.floor(s / 60)}m {String(s % 60).padStart(2, '0')}s
    </span>
  );
}

const minutes = (ms: number | null) => (ms == null ? null : `${Math.max(1, Math.round(ms / 60000))} min`);

/**
 * Claude reviews the computed plan against the repository's real code and makes the final call. The dashboard's
 * plan is the proposal; Claude's decision per step and its final approach are shown next to it.
 */
export function ReviewPanel({ status, reviews, onStart, starting, startError, stepLabel, promptUrl }: {
  status: AgentStatus | undefined;
  reviews: PlanReview[] | undefined;
  onStart: (scope: ReviewScope) => void;
  starting: boolean;
  startError: string | null;
  stepLabel: (step: number) => string;
  /** Where to see exactly what Claude receives for a scope. */
  promptUrl: (scope: ReviewScope) => string;
}) {
  const [scope, setScope] = useState<ReviewScope>('CURRENT_LINES');
  const [selected, setSelected] = useState<number | null>(null);
  const [reportOpen, setReportOpen] = useState(true);
  const active = reviews?.find((r) => r.status === 'QUEUED' || r.status === 'RUNNING');
  const shown = reviews?.find((r) => r.id === selected) ?? reviews?.find((r) => r.status === 'COMPLETED') ?? reviews?.[0];
  const ready = status?.installed && status.signedIn;
  const d = shown?.decisions;

  return (
    <section className={styles.panel}>
      <header className={styles.head}>
        <span className={styles.icon}>
          <Bot size={18} />
        </span>
        <div className={styles.headText}>
          <h3>Claude review - final decision on the plan</h3>
          <p>
            The steps below are computed from scanner data and rules. Claude reads this repository's code and build files (read-only), checks every step
            against how the code really uses those libraries, and decides: accept, adjust, defer or reject - then writes the final upgrade approach.
          </p>
        </div>
      </header>

      {status && !ready && (
        <div className={styles.setup}>
          <TriangleAlert size={16} />
          <div>
            <strong>{status.installed ? 'Claude Code CLI is not signed in' : 'Claude Code CLI not found'}</strong>
            <span>
              {status.installed && status.executable
                ? 'Sign it in once from a terminal with the command below (or start the backend with ANTHROPIC_API_KEY set), then reload this page.'
                : status.setupHint}
            </span>
            {status.installed && status.executable && (
              <code className={styles.cmd}>
                <TerminalSquare size={13} /> "{status.executable}" auth login
              </code>
            )}
          </div>
        </div>
      )}

      <div className={styles.controls}>
        <div className={styles.segmented} role="radiogroup" aria-label="What to review">
          {(
            [
              ['CURRENT_LINES', 'Start-here steps'],
              ['ALL', 'Whole roadmap'],
            ] as const
          ).map(([k, label]) => (
            <button key={k} type="button" role="radio" aria-checked={scope === k} className={clsx(scope === k && styles.on)} onClick={() => setScope(k)}>
              {label}
            </button>
          ))}
        </div>
        <Button
          variant="primary"
          icon={active ? <Loader2 size={15} className={styles.spin} /> : <PlayCircle size={15} />}
          disabled={!ready || !!active}
          loading={starting}
          onClick={() => onStart(scope)}
          title={ready ? 'Runs the local Claude Code CLI inside this repository with read-only tools' : status?.setupHint ?? undefined}
        >
          {active ? 'Claude is reviewing…' : 'Ask Claude to review'}
        </Button>
        <a href={promptUrl(scope)} target="_blank" rel="noreferrer" className={styles.promptLink}>
          See what Claude receives
        </a>
        {status?.version && <span className={styles.meta}>Claude Code {status.version.split(' ')[0]}</span>}
      </div>
      {startError && <div className={styles.error}>{startError}</div>}

      {active && (
        <div className={styles.running}>
          <Loader2 size={16} className={styles.spin} />
          <span>
            {active.status === 'QUEUED' ? 'Queued - another review is running.' : `${active.progress ?? 'Starting'}.`} Elapsed{' '}
            <Elapsed since={active.startedAt ?? active.requestedAt} />. This usually takes a few minutes; you can leave the page.
          </span>
        </div>
      )}

      {shown && shown.status === 'FAILED' && shown !== active && (
        <div className={styles.error}>
          Review from {formatRelative(shown.requestedAt)} failed: {shown.error}
        </div>
      )}

      {shown && shown.status === 'COMPLETED' && (
        <div className={styles.result}>
          <div className={styles.verdict}>
            {d?.overallRisk && <Badge tone={RISK[d.overallRisk] ?? 'neutral'}>{d.overallRisk.toLowerCase()} risk</Badge>}
            <span className={styles.meta}>
              {shown.scope === 'ALL' ? 'Whole roadmap' : 'Start-here steps'} · {formatRelative(shown.finishedAt ?? shown.requestedAt)}
              {shown.model ? ` · ${shown.model}` : ''}
              {minutes(shown.durationMs) ? ` · ${minutes(shown.durationMs)}` : ''}
              {shown.turns ? ` · ${shown.turns} turns` : ''}
              {shown.costUsd != null ? ` · $${shown.costUsd.toFixed(2)}` : ''}
            </span>
            {reviews && reviews.length > 1 && (
              <select className={styles.history} value={shown.id} onChange={(e) => setSelected(Number(e.target.value))} aria-label="Earlier reviews">
                {reviews
                  .filter((r) => r.status === 'COMPLETED')
                  .map((r) => (
                    <option key={r.id} value={r.id}>
                      Review of {new Date(r.requestedAt).toLocaleString()}
                    </option>
                  ))}
              </select>
            )}
          </div>
          {d?.summary && <p className={styles.summary}>{d.summary}</p>}
          <p className={styles.meta}>
            {shown.evidence
              ? `Evidence given to Claude: binary compatibility check on ${shown.evidence.completed} of ${shown.evidence.requested} jar changes (${
                  Object.entries(shown.evidence.verdicts)
                    .map(([k, n]) => `${n} ${k.toLowerCase()}`)
                    .join(', ') || 'no verdicts'
                }). Claude read the code (read-only); it did not build or run the application.`
              : 'This review ran before binary evidence was collected automatically: Claude read the code only; nothing was built or run.'}
          </p>
          {!!d?.finalOrder?.length && (
            <div className={styles.order}>
              <span className={styles.sub}>Claude's final order</span>
              <ol>
                {d.finalOrder.map((n) => (
                  <li key={n}>{stepLabel(n)}</li>
                ))}
              </ol>
            </div>
          )}
          {!!d?.additionalSteps?.length && (
            <div className={styles.order}>
              <span className={styles.sub}>Additional steps Claude recommends</span>
              <ul>
                {d.additionalSteps.map((a, i) => (
                  <li key={i}>
                    <strong>{a.title}</strong> - {a.why}
                  </li>
                ))}
              </ul>
            </div>
          )}
          {!d && <p className={styles.meta}>Claude did not return structured decisions; its full report is below.</p>}
          {shown.reportMarkdown && (
            <div className={styles.report}>
              <button type="button" className={styles.reportToggle} onClick={() => setReportOpen((o) => !o)} aria-expanded={reportOpen}>
                <ChevronDown size={15} className={clsx(styles.chev, !reportOpen && styles.closed)} />
                Claude's full report
              </button>
              {reportOpen && <Markdown text={shown.reportMarkdown} />}
            </div>
          )}
        </div>
      )}
    </section>
  );
}
