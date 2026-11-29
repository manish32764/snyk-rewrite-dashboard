import clsx from 'clsx';
import { Maximize2 } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import type { SolutionMember, UpgradeImpact } from '@/api/types';
import { type ImpactIndex, memberImpact, netImpact, total } from '@/lib/impact';
import { ColumnPicker, type PickableColumn } from '../molecules/ColumnPicker';
import { FullscreenDialog } from '../molecules/FullscreenDialog';
import { NetDelta } from '../molecules/NetDelta';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import { VersionChange } from '../molecules/VersionChange';
import styles from './SolutionMembersTable.module.css';

const artifact = (coordinate: string) => coordinate.split(':').pop() ?? coordinate;

interface Column extends PickableColumn {
  header: ReactNode;
  cell: (m: SolutionMember, i: UpgradeImpact | undefined) => ReactNode;
  align?: 'right';
  defaultHidden?: boolean;
}

const COLUMNS: Column[] = [
  {
    key: 'jar',
    label: 'Jar',
    locked: true,
    header: 'Vulnerable jar',
    cell: (m) => (
      <span className={styles.jar} title={m.packageName}>
        <strong>{artifact(m.packageName)}</strong>
        <small>{m.packageName.split(':')[0]}</small>
      </span>
    ),
  },
  {
    key: 'version',
    label: 'Version change',
    header: 'Version',
    cell: (m) =>
      m.toVersion ? (
        <VersionChange from={m.fromVersion} to={m.toVersion} />
      ) : (
        <span className={styles.moves}>
          {m.fromVersion} → <em>moves with its parent</em>
        </span>
      ),
  },
  {
    key: 'via',
    label: 'Arrives through',
    header: 'Arrives through',
    cell: (m) => (
      <span className={styles.via} title={m.via ?? undefined}>
        {m.direct ? <span className={styles.muted}>declared directly</span> : m.via ? artifact(m.via) : 'transitive'}
      </span>
    ),
  },
  { key: 'fixes', label: 'Fixes in this repo (scan)', header: <SeverityHeader label="Fixes here" />, cell: (m) => <SeverityStrip counts={m.fixes} /> },
  {
    key: 'before',
    label: 'Known vulns now',
    header: <SeverityHeader label="Vulns now" />,
    cell: (_m, i) => (i?.current ? <SeverityStrip counts={i.current} /> : <span className={styles.muted}>-</span>),
  },
  {
    key: 'after',
    label: 'Known vulns after',
    header: <SeverityHeader label="After upgrade" />,
    cell: (m, i) =>
      i?.target ? <SeverityStrip counts={i.target} /> : <span className={styles.muted}>{m.toVersion ? '-' : 'with parent'}</span>,
  },
  {
    key: 'net',
    label: 'Net gain / loss',
    header: 'Net',
    align: 'right',
    cell: (_m, i) => {
      if (!i?.current || !i.target) return <span className={styles.muted}>-</span>;
      const net = total(i.current) - total(i.target);
      return (
        <span className={clsx(styles.net, net > 0 && styles.better, net < 0 && styles.worse)} title={i.fixed.length ? `Fixes ${i.fixed.join(', ')}` : undefined}>
          {net > 0 ? `−${net}` : net < 0 ? `+${-net}` : '0'}
        </span>
      );
    },
  },
  {
    key: 'introduced',
    label: 'New in target version',
    header: 'New in target',
    defaultHidden: true,
    cell: (_m, i) =>
      i ? (
        i.introduced.length ? <span className={styles.worse} title={i.introduced.join(', ')}>{i.introduced.length} new</span> : <span className={styles.muted}>none</span>
      ) : (
        <span className={styles.muted}>-</span>
      ),
  },
  { key: 'source', label: 'Data source', header: 'Source', defaultHidden: true, cell: (_m, i) => <span className={styles.muted}>{i?.source ?? '-'}</span> },
];

const STORAGE = 'cols:solution-members';

function initialVisible(): Set<string> {
  try {
    const saved = localStorage.getItem(STORAGE);
    if (saved) return new Set(JSON.parse(saved) as string[]);
  } catch {
    // ignore unreadable preferences
  }
  return new Set(COLUMNS.filter((c) => !c.defaultHidden).map((c) => c.key));
}

function Table({ members, impacts, visible }: { members: SolutionMember[]; impacts: ImpactIndex; visible: Set<string> }) {
  const cols = COLUMNS.filter((c) => c.locked || visible.has(c.key));
  return (
    <div className={styles.scroll}>
      <table className={styles.table}>
        <thead>
          <tr>
            {cols.map((c) => (
              <th key={c.key} className={clsx(c.align === 'right' && styles.right)}>
                {c.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {members.map((m) => {
            const i = memberImpact(m, impacts);
            return (
              <tr key={`${m.packageName}@${m.fromVersion}`}>
                {cols.map((c) => (
                  <td key={c.key} className={clsx(c.align === 'right' && styles.right)}>
                    {c.cell(m, i)}
                  </td>
                ))}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/**
 * The jars one change fixes, with vulnerability counts before and after and the net gain. Wide: scrolls
 * horizontally, columns can be hidden, and it can be blown up to the full window.
 */
export function SolutionMembersTable({ members, impacts, title }: { members: SolutionMember[]; impacts: ImpactIndex; title?: string }) {
  const [visible, setVisibleState] = useState(initialVisible);
  const [full, setFull] = useState(false);
  const setVisible = (next: Set<string>) => {
    setVisibleState(next);
    localStorage.setItem(STORAGE, JSON.stringify([...next]));
  };
  const net = netImpact(members, impacts);
  const tools = (
    <>
      <NetDelta impact={net} />
      <ColumnPicker columns={COLUMNS} visible={visible} onChange={setVisible} />
    </>
  );
  return (
    <div className={styles.wrap}>
      <div className={styles.toolbar}>
        <span className={styles.caption}>
          {members.length} vulnerable jar{members.length === 1 ? '' : 's'} this change fixes
        </span>
        <div className={styles.tools}>
          {tools}
          <button type="button" className={styles.iconButton} onClick={() => setFull(true)} title="Open full screen" aria-label="Open full screen">
            <Maximize2 size={14} />
          </button>
        </div>
      </div>
      <Table members={members} impacts={impacts} visible={visible} />
      {full && (
        <FullscreenDialog title={title ?? 'Vulnerable jars'} toolbar={tools} onClose={() => setFull(false)}>
          <Table members={members} impacts={impacts} visible={visible} />
        </FullscreenDialog>
      )}
    </div>
  );
}
