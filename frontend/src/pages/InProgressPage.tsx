import clsx from 'clsx';
import { Activity, ArrowUpRight, Bot, ClipboardList, FlaskConical, Hourglass, TrendingDown, TrendingUp } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { InProgressCard, SeverityCounts } from '@/api/types';
import { Badge, type BadgeTone } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Skeleton } from '@/components/atoms/Skeleton';
import { EmptyState } from '@/components/molecules/EmptyState';
import { InProgressToggle } from '@/components/molecules/InProgressToggle';
import { SeverityHeader, SeverityStrip } from '@/components/molecules/SeverityStrip';
import { StatTile } from '@/components/molecules/StatTile';
import { PageLayout } from '@/components/templates/PageLayout';
import { useInProgressBoard } from '@/hooks/queries';
import { repositoriesLink } from '@/hooks/useRepositoriesLink';
import { formatDate, formatNumber, formatRelative } from '@/lib/format';
import { totalOf } from '@/lib/severity';
import styles from './InProgressPage.module.css';

const RISK: Record<string, BadgeTone> = { LOW: 'ok', MEDIUM: 'warn', HIGH: 'bad' };

const urgent = (c: SeverityCounts) => c.critical + c.high;

/** "341 → 300, 41 fewer" with direction in words as well as colour. */
function Change({ from, to }: { from: number; to: number }) {
  const diff = from - to;
  return (
    <span className={clsx(styles.change, diff > 0 && styles.better, diff < 0 && styles.worse)}>
      {diff > 0 ? <TrendingDown size={14} /> : diff < 0 ? <TrendingUp size={14} /> : null}
      {diff > 0 ? `${formatNumber(diff)} fewer` : diff < 0 ? `${formatNumber(-diff)} more` : 'no change yet'}
    </span>
  );
}

function RepoCard({ c }: { c: InProgressCard }) {
  const before = totalOf(c.baseline);
  const now = totalOf(c.open);
  const progress = before > 0 ? Math.max(0, Math.min(1, (before - now) / before)) : 0;
  const [owner, name] = c.slug.includes('/') ? (c.slug.split('/', 2) as [string, string]) : ['', c.slug];
  const proofs = c.proofs;
  const noProofs = proofs.passed + proofs.failed + proofs.inconclusive + proofs.running === 0;
  return (
    <article className={styles.card}>
      <header className={styles.head}>
        <div className={styles.title}>
          <Link to={`/projects/${c.projectId}`}>
            {owner && <span>{owner} / </span>}
            <strong>{name}</strong>
          </Link>
          <small>
            started {formatDate(c.startedAt)}
            {c.javaRelease ? ` · Java ${c.javaRelease}` : ''}
            {c.lastScannedAt ? ` · last scan ${formatRelative(c.lastScannedAt)}` : ' · never scanned'}
          </small>
        </div>
        <InProgressToggle projectId={c.projectId} compact />
      </header>

      {c.note && <p className={styles.note}>{c.note}</p>}

      <div className={styles.numbers}>
        <div>
          <span className={styles.label}>
            <SeverityHeader label="At start" />
          </span>
          <SeverityStrip counts={c.baseline} />
        </div>
        <div>
          <span className={styles.label}>
            <SeverityHeader label="Open now" />
          </span>
          <SeverityStrip counts={c.open} />
        </div>
      </div>

      <div className={styles.progress}>
        <span className={styles.bar} role="img" aria-label={`${Math.round(progress * 100)}% of the starting vulnerabilities removed`}>
          <span style={{ width: `${progress * 100}%` }} />
        </span>
        <Change from={before} to={now} />
        <small>
          {formatNumber(c.fixedSince)} fixed · {formatNumber(c.newSince)} newly found since start
        </small>
      </div>

      <dl className={styles.facts}>
        <div>
          <dt>
            <Bot size={14} /> Claude review
          </dt>
          <dd>
            {!c.review ? (
              <span className={styles.muted}>not asked yet</span>
            ) : c.review.status === 'COMPLETED' ? (
              <>
                {c.review.risk && <Badge tone={RISK[c.review.risk] ?? 'neutral'}>{c.review.risk.toLowerCase()} risk</Badge>}{' '}
                {c.review.accepted} accept · {c.review.adjusted} adjust
                {c.review.other ? ` · ${c.review.other} defer / reject` : ''}
              </>
            ) : (
              <Badge tone={c.review.status === 'FAILED' ? 'bad' : 'neutral'}>{c.review.status.toLowerCase()}</Badge>
            )}
          </dd>
        </div>
        <div>
          <dt>
            <FlaskConical size={14} /> Proofs
          </dt>
          <dd>
            {noProofs ? (
              <span className={styles.muted}>no step proven yet</span>
            ) : (
              <span className={styles.badges}>
                {proofs.passed > 0 && <Badge tone="ok">{proofs.passed} passed</Badge>}
                {proofs.failed > 0 && <Badge tone="bad">{proofs.failed} failed</Badge>}
                {proofs.inconclusive > 0 && <Badge tone="warn">{proofs.inconclusive} inconclusive</Badge>}
                {proofs.running > 0 && <Badge>{proofs.running} running</Badge>}
              </span>
            )}
          </dd>
        </div>
        <div>
          <dt>
            <ClipboardList size={14} /> Tracked plan
          </dt>
          <dd>
            {c.plan ? `${c.plan.done} of ${c.plan.total} items done` : <span className={styles.muted}>not in an active plan</span>}
          </dd>
        </div>
      </dl>

      <footer className={styles.footer}>
        <Link to={`/projects/${c.projectId}`}>
          Fix plan <ArrowUpRight size={13} />
        </Link>
        <Link to={`/projects/${c.projectId}?tab=history`}>
          Scan history <ArrowUpRight size={13} />
        </Link>
        <Link to={`/plan?projects=${c.projectId}`}>
          Phase plan <ArrowUpRight size={13} />
        </Link>
      </footer>
    </article>
  );
}

/** Only the repositories being worked on, with progress since each one started. */
export function InProgressPage() {
  const board = useInProgressBoard();
  const cards = board.data;
  const sum = (f: (c: InProgressCard) => number) => cards?.reduce((n, c) => n + f(c), 0) ?? 0;
  const startUrgent = sum((c) => urgent(c.baseline));
  const nowUrgent = sum((c) => urgent(c.open));

  return (
    <PageLayout
      trail={[{ label: 'In progress' }]}
      title="In progress"
      description="The repositories you are working on now, with progress since each one started."
      actions={
        <Link to={repositoriesLink()}>
          <Button icon={<ArrowUpRight size={15} />}>Add from Repositories</Button>
        </Link>
      }
    >
      {board.isLoading && <Skeleton height={220} />}
      {board.error && <Card padded>Could not load: {(board.error as Error).message}</Card>}
      {cards && cards.length === 0 && (
        <Card>
          <EmptyState
            icon={<Hourglass size={24} />}
            title="Nothing in progress yet"
            body="Open a repository and choose “Mark in progress”, or use the play button next to it in the Repositories list."
            action={
              <Link to={repositoriesLink()}>
                <Button variant="primary">Choose repositories</Button>
              </Link>
            }
          />
        </Card>
      )}
      {cards && cards.length > 0 && (
        <>
          <div className="grid-4">
            <StatTile label="Repositories in progress" icon={<Activity size={16} />} value={formatNumber(cards.length)} hint="being worked on now" />
            <StatTile
              label="Open vulnerabilities"
              icon={<TrendingDown size={16} />}
              value={formatNumber(sum((c) => totalOf(c.open)))}
              hint={`${formatNumber(sum((c) => totalOf(c.baseline)))} when work started`}
            />
            <StatTile
              label="Critical + high"
              icon={<TrendingDown size={16} />}
              value={formatNumber(nowUrgent)}
              hint={`${formatNumber(startUrgent)} when work started`}
            />
            <StatTile
              label="Fixed since start"
              icon={<FlaskConical size={16} />}
              value={formatNumber(sum((c) => c.fixedSince))}
              hint={`${formatNumber(sum((c) => c.newSince))} newly found in the same time`}
            />
          </div>
          <div className={styles.grid}>
            {cards.map((c) => (
              <RepoCard key={c.projectId} c={c} />
            ))}
          </div>
        </>
      )}
    </PageLayout>
  );
}
