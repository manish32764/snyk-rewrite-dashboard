import clsx from 'clsx';
import { ClipboardList, CornerDownLeft, FolderGit2, LayoutDashboard, ListTree, PackageSearch, Route, Search, UploadCloud } from 'lucide-react';
import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { useProjectDirectory } from '@/hooks/queries';
import { useRecentProjects } from '@/hooks/useRecentProjects';
import styles from './CommandPalette.module.css';

interface Command {
  id: string;
  group: string;
  label: string;
  hint?: string;
  icon: ReactNode;
  to: string;
}

const PAGES: Command[] = [
  { id: 'p-home', group: 'Pages', label: 'Overview', icon: <LayoutDashboard size={15} />, to: '/' },
  { id: 'p-repos', group: 'Pages', label: 'Repositories', icon: <ListTree size={15} />, to: '/repositories' },
  { id: 'p-plan', group: 'Pages', label: 'Remediation plan', icon: <Route size={15} />, to: '/plan' },
  { id: 'p-matrix', group: 'Pages', label: 'Compatibility matrix', icon: <ClipboardList size={15} />, to: '/matrix' },
  { id: 'p-progress', group: 'Pages', label: 'In progress', icon: <ClipboardList size={15} />, to: '/in-progress' },
  { id: 'p-plans', group: 'Pages', label: 'Tracked plans', icon: <ClipboardList size={15} />, to: '/plans' },
  { id: 'p-upload', group: 'Pages', label: 'Upload a report', icon: <UploadCloud size={15} />, to: '/uploads' },
  { id: 'p-pkg', group: 'Pages', label: 'Package explorer', icon: <PackageSearch size={15} />, to: '/packages' },
];

const MAX_REPOS = 12;

/** Ctrl/Cmd+K quick switcher: jump to any repository, page, or package without touching the mouse. */
export function CommandPalette({ open, onClose }: { open: boolean; onClose: () => void }) {
  const navigate = useNavigate();
  const directory = useProjectDirectory();
  const recent = useRecentProjects();
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const list = useRef<HTMLUListElement>(null);

  useEffect(() => {
    if (open) {
      setQuery('');
      setActive(0);
    }
  }, [open]);

  const commands = useMemo<Command[]>(() => {
    const q = query.trim().toLowerCase();
    const repo = (p: { id: number; slug: string }, group: string): Command => ({
      id: `${group}-${p.id}`,
      group,
      label: p.slug,
      icon: <FolderGit2 size={15} />,
      to: `/projects/${p.id}`,
    });
    if (!q) {
      return [...recent.map((p) => repo(p, 'Recently viewed')), ...PAGES];
    }
    const repos = (directory.data ?? [])
      .filter((p) => p.slug.toLowerCase().includes(q))
      .slice(0, MAX_REPOS)
      .map((p) => repo(p, 'Repositories'));
    const pages = PAGES.filter((p) => p.label.toLowerCase().includes(q));
    const pkg: Command[] = /^[\w.-]+:[\w.-]+$/.test(query.trim())
      ? [{ id: 'pkg', group: 'Packages', label: query.trim(), hint: 'open in package explorer', icon: <PackageSearch size={15} />, to: `/packages?name=${encodeURIComponent(query.trim())}` }]
      : [];
    return [...pkg, ...repos, ...pages];
  }, [query, directory.data, recent]);

  useEffect(() => {
    setActive(0);
  }, [query]);
  useEffect(() => {
    list.current?.querySelector('[aria-selected="true"]')?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  if (!open) return null;

  const run = (c: Command | undefined) => {
    if (!c) return;
    onClose();
    navigate(c.to);
  };

  return (
    <div className={styles.backdrop} onMouseDown={onClose}>
      <div className={styles.palette} role="dialog" aria-label="Quick search" onMouseDown={(e) => e.stopPropagation()}>
        <label className={styles.input}>
          <Search size={17} />
          <input
            autoFocus
            value={query}
            placeholder="Search repositories, pages, or type groupId:artifactId…"
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'ArrowDown') {
                e.preventDefault();
                setActive((i) => Math.min(commands.length - 1, i + 1));
              } else if (e.key === 'ArrowUp') {
                e.preventDefault();
                setActive((i) => Math.max(0, i - 1));
              } else if (e.key === 'Enter') {
                run(commands[active]);
              } else if (e.key === 'Escape') {
                onClose();
              }
            }}
          />
          <kbd>Esc</kbd>
        </label>
        <ul className={styles.results} role="listbox" ref={list}>
          {commands.map((c, i) => (
            <li key={c.id}>
              {c.group !== commands[i - 1]?.group && <div className={styles.group}>{c.group}</div>}
              <button
                type="button"
                role="option"
                aria-selected={i === active}
                className={clsx(styles.item, i === active && styles.active)}
                onMouseEnter={() => setActive(i)}
                onClick={() => run(c)}
              >
                {c.icon}
                <span>{c.label}</span>
                {c.hint && <small>{c.hint}</small>}
                {i === active && <CornerDownLeft size={13} className={styles.enter} />}
              </button>
            </li>
          ))}
          {!commands.length && <li className={styles.empty}>No matches for “{query}”.</li>}
        </ul>
        <footer className={styles.footer}>
          <span><kbd>↑</kbd><kbd>↓</kbd> move</span>
          <span><kbd>Enter</kbd> open</span>
        </footer>
      </div>
    </div>
  );
}
