import { useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';

/**
 * A single piece of view state kept in the URL (tab, filter, search), so refresh, Back and shared links
 * all land on exactly the same view. The default value is omitted from the URL.
 */
export function useUrlParam<T extends string>(name: string, fallback: T) {
  const [params, setParams] = useSearchParams();
  const value = (params.get(name) as T | null) ?? fallback;
  const set = useCallback(
    (next: T) => {
      setParams(
        (current) => {
          const out = new URLSearchParams(current);
          if (next === fallback || next === '') out.delete(name);
          else out.set(name, next);
          return out;
        },
        { replace: true },
      );
    },
    [name, fallback, setParams],
  );
  return [value, set] as const;
}
