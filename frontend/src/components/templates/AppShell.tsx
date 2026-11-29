import clsx from 'clsx';
import {
  FolderGit2,
  LayoutDashboard,
  ClipboardList,
  Grid3x3,
  Hourglass,
  ListTree,
  Search,
  PackageSearch,
  PanelLeftClose,
  PanelLeftOpen,
  Route,
  ShieldCheck,
  UploadCloud, Waves, Network, FolderInput } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom';
import { BackgroundPicker } from '@/components/molecules/BackgroundPicker';
import { CommandPalette } from '@/components/organisms/CommandPalette';
import { useRecentProjects } from '@/hooks/useRecentProjects';
import { useIntelligenceSources, useInProgressMarks } from '@/hooks/queries';
import { useSidebar } from '@/hooks/useSidebar';
import styles from './AppShell.module.css';

const nav = [
  { to: '/', label: 'Overview', icon: LayoutDashboard, end: true, section: 'Decide' },
  { to: '/repositories', label: 'Repositories', icon: ListTree, end: false, section: 'Decide' },
  { to: '/waves', label: 'Migration waves', icon: Waves, end: false, section: 'Decide' },
  { to: '/similar', label: 'Similar repositories', icon: Network, end: false, section: 'Decide' },
  { to: '/in-progress', label: 'In progress', icon: Hourglass, end: false, section: 'Track' },
  { to: '/plan', label: 'Remediation plan', icon: Route, end: true, section: 'Track' },
  { to: '/plans', label: 'Tracked plans', icon: ClipboardList, end: false, section: 'Track' },
  { to: '/matrix', label: 'Compatibility matrix', icon: Grid3x3, end: false, section: 'Evidence' },
  { to: '/jars', label: 'Jar search', icon: Search, end: false, section: 'Evidence' },
  { to: '/packages', label: 'Package explorer', icon: PackageSearch, end: false, section: 'Evidence' },
  { to: '/uploads', label: 'Reports', icon: UploadCloud, end: false, section: 'Evidence' },
  { to: '/import', label: 'Import', icon: FolderInput, end: false, section: 'Evidence' },
];

const sourceName: Record<string, string> = { UPLOADED_REPORTS: 'Uploaded reports', OSV: 'OSV.dev', SNYK: 'Snyk API' };

/**
 * Persistent frame: brand, primary navigation and data-source status; pages render into the outlet.
 * The left panel is either expanded or an icon rail: one button (or Ctrl+B) switches.
 */
export function AppShell() {
  const sources = useIntelligenceSources();
  const { mode, toggle } = useSidebar();
  // An earlier "hidden" choice shows as the icon rail: the panel is never out of reach.
  const collapsed = mode !== 'expanded';
  const recentAll = useRecentProjects();
  const working = useInProgressMarks().data ?? [];
  // A repository listed under "Working on" is not repeated under "Recently viewed".
  const recent = recentAll.filter((r) => !working.some((w) => w.projectId === r.id));
  const [searching, setSearching] = useState(false);
  const { pathname } = useLocation();

  // Every new page starts at the top, like a normal website.
  // Braces matter: newer browsers return a Promise from scrollTo, and an effect must not return it.
  useEffect(() => {
    window.scrollTo({ top: 0 });
  }, [pathname]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const typing = /INPUT|TEXTAREA|SELECT/.test((e.target as HTMLElement).tagName);
      if (((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') || (e.key === '/' && !typing)) {
        e.preventDefault();
        setSearching(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  return (
    <div className={clsx(styles.shell, collapsed && styles.collapsed)}>
      {(
        <aside className={styles.sidebar} aria-label="Main navigation">
          <div className={styles.brand}>
            <span className={styles.logo}>
              <ShieldCheck size={18} />
            </span>
            {!collapsed && (
              <div className={styles.brandText}>
                <strong>Snyk Rewrite</strong>
                <small>Remediation control room</small>
              </div>
            )}
            <button
              type="button"
              className={styles.toggleBtn}
              onClick={toggle}
              aria-label={collapsed ? 'Expand left panel' : 'Collapse left panel'}
              title={`${collapsed ? 'Expand' : 'Collapse to icons'} (Ctrl+B)`}
            >
              {collapsed ? <PanelLeftOpen size={15} /> : <PanelLeftClose size={15} />}
            </button>
          </div>

          <nav className={styles.nav}>
            {nav.map(({ to, label, icon: Icon, end, section }, i) => (
              <span key={to} className={styles.navItem}>
              {!collapsed && nav[i - 1]?.section !== section && <span className={styles.navTitle}>{section}</span>}
              {collapsed && i > 0 && nav[i - 1]?.section !== section && <span className={styles.navDivider} />}
              <NavLink
                key={to}
                to={to}
                end={end}
                title={collapsed ? label : undefined}
                aria-label={label}
                className={({ isActive }) => clsx(styles.link, isActive && styles.active)}
              >
                <Icon size={17} />
                {!collapsed && label}
                {!collapsed && to === '/in-progress' && working.length > 0 && <span className={styles.count}>{working.length}</span>}
              </NavLink>
              </span>
            ))}
          </nav>

          {!collapsed && working.length > 0 && (
            <nav className={styles.nav} aria-label="Repositories in progress">
              <span className={styles.navTitle}>Working on</span>
              {working.slice(0, 6).map((w) => (
                <NavLink
                  key={w.projectId}
                  to={`/projects/${w.projectId}`}
                  className={({ isActive }) => clsx(styles.link, styles.recent, isActive && styles.active)}
                  title={w.note ? `${w.slug} - ${w.note}` : w.slug}
                >
                  <span className={styles.workingDot} />
                  <span>{w.slug.split('/').pop()}</span>
                </NavLink>
              ))}
              {working.length > 6 && (
                <Link to="/in-progress" className={clsx(styles.link, styles.recent)}>
                  <span>{working.length - 6} more…</span>
                </Link>
              )}
            </nav>
          )}

          {!collapsed && recent.length > 0 && (
            <nav className={styles.nav} aria-label="Recently viewed repositories">
              <span className={styles.navTitle}>Recently viewed</span>
              {recent.map((r) => (
                <NavLink key={r.id} to={`/projects/${r.id}`} className={({ isActive }) => clsx(styles.link, styles.recent, isActive && styles.active)} title={r.slug}>
                  <FolderGit2 size={15} />
                  <span>{r.slug.split('/').pop()}</span>
                </NavLink>
              ))}
            </nav>
          )}

          <div className={styles.appearance}>
            <BackgroundPicker compact={collapsed} />
          </div>

          <div className={styles.footer} title={collapsed ? (sources.data ?? []).map((s) => sourceName[s] ?? s).join(', ') : undefined}>
            {!collapsed && <span className={styles.footerTitle}>Vulnerability intelligence</span>}
            {(sources.data ?? []).map((s) => (
              <span key={s} className={styles.source}>
                <span className={styles.dot} />
                {!collapsed && (sourceName[s] ?? s)}
              </span>
            ))}
          </div>
        </aside>
      )}
      <main className={styles.main}>
        <div className={styles.topbar}>
          <button type="button" className={styles.search} onClick={() => setSearching(true)}>
            <Search size={15} />
            <span>Jump to a repository or page…</span>
            <kbd>Ctrl K</kbd>
          </button>
          <Link to="/uploads" className={styles.topAction}>
            <UploadCloud size={15} />
            Upload report
          </Link>
        </div>
        <div className={styles.content}>
          <Outlet />
        </div>
      </main>
      <CommandPalette open={searching} onClose={() => setSearching(false)} />
    </div>
  );
}
