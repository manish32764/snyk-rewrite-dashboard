import { ChevronRight } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { ProjectRow } from '@/api/types';
import { Skeleton } from '../atoms/Skeleton';
import { SeverityHeader, SeverityStrip } from '../molecules/SeverityStrip';
import styles from './PriorityList.module.css';

/** The few repositories to open first, ranked by weighted risk - the Overview's primary "what next". */
export function PriorityList({ rows, loading }: { rows: ProjectRow[] | undefined; loading: boolean }) {
  if (loading && !rows) {
    return (
      <div className={styles.loading}>
        <Skeleton height={36} />
        <Skeleton height={36} />
        <Skeleton height={36} />
      </div>
    );
  }
  return (
    <>
      <div className={styles.head}>
        <span />
        <span>Repository</span>
        <SeverityHeader label="Open issues" />
        <span />
      </div>
      <ol className={styles.list}>
        {rows?.map((p, i) => {
          const [owner, name] = p.slug.includes('/') ? p.slug.split('/', 2) : ['', p.slug];
          return (
            <li key={p.id}>
              <Link to={`/projects/${p.id}`} className={styles.row}>
                <span className={styles.rank}>{i + 1}</span>
                <span className={styles.name}>
                  <strong>{name}</strong>
                  <small>{owner}</small>
                </span>
                <SeverityStrip counts={p.open} />
                <ChevronRight size={16} className={styles.chevron} />
              </Link>
            </li>
          );
        })}
      </ol>
    </>
  );
}
