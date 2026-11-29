import { ChevronLeft, ChevronRight } from 'lucide-react';
import { Button } from '../atoms/Button';
import { formatNumber } from '@/lib/format';
import styles from './Pagination.module.css';

export function Pagination({ page, size, total, onPage }: { page: number; size: number; total: number; onPage: (page: number) => void }) {
  const pages = Math.max(1, Math.ceil(total / size));
  const from = total === 0 ? 0 : page * size + 1;
  const to = Math.min(total, (page + 1) * size);
  return (
    <div className={styles.bar}>
      <span className={styles.range}>
        {formatNumber(from)}–{formatNumber(to)} of {formatNumber(total)}
      </span>
      <div className={styles.buttons}>
        <Button size="sm" variant="ghost" icon={<ChevronLeft size={14} />} disabled={page === 0} onClick={() => onPage(page - 1)} aria-label="Previous page" />
        <span className={styles.page}>
          {page + 1} / {pages}
        </span>
        <Button size="sm" variant="ghost" icon={<ChevronRight size={14} />} disabled={page + 1 >= pages} onClick={() => onPage(page + 1)} aria-label="Next page" />
      </div>
    </div>
  );
}
