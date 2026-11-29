import clsx from 'clsx';
import type { ReactNode } from 'react';
import styles from './Badge.module.css';

export type BadgeTone = 'neutral' | 'brand' | 'ok' | 'warn' | 'bad' | 'critical' | 'high' | 'medium' | 'low';

/** Small tinted label. Colour is never the only signal: the text always says what it means. */
export function Badge({ tone = 'neutral', icon, children, title }: { tone?: BadgeTone; icon?: ReactNode; children: ReactNode; title?: string }) {
  return (
    <span className={clsx(styles.badge, styles[tone])} title={title}>
      {icon}
      {children}
    </span>
  );
}
