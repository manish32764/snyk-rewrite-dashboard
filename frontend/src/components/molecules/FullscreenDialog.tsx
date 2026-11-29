import { Minimize2 } from 'lucide-react';
import { useEffect, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import styles from './FullscreenDialog.module.css';

/** A table or panel blown up to (almost) the whole window; Esc or the button restores it. */
export function FullscreenDialog({ title, toolbar, onClose, children }: {
  title: ReactNode;
  toolbar?: ReactNode;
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

  return createPortal(
    <div className={styles.backdrop} onMouseDown={onClose}>
      <section className={styles.dialog} role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <header className={styles.header}>
          <div className={styles.title}>{title}</div>
          <div className={styles.tools}>
            {toolbar}
            <button type="button" className={styles.close} onClick={onClose} title="Restore (Esc)" aria-label="Restore (Esc)">
              <Minimize2 size={16} />
            </button>
          </div>
        </header>
        <div className={styles.body}>{children}</div>
      </section>
    </div>,
    document.body,
  );
}
