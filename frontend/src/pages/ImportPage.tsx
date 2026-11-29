import clsx from 'clsx';
import { Download, FileSpreadsheet, FolderOpen, GitBranch, Loader2, RotateCcw, Upload } from 'lucide-react';
import { useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { importApi, type ImportJob } from '@/api/decisions';
import { Badge, type BadgeTone } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { TextInput } from '@/components/atoms/Field';
import { PageLayout } from '@/components/templates/PageLayout';
import { useImports, useImportTooling, useLoadData, useRetryImport, useStartImport } from '@/hooks/decisions';
import { formatDate } from '@/lib/format';
import styles from './ImportPage.module.css';

type Mode = 'folder' | 'urls' | 'sheet';

const STATUS: Record<ImportJob['status'], { label: string; tone: BadgeTone }> = {
  QUEUED: { label: 'waiting', tone: 'neutral' },
  RUNNING: { label: 'running', tone: 'brand' },
  DONE: { label: 'done', tone: 'ok' },
  FAILED: { label: 'failed', tone: 'bad' },
};

function AddRepositories() {
  const [mode, setMode] = useState<Mode>('urls');
  const [folder, setFolder] = useState('');
  const [urls, setUrls] = useState('');
  const [token, setToken] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const start = useStartImport();
  const tooling = useImportTooling();

  const submit = () => {
    const req =
      mode === 'folder'
        ? ({ kind: 'folder', folder } as const)
        : mode === 'urls'
          ? ({ kind: 'urls', urls: urls.split(/\r?\n/), token } as const)
          : ({ kind: 'sheet', file: file!, token } as const);
    start.mutate(req, {
      onSuccess: () => {
        setToken(''); // never kept in the page after use
        setUrls('');
        setFile(null);
      },
    });
  };
  const ready = mode === 'folder' ? folder.trim() !== '' : mode === 'urls' ? urls.trim() !== '' : file !== null;

  return (
    <section className={styles.card}>
      <h2>Add repositories</h2>
      <p className={styles.lead}>
        Each repository is cloned (or read in place), scanned with Snyk, its dependencies resolved and checked for unused ones. It then shows up everywhere: plans, waves, similarity, jar
        search.
      </p>
      <div className={styles.tabs} role="tablist">
        {(
          [
            ['urls', 'GitHub URLs', GitBranch],
            ['sheet', 'Excel / CSV of URLs', FileSpreadsheet],
            ['folder', 'Local folder', FolderOpen],
          ] as const
        ).map(([m, label, Icon]) => (
          <button key={m} type="button" role="tab" aria-selected={mode === m} className={clsx(styles.tab, mode === m && styles.tabOn)} onClick={() => setMode(m)}>
            <Icon size={14} /> {label}
          </button>
        ))}
      </div>

      {mode === 'folder' && (
        <label className={styles.field}>
          Folder that holds the checked-out repositories (or one repository)
          <TextInput value={folder} onChange={(e) => setFolder(e.target.value)} placeholder="C:\work\repos   or   /Users/me/code   or   /repos (in Docker)" />
          <small>Every sub-folder with a pom.xml, build.gradle or .git is added, read in place (nothing is copied). The name comes from its Git remote (owner/name).</small>
        </label>
      )}
      {mode === 'urls' && (
        <label className={styles.field}>
          Repository URLs, one per line
          <textarea rows={5} value={urls} onChange={(e) => setUrls(e.target.value)} placeholder={'https://github.com/owner/repo\nhttps://github.com/owner/another-repo'} />
        </label>
      )}
      {mode === 'sheet' && (
        <label className={styles.field}>
          Excel (.xlsx, .xls) or CSV file - every URL in any cell is imported
          <input type="file" accept=".xlsx,.xls,.csv,.txt" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </label>
      )}
      {mode !== 'folder' && (
        <label className={styles.field}>
          Personal access token (only for private repositories)
          <TextInput type="password" autoComplete="off" value={token} onChange={(e) => setToken(e.target.value)} placeholder="ghp_… or github_pat_…  (read access to contents is enough)" />
          <small>Used for this clone only. It is not saved in the database, the repository&rsquo;s Git config or the logs, and the field clears after you start.</small>
        </label>
      )}

      <div className={styles.row}>
        <Button variant="primary" icon={<Upload size={14} />} loading={start.isPending} disabled={!ready} onClick={submit}>
          Import and analyse
        </Button>
        {start.isError && <span className={styles.error}>{(start.error as Error).message}</span>}
        {start.isSuccess && <span className={styles.ok}>{start.data.length} repositor{start.data.length === 1 ? 'y' : 'ies'} queued</span>}
      </div>
      {tooling.data && (
        <p className={styles.tooling}>
          Clones go to <code>{tooling.data.reposRoot}</code> · git {tooling.data.git ? 'found' : 'not found'} · Snyk CLI {tooling.data.snyk ? 'found' : 'not found'}
          {tooling.data.snykNote && <span className={styles.warn}> - {tooling.data.snykNote}</span>}
        </p>
      )}
    </section>
  );
}

function Jobs() {
  const jobs = useImports();
  const retry = useRetryImport();
  if (!jobs.data?.length) return null;
  return (
    <section className={styles.card}>
      <h2>Imports</h2>
      <table className={styles.table}>
        <thead>
          <tr>
            <th>Repository</th>
            <th>From</th>
            <th>Status</th>
            <th>Result</th>
            <th>Started</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {jobs.data.map((j) => (
            <tr key={j.id}>
              <td>{j.projectId ? <Link to={`/projects/${j.projectId}`}>{j.slug}</Link> : j.slug}</td>
              <td className={styles.src} title={j.sourceUrl ?? j.localPath ?? ''}>
                {j.source === 'GIT' ? 'clone' : 'folder'}
              </td>
              <td>
                <Badge tone={STATUS[j.status].tone}>{STATUS[j.status].label}</Badge>
                {j.status === 'RUNNING' && j.step && (
                  <small className={styles.step}>
                    <Loader2 size={11} className={styles.spin} /> {j.step}
                  </small>
                )}
              </td>
              <td className={styles.notes}>
                {j.error && <span className={styles.error}>{j.error}</span>}
                {j.notes && j.notes.split('\n').map((n) => <span key={n}>{n}</span>)}
              </td>
              <td className={styles.when}>{formatDate(j.createdAt)}</td>
              <td>
                {(j.status === 'FAILED' || j.status === 'DONE') && (
                  <Button size="sm" icon={<RotateCcw size={12} />} loading={retry.isPending && retry.variables === j.id} onClick={() => retry.mutate(j.id)}
                    title="Run again (pull, scan, resolve). Private repositories need a new import with the token.">
                    Again
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

function MoveData() {
  const load = useLoadData();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [confirm, setConfirm] = useState(false);
  return (
    <section className={styles.card}>
      <h2>Move the analysis to another machine</h2>
      <p className={styles.lead}>
        One zip with everything this machine worked out: repositories, Snyk findings, plans, decisions, compatibility results, dependency inventory, unused dependencies. Load it on another
        machine to continue without cloning or scanning again.
      </p>
      <div className={styles.two}>
        <div>
          <h3>Save a data zip</h3>
          <a className={styles.download} href={importApi.exportUrl} download>
            <Download size={14} /> Download data zip
          </a>
          <small className={styles.hint}>Takes a few seconds; about 20-40 MB for 130 repositories.</small>
        </div>
        <div>
          <h3>Load a data zip</h3>
          <input ref={input} type="file" accept=".zip" onChange={(e) => { setFile(e.target.files?.[0] ?? null); setConfirm(false); }} />
          {file && (
            <label className={styles.confirm}>
              <input type="checkbox" checked={confirm} onChange={(e) => setConfirm(e.target.checked)} />
              Replace all data on this machine with {file.name} (all or nothing)
            </label>
          )}
          <Button variant="primary" icon={<Upload size={14} />} disabled={!file || !confirm} loading={load.isPending}
            onClick={() => file && load.mutate(file, { onSuccess: () => { setFile(null); setConfirm(false); if (input.current) input.current.value = ''; } })}>
            Load data zip
          </Button>
          {load.isError && <p className={styles.error}>{(load.error as Error).message}</p>}
          {load.isSuccess && (
            <p className={styles.ok}>
              Loaded {load.data.projects} repositories from {formatDate(load.data.exportedAt)} ({load.data.tables.reduce((n, t) => n + t.rows, 0).toLocaleString()} rows).
            </p>
          )}
        </div>
      </div>
    </section>
  );
}

/** Adds repositories (folder, URLs + token, Excel) and moves the whole analysis between machines as one zip. */
export function ImportPage() {
  return (
    <PageLayout trail={[{ label: 'Import' }]} title="Import" description="Add repositories to analyse, or move all of the analysis to another machine.">
      <AddRepositories />
      <Jobs />
      <MoveData />
    </PageLayout>
  );
}
