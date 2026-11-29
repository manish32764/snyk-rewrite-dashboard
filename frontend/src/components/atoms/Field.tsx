import clsx from 'clsx';
import type { InputHTMLAttributes, ReactNode, SelectHTMLAttributes } from 'react';
import styles from './Field.module.css';

/** Text input with an optional leading icon. */
export function TextInput({ icon, className, ...rest }: InputHTMLAttributes<HTMLInputElement> & { icon?: ReactNode }) {
  return (
    <span className={clsx(styles.wrap, className)}>
      {icon && <span className={styles.icon}>{icon}</span>}
      <input className={clsx(styles.control, icon ? styles.withIcon : undefined)} {...rest} />
    </span>
  );
}

export interface Option<T extends string> {
  value: T;
  label: string;
}

export function Select<T extends string>({
  options,
  placeholder,
  className,
  ...rest
}: SelectHTMLAttributes<HTMLSelectElement> & { options: Option<T>[]; placeholder?: string }) {
  return (
    <span className={clsx(styles.wrap, className)}>
      <select className={clsx(styles.control, styles.select)} {...rest}>
        {placeholder !== undefined && <option value="">{placeholder}</option>}
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
    </span>
  );
}
