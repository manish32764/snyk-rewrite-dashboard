import { ChevronRight, House } from 'lucide-react';
import { Fragment } from 'react';
import { Link } from 'react-router-dom';
import styles from './Breadcrumbs.module.css';

export interface Crumb {
  label: string;
  /** Omit for the current page (always the last crumb). */
  to?: string;
}

/** Where am I, and one click back to any level above. Overview is always the root. */
export function Breadcrumbs({ trail }: { trail: Crumb[] }) {
  return (
    <nav aria-label="Breadcrumb" className={styles.nav}>
      <ol>
        <li>
          <Link to="/" className={styles.link} title="Overview">
            <House size={13} /> Overview
          </Link>
        </li>
        {trail.map((c, i) => (
          <Fragment key={`${c.label}-${i}`}>
            <li aria-hidden className={styles.sep}>
              <ChevronRight size={13} />
            </li>
            <li>
              {c.to ? (
                <Link to={c.to} className={styles.link} title={c.label}>
                  {c.label}
                </Link>
              ) : (
                <span className={styles.current} aria-current="page" title={c.label}>
                  {c.label}
                </span>
              )}
            </li>
          </Fragment>
        ))}
      </ol>
    </nav>
  );
}
