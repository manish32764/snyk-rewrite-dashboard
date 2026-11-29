import type { ReactNode } from 'react';
import { Breadcrumbs, type Crumb } from '../molecules/Breadcrumbs';
import styles from './PageLayout.module.css';

/** Page skeleton: breadcrumb, title, description, actions, then content in a vertical rhythm. */
export function PageLayout({
  title,
  description,
  actions,
  trail,
  children,
}: {
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  /** Levels below Overview; the last one is the current page. */
  trail?: Crumb[];
  children: ReactNode;
}) {
  return (
    <div className={styles.page}>
      {trail && (
        <div className={styles.breadcrumb}>
          <Breadcrumbs trail={trail} />
        </div>
      )}
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>{title}</h1>
          {description && <p className={styles.description}>{description}</p>}
        </div>
        {actions && <div className={styles.actions}>{actions}</div>}
      </header>
      <div className={styles.content}>{children}</div>
    </div>
  );
}
