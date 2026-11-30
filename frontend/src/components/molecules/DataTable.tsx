import clsx from 'clsx';
import type { ReactNode } from 'react';
import { Skeleton } from '../atoms/Skeleton';
import styles from './DataTable.module.css';

export interface Column<T> {
  key: string;
  header: ReactNode;
  render: (row: T) => ReactNode;
  align?: 'left' | 'right' | 'center';
  width?: number | string;
  /** When set, the header is a sort button for this key. */
  sortKey?: string;
}

interface DataTableProps<T> {
  columns: Column<T>[];
  rows: T[] | undefined;
  rowKey: (row: T) => string | number;
  loading?: boolean;
  empty?: ReactNode;
  onRowClick?: (row: T) => void;
  sort?: string;
  onSort?: (key: string) => void;
  /** Direction shown on the sorted header; tables with a fixed order per key leave it unset. */
  sortDirection?: 'asc' | 'desc';
  selectedKeys?: Set<string | number>;
  dense?: boolean;
}

/**
 * Generic table: columns are data (a list of render strategies), so every table in the app shares layout,
 * loading, empty and sorting behaviour while owning only its column definitions.
 */
export function DataTable<T>({ columns, rows, rowKey, loading, empty, onRowClick, sort, onSort, sortDirection, selectedKeys, dense }: DataTableProps<T>) {
  return (
    <div className={styles.scroll}>
      <table className={clsx(styles.table, dense && styles.dense)}>
        <thead>
          <tr>
            {columns.map((c) => (
              <th
                key={c.key}
                style={{ width: c.width, textAlign: c.align ?? 'left' }}
                aria-sort={sortDirection && sort === c.sortKey ? (sortDirection === 'asc' ? 'ascending' : 'descending') : undefined}
              >
                {c.sortKey && onSort ? (
                  <button type="button" className={clsx(styles.sort, sort === c.sortKey && styles.sorted)} onClick={() => onSort(c.sortKey!)}>
                    {c.header}
                    <span aria-hidden>{sort === c.sortKey ? (sortDirection === 'asc' ? '▴' : '▾') : ''}</span>
                  </button>
                ) : (
                  c.header
                )}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {loading && !rows?.length
            ? Array.from({ length: 6 }, (_, i) => (
                <tr key={`sk-${i}`}>
                  {columns.map((c) => (
                    <td key={c.key}>
                      <Skeleton width="70%" />
                    </td>
                  ))}
                </tr>
              ))
            : rows?.map((row) => {
                const key = rowKey(row);
                return (
                  <tr
                    key={key}
                    className={clsx(onRowClick && styles.clickable, selectedKeys?.has(key) && styles.selected)}
                    onClick={onRowClick ? () => onRowClick(row) : undefined}
                  >
                    {columns.map((c) => (
                      <td key={c.key} style={{ textAlign: c.align ?? 'left' }}>
                        {c.render(row)}
                      </td>
                    ))}
                  </tr>
                );
              })}
        </tbody>
      </table>
      {!loading && rows && rows.length === 0 && <div className={styles.empty}>{empty ?? 'Nothing to show.'}</div>}
    </div>
  );
}
