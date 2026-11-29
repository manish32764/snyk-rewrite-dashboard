import clsx from 'clsx';
import { Coffee } from 'lucide-react';
import styles from './JdkRequirement.module.css';

/** The Java release the new version needs; turns into a clear warning when the project's release is lower. */
export function JdkRequirement({ required, project }: { required: number; project: number | null }) {
  const tooNew = project !== null && required > project;
  return (
    <span
      className={clsx(styles.jdk, tooNew && styles.tooNew)}
      title={`New version needs Java ${required}; project targets ${project ?? 'unknown'}`}
    >
      <Coffee size={12} />
      {tooNew ? `Needs Java ${required}` : `Works on Java ${required}+`}
    </span>
  );
}
