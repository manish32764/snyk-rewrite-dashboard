import clsx from 'clsx';
import type { ReactNode } from 'react';
import styles from './StatusChip.module.css';

export type ChipTone = 'ok' | 'warn' | 'bad' | 'neutral' | 'info' | 'pending';

/**
 * One soft, single-surface status pill: tinted background, same-hue ink and an icon. The text always states the
 * meaning, so colour is never the only signal.
 */
export function StatusChip({ icon, children, tone, title }: { icon?: ReactNode; children: ReactNode; tone: ChipTone; title?: string }) {
  return (
    <span className={clsx(styles.chip, styles[tone])} title={title}>
      {icon}
      {children}
    </span>
  );
}
