import clsx from 'clsx';
import { UploadCloud } from 'lucide-react';
import { useRef, useState, type DragEvent } from 'react';
import styles from './FileDropzone.module.css';

/** Drag-and-drop or click-to-browse; accepts any file type because the server sniffs the format. */
export function FileDropzone({ onFiles, disabled }: { onFiles: (files: File[]) => void; disabled?: boolean }) {
  const input = useRef<HTMLInputElement>(null);
  const [over, setOver] = useState(false);

  const drop = (e: DragEvent) => {
    e.preventDefault();
    setOver(false);
    if (!disabled && e.dataTransfer.files.length) onFiles(Array.from(e.dataTransfer.files));
  };

  return (
    <div
      className={clsx(styles.zone, over && styles.over, disabled && styles.disabled)}
      onDragOver={(e) => {
        e.preventDefault();
        setOver(true);
      }}
      onDragLeave={() => setOver(false)}
      onDrop={drop}
      onClick={() => !disabled && input.current?.click()}
      role="button"
      tabIndex={0}
      onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && input.current?.click()}
    >
      <span className={styles.icon}>
        <UploadCloud size={26} />
      </span>
      <strong>Drop Snyk reports here, or click to browse</strong>
      <span className={styles.hint}>Excel (.xlsx), CSV/TSV, snyk test --json, SARIF. Column names are recognised automatically.</span>
      <input
        ref={input}
        type="file"
        multiple
        hidden
        onChange={(e) => {
          if (e.target.files?.length) onFiles(Array.from(e.target.files));
          e.target.value = '';
        }}
      />
    </div>
  );
}
