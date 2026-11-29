import { Code2, Package } from 'lucide-react';
import type { SeverityCounts } from '@/api/types';
import { formatNumber } from '@/lib/format';
import { totalOf } from '@/lib/severity';
import { DataTable } from '../molecules/DataTable';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import cells from './cells.module.css';

type Row = { type: 'DEPENDENCY' | 'CODE'; open: SeverityCounts };

const label: Record<Row['type'], { text: string; hint: string; icon: React.ReactNode }> = {
  DEPENDENCY: { text: 'Dependencies', hint: 'fixed by upgrading packages', icon: <Package size={15} /> },
  CODE: { text: 'Source code', hint: 'fixed by changing your code', icon: <Code2 size={15} /> },
};

/** Where open issues come from - which also tells you who fixes them (an upgrade vs a code change). */
export function OriginBreakdown({ rows, loading }: { rows: Row[] | undefined; loading: boolean }) {
  return (
    <DataTable
      rows={rows}
      loading={loading}
      rowKey={(r) => r.type}
      columns={[
        {
          key: 'origin',
          header: 'Origin',
          render: (r) => (
            <span className={cells.inline}>
              {label[r.type].icon}
              <span className={cells.stack}>
                <span className={cells.primary}>{label[r.type].text}</span>
                <span className={cells.muted}>{label[r.type].hint}</span>
              </span>
            </span>
          ),
        },
        { key: 'open', header: <SeverityHeader label="Open issues" />, render: (r) => <SeverityStrip counts={r.open} /> },
        { key: 'total', header: 'Total', align: 'right', render: (r) => <span className={cells.num}>{formatNumber(totalOf(r.open))}</span> },
      ]}
    />
  );
}
