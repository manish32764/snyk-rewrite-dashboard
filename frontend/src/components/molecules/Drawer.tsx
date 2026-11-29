import { X } from 'lucide-react';
import { useEffect, type ReactNode } from 'react';
import styles from './Drawer.module.css';

/** Slide-over panel: detail work happens beside the list, so the user never loses their place in it. */
export function Drawer({ title, subtitle, actions, onClose, children }: {
  title: ReactNode;
  subtitle?: ReactNode;
  actions?: ReactNode;
  onClose: () => void;
  children: ReactNode;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKey);
      document.body.style.overflow = '';
    };
  }, [onClose]);

  return (
    <div className={styles.backdrop} onMouseDown={onClose}>
      <aside className={styles.drawer} role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <header className={styles.header}>
          <div className={styles.heading}>
            <div className={styles.title}>{title}</div>
            {subtitle && <p>{subtitle}</p>}
          </div>
          <button type="button" className={styles.close} onClick={onClose} aria-label="Close (Esc)" title="Close (Esc)">
            <X size={18} />
          </button>
        </header>
        <div className={styles.body}>{children}</div>
        {actions && <footer className={styles.footer}>{actions}</footer>}
      </aside>
    </div>
  );
}
