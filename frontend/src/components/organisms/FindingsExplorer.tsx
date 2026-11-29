import clsx from 'clsx';
import { ChevronRight, CircleX, Hammer, Info, PlayCircle, ShieldCheck, TriangleAlert, Wrench } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { AnalysisView, CompatibilityFinding, FindingSeverity } from '@/api/types';
import { buildHierarchy } from '@/lib/findingHierarchy';
import { kindInfo, momentOf, momentText, severityName, type FailureMoment } from '@/lib/findingKinds';
import { prettySymbol } from '@/lib/jvm';
import type { SourceUsage } from '@/api/types';
import { CallHierarchy } from '../molecules/CallHierarchy';
import { SourceSnippet } from '../molecules/SourceSnippet';
import styles from './FindingsExplorer.module.css';

const RANK: Record<FindingSeverity, number> = { BLOCKER: 0, MAJOR: 1, MINOR: 2, INFO: 3 };

export function SeverityIcon({ severity, size = 15 }: { severity: FindingSeverity; size?: number }) {
  switch (severity) {
    case 'BLOCKER':
      return <CircleX size={size} className={styles.error} aria-label="Error" />;
    case 'MAJOR':
      return <TriangleAlert size={size} className={styles.warning} aria-label="Warning" />;
    case 'MINOR':
      return <TriangleAlert size={size} className={styles.weak} aria-label="Weak warning" />;
    default:
      return <Info size={size} className={styles.info} aria-label="Info" />;
  }
}

const momentIcon: Record<FailureMoment, React.ReactNode> = {
  compile: <Hammer size={14} />,
  startup: <Hammer size={14} />,
  runtime: <PlayCircle size={14} />,
  maybe: <PlayCircle size={14} />,
  never: <ShieldCheck size={14} />,
};

/** Short, IDE-like one-line title for the tree. */
function itemTitle(f: CompatibilityFinding): { primary: string; secondary: string } {
  const api = f.evidence.apiSymbol as string | undefined;
  if (api) {
    return { primary: prettySymbol(api).text, secondary: String(f.evidence.consumer ?? f.location ?? '') };
  }
  return { primary: f.symbol, secondary: f.location ?? '' };
}

interface Group {
  name: string;
  worst: FindingSeverity;
  items: CompatibilityFinding[];
}

/**
 * Problems view in the style of IntelliJ's Inspection Results: grouped problem tree on the left, the selected
 * problem's explanation, call hierarchy and fixes on the right.
 */
export function FindingsExplorer({
  findings,
  analysis,
  initialFindingId,
}: {
  findings: CompatibilityFinding[];
  analysis: AnalysisView;
  initialFindingId?: number;
}) {
  const groups = useMemo<Group[]>(() => {
    const byGroup = new Map<string, CompatibilityFinding[]>();
    [...findings]
      .sort((a, b) => RANK[a.severity] - RANK[b.severity])
      .forEach((f) => {
        const g = kindInfo(f.kind).group;
        byGroup.set(g, [...(byGroup.get(g) ?? []), f]);
      });
    return [...byGroup.entries()]
      .map(([name, items]) => ({ name, items, worst: items[0]!.severity }))
      .sort((a, b) => RANK[a.worst] - RANK[b.worst]);
  }, [findings]);

  const [selectedId, setSelectedId] = useState<number | undefined>(
    findings.some((f) => f.id === initialFindingId) ? initialFindingId : groups[0]?.items[0]?.id,
  );
  const [collapsed, setCollapsed] = useState<Set<string>>(
    () => new Set(groups.filter((g) => g.worst === 'INFO').map((g) => g.name)),
  );
  const selected = findings.find((f) => f.id === selectedId) ?? groups[0]?.items[0];

  const counts = (['BLOCKER', 'MAJOR', 'MINOR', 'INFO'] as FindingSeverity[]).map((s) => ({
    s,
    n: findings.filter((f) => f.severity === s).length,
  }));

  if (!findings.length) {
    return <p className={styles.empty}>No problems found.</p>;
  }

  return (
    <div className={styles.explorer}>
      <div className={styles.treePane}>
        <div className={styles.summary}>
          {counts.map(({ s, n }) => (
            <span key={s} className={clsx(styles.count, n === 0 && styles.zero)} title={severityName[s]}>
              <SeverityIcon severity={s} size={14} />
              {n}
            </span>
          ))}
        </div>
        <ul className={styles.tree} role="tree">
          {groups.map((g) => {
            const open = !collapsed.has(g.name);
            return (
              <li key={g.name} role="treeitem" aria-expanded={open}>
                <button
                  type="button"
                  className={styles.groupRow}
                  onClick={() =>
                    setCollapsed((prev) => {
                      const next = new Set(prev);
                      if (next.has(g.name)) next.delete(g.name);
                      else next.add(g.name);
                      return next;
                    })
                  }
                >
                  <ChevronRight size={13} className={clsx(styles.chevron, open && styles.chevronOpen)} />
                  <SeverityIcon severity={g.worst} size={14} />
                  <span className={styles.groupName}>{g.name}</span>
                  <span className={styles.groupCount}>{g.items.length}</span>
                </button>
                {open && (
                  <ul role="group">
                    {g.items.map((f) => {
                      const t = itemTitle(f);
                      return (
                        <li key={f.id} role="treeitem">
                          <button
                            type="button"
                            className={clsx(styles.itemRow, selected?.id === f.id && styles.selected)}
                            onClick={() => setSelectedId(f.id)}
                            title={`${t.primary}\n${t.secondary}`}
                          >
                            <SeverityIcon severity={f.severity} size={13} />
                            <span className={styles.itemPrimary}>{t.primary}</span>
                            {t.secondary && <span className={styles.itemSecondary}>{t.secondary}</span>}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </li>
            );
          })}
        </ul>
      </div>

      {selected && <ProblemDetail finding={selected} analysis={analysis} />}
    </div>
  );
}

interface Located extends SourceUsage {
  /** For dependency problems: the dependency class this file uses, which in turn calls the removed API. */
  via?: string;
}

/** Every place in the project's own sources the finding points at. */
function locationsOf(f: CompatibilityFinding): Located[] {
  const direct = Array.isArray(f.evidence.usages) ? (f.evidence.usages as SourceUsage[]) : [];
  const reach = (f.evidence.reachableFrom ?? {}) as Record<string, SourceUsage[]>;
  const viaDependency = Object.entries(reach).flatMap(([referrer, usages]) =>
    (usages ?? []).map((u) => ({ ...u, via: referrer })),
  );
  return [...direct, ...viaDependency];
}

const INITIAL_SNIPPETS = 3;

function CodeLocations({ finding, projectId }: { finding: CompatibilityFinding; projectId: number }) {
  const [showAll, setShowAll] = useState(false);
  const locations = locationsOf(finding);
  const isDependencyProblem = finding.kind.endsWith('_BY_DEPENDENCY');
  if (!locations.length) {
    return isDependencyProblem ? (
      <section className={styles.section}>
        <h4>Where in your code</h4>
        <p className={styles.muted}>
          None of your files reference the dependency classes involved directly. The failing call is reached through the
          framework (auto-configuration, reflection or serialization), so it will surface at runtime, not in your sources.
        </p>
      </section>
    ) : null;
  }
  const shown = showAll ? locations : locations.slice(0, INITIAL_SNIPPETS);
  return (
    <section className={styles.section}>
      <h4>
        Where in your code · {locations.length} {locations.length === 1 ? 'place' : 'places'}
      </h4>
      <div className={styles.snippets}>
        {shown.map((u) => (
          <div key={`${u.file}:${u.line}:${u.via ?? ''}`}>
            {u.via && (
              <p className={styles.via}>
                uses <code>{u.via.substring(u.via.lastIndexOf('.') + 1)}</code>, which calls the removed API
              </p>
            )}
            <SourceSnippet projectId={projectId} file={u.file} line={u.line} mark={u.evidence} />
          </div>
        ))}
      </div>
      {locations.length > INITIAL_SNIPPETS && (
        <button type="button" className={styles.more} onClick={() => setShowAll((v) => !v)}>
          {showAll ? 'Show fewer' : `Show ${locations.length - INITIAL_SNIPPETS} more`}
        </button>
      )}
      {finding.evidence.lexicalMatch === true && (
        <p className={styles.muted}>Found by reading the source text; build the project once for a bytecode-exact check.</p>
      )}
    </section>
  );
}

function ProblemDetail({ finding: f, analysis }: { finding: CompatibilityFinding; analysis: AnalysisView }) {
  const info = kindInfo(f.kind);
  const hierarchy = buildHierarchy(f, analysis);
  const fixes = info.fix(f, analysis);
  const title = itemTitle(f).primary;
  return (
    <div className={styles.detail}>
      <div className={styles.detailHead}>
        <span className={clsx(styles.severityPill, styles[`pill${f.severity}`])}>
          <SeverityIcon severity={f.severity} size={13} />
          {severityName[f.severity]}
        </span>
        <span className={styles.kind}>{info.group}</span>
      </div>
      <h3 className={styles.symbol}>{title}</h3>
      <span className={clsx(styles.moment, styles[`moment_${momentOf(f)}`])}>
        {momentIcon[momentOf(f)]}
        {momentText[momentOf(f)]}
      </span>

      <section className={styles.section}>
        <h4>Why</h4>
        <p>{info.why(f, analysis)}</p>
      </section>

      <CodeLocations finding={f} projectId={analysis.projectId} />

      {hierarchy.length > 0 && (
        <section className={styles.section}>
          <h4>{f.kind.startsWith('REMOVED_') ? 'Call hierarchy - callers of the removed API' : 'Details'}</h4>
          <CallHierarchy key={f.id} roots={hierarchy} />
        </section>
      )}

      {fixes.length > 0 && (
        <section className={styles.section}>
          <h4>
            <Wrench size={13} /> How to fix
          </h4>
          <ol className={styles.fixes}>
            {fixes.map((x) => (
              <li key={x}>{x}</li>
            ))}
          </ol>
        </section>
      )}

      <details className={styles.raw}>
        <summary>Technical details</summary>
        <p>{f.detail}</p>
        <code>{f.symbol}</code>
        {f.location && <code>{f.location}</code>}
      </details>
    </div>
  );
}
