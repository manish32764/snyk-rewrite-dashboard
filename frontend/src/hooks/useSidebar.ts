import { useCallback, useEffect, useState } from 'react';

export type SidebarMode = 'expanded' | 'collapsed' | 'hidden';

const KEY = 'sidebar-mode';

function readStored(): SidebarMode {
  const v = localStorage.getItem(KEY);
  return v === 'collapsed' || v === 'hidden' ? v : 'expanded';
}

/**
 * Left-panel layout state, remembered across visits. Ctrl/Cmd+B toggles between expanded and collapsed
 * (and brings a hidden panel back), as in most IDEs.
 */
export function useSidebar() {
  const [mode, setMode] = useState<SidebarMode>(readStored);

  useEffect(() => {
    localStorage.setItem(KEY, mode);
  }, [mode]);

  const toggle = useCallback(() => setMode((m) => (m === 'expanded' ? 'collapsed' : 'expanded')), []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'b') {
        e.preventDefault();
        toggle();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [toggle]);

  return { mode, setMode, toggle };
}
