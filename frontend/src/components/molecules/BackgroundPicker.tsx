import clsx from 'clsx';
import { Check } from 'lucide-react';
import { useState } from 'react';
import { applyBackground, BACKGROUNDS, storedBackground, type BackgroundId } from '@/lib/background';
import styles from './BackgroundPicker.module.css';

/** Swatches for the soft light backgrounds. In the collapsed rail it is a single button that cycles. */
export function BackgroundPicker({ compact }: { compact?: boolean }) {
  const [current, setCurrent] = useState<BackgroundId>(storedBackground);
  const choose = (id: BackgroundId) => {
    applyBackground(id);
    setCurrent(id);
  };
  const index = BACKGROUNDS.findIndex((b) => b.id === current);

  if (compact) {
    const active = BACKGROUNDS[index] ?? BACKGROUNDS[0];
    const next = BACKGROUNDS[(index + 1) % BACKGROUNDS.length]!;
    return (
      <button
        type="button"
        className={styles.swatch}
        style={{ background: active.swatch }}
        onClick={() => choose(next.id)}
        title={`Background: ${active.label}. Click for ${next.label}.`}
        aria-label={`Change background to ${next.label}`}
      />
    );
  }

  return (
    <div className={styles.picker}>
      <span className={styles.title}>Background</span>
      <div className={styles.swatches} role="radiogroup" aria-label="Background colour">
        {BACKGROUNDS.map((b) => (
          <button
            key={b.id}
            type="button"
            role="radio"
            aria-checked={b.id === current}
            aria-label={b.label}
            title={b.label}
            className={clsx(styles.swatch, b.id === current && styles.selected)}
            style={{ background: b.swatch }}
            onClick={() => choose(b.id)}
          >
            {b.id === current && <Check size={14} strokeWidth={3} />}
          </button>
        ))}
      </div>
      <span className={styles.name}>{BACKGROUNDS[index]?.label}</span>
    </div>
  );
}
