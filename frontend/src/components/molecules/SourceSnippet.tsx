import clsx from 'clsx';
import { FileCode2 } from 'lucide-react';
import { useSourceSnippet } from '@/hooks/queries';
import { Skeleton } from '../atoms/Skeleton';
import styles from './SourceSnippet.module.css';

/**
 * Editor-style preview of a few lines around a location in the project's own code: file path header,
 * line numbers, the matching line highlighted and the matched token marked.
 */
export function SourceSnippet({ projectId, file, line, mark }: { projectId: number; file: string; line: number; mark?: string }) {
  const snippet = useSourceSnippet(projectId, file, line);
  const name = file.substring(file.lastIndexOf('/') + 1);
  const dir = file.substring(0, file.lastIndexOf('/'));
  const token = mark?.replace(/[\s(<]+$/, '').trim();

  return (
    <figure className={styles.snippet}>
      <figcaption className={styles.header}>
        <FileCode2 size={14} className={styles.fileIcon} />
        <strong>{name}</strong>
        <span className={styles.line}>line {line}</span>
        <span className={styles.dir} title={file}>
          {dir}
        </span>
      </figcaption>
      {snippet.isLoading && (
        <div className={styles.loading}>
          <Skeleton height={12} />
          <Skeleton height={12} width="70%" />
          <Skeleton height={12} width="85%" />
        </div>
      )}
      {snippet.isError && <p className={styles.error}>{(snippet.error as Error).message}</p>}
      {snippet.data && (
        <pre className={styles.code}>
          {snippet.data.lines.map((text, i) => {
            const n = snippet.data.startLine + i;
            const hit = n === snippet.data.highlightLine;
            return (
              <div key={n} className={clsx(styles.row, hit && styles.hit)}>
                <span className={styles.gutter}>{n}</span>
                <code>{hit && token ? <Highlighted text={text} token={token} /> : text || ' '}</code>
              </div>
            );
          })}
        </pre>
      )}
    </figure>
  );
}

function Highlighted({ text, token }: { text: string; token: string }) {
  const at = text.indexOf(token);
  if (at < 0) return <>{text}</>;
  return (
    <>
      {text.slice(0, at)}
      <mark className={styles.mark}>{token}</mark>
      {text.slice(at + token.length)}
    </>
  );
}
