import { useCallback, useEffect, useState } from 'react';

export interface RecentProject {
  id: number;
  slug: string;
}

const KEY = 'recent-projects';
const EVENT = 'recent-projects-changed';
const LIMIT = 5;

function read(): RecentProject[] {
  try {
    const raw = JSON.parse(localStorage.getItem(KEY) ?? '[]');
    return Array.isArray(raw) ? raw.slice(0, LIMIT) : [];
  } catch {
    return [];
  }
}

export function rememberProject(project: RecentProject) {
  const next = [project, ...read().filter((p) => p.id !== project.id)].slice(0, LIMIT);
  localStorage.setItem(KEY, JSON.stringify(next));
  window.dispatchEvent(new Event(EVENT));
}

/** The last few repositories the user opened - the fastest way back to what they were working on. */
export function useRecentProjects() {
  const [recent, setRecent] = useState<RecentProject[]>(read);
  const refresh = useCallback(() => setRecent(read()), []);
  useEffect(() => {
    window.addEventListener(EVENT, refresh);
    return () => window.removeEventListener(EVENT, refresh);
  }, [refresh]);
  return recent;
}
