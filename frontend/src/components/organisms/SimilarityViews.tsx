import clsx from 'clsx';
import { RotateCcw, Save, Settings2, Sigma } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import type { JarMatch, JavaRule, SetMath, SimilaritySettings } from '@/api/decisions';
import { useCohortMatrix, usePairMath, useSaveSimilaritySettings, useSimilaritySettings } from '@/hooks/decisions';
import { formatNumber } from '@/lib/format';
import { Badge } from '../atoms/Badge';
import { Button } from '../atoms/Button';
import { Skeleton } from '../atoms/Skeleton';
import { FullscreenDialog } from '../molecules/FullscreenDialog';
import styles from './SimilarityViews.module.css';

const pct = (n: number) => `${Math.round(n * 1000) / 10}%`;

export const DEFAULT_SETTINGS: SimilaritySettings = {
  weightVulnerabilities: 0.4,
  weightJars: 0.2,
  weightPlatform: 0.3,
  weightCode: 0.1,
  jarMatch: 'RELEASE_LINE',
  includeJava: true,
  javaRule: 'DISTANCE',
  bootShare: 0.6,
  bootSameMajor: 0.6,
  cohortThreshold: 0.42,
  separateBootMajors: true,
};

// ------------------------------------------------------------------------------------------------ settings

function Choice<T extends string>({ value, options, onChange }: { value: T; options: { id: T; label: string; hint: string }[]; onChange: (v: T) => void }) {
  return (
    <div className={styles.choice} role="radiogroup">
      {options.map((o) => (
        <button key={o.id} type="button" role="radio" aria-checked={value === o.id} className={clsx(styles.choiceBtn, value === o.id && styles.on)} onClick={() => onChange(o.id)} title={o.hint}>
          <strong>{o.label}</strong>
          <small>{o.hint}</small>
        </button>
      ))}
    </div>
  );
}

function Slider({ label, value, onChange, min = 0, max = 100, suffix = '%', hint }: {
  label: string;
  value: number;
  onChange: (v: number) => void;
  min?: number;
  max?: number;
  suffix?: string;
  hint?: string;
}) {
  return (
    <label className={styles.slider} title={hint}>
      <span>
        {label} <b>{value}{suffix}</b>
      </span>
      <input type="range" min={min} max={max} step={1} value={value} onChange={(e) => onChange(Number(e.target.value))} />
      {hint && <small>{hint}</small>}
    </label>
  );
}

/**
 * How similarity is calculated - weights, how jars match, whether and how Java counts, how Spring Boot lines
 * compare, and when repositories form one cohort. Saved for the whole team; every score and cohort follows.
 */
export function SimilaritySettingsPanel() {
  const saved = useSimilaritySettings();
  const save = useSaveSimilaritySettings();
  const [s, setS] = useState<SimilaritySettings>(DEFAULT_SETTINGS);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    if (saved.data) setS(saved.data);
  }, [saved.data]);
  const set = <K extends keyof SimilaritySettings>(k: K, v: SimilaritySettings[K]) => setS((x) => ({ ...x, [k]: v }));
  const w = (k: 'weightVulnerabilities' | 'weightJars' | 'weightPlatform' | 'weightCode') => Math.round(s[k] * 100);
  const sum = w('weightVulnerabilities') + w('weightJars') + w('weightPlatform') + w('weightCode');
  const changed = JSON.stringify(s) !== JSON.stringify(saved.data);
  const formula = `${(s.weightVulnerabilities / Math.max(0.01, sum / 100)).toFixed(2)} × vulnerabilities + ${(s.weightJars / Math.max(0.01, sum / 100)).toFixed(2)} × jars + ${(s.weightPlatform / Math.max(0.01, sum / 100)).toFixed(2)} × platform + ${(s.weightCode / Math.max(0.01, sum / 100)).toFixed(2)} × code rules`;

  return (
    <section className={styles.panel}>
      <button type="button" className={styles.panelHead} onClick={() => setOpen((o) => !o)} aria-expanded={open}>
        <Settings2 size={15} />
        <strong>How similarity is calculated</strong>
        <code>{formula}</code>
        <span className={styles.summary}>
          jars: {s.jarMatch === 'EXACT' ? 'exact version' : s.jarMatch === 'LIBRARY' ? 'any version' : 'same release line'} · Java:{' '}
          {s.includeJava ? s.javaRule.toLowerCase() : 'not considered'} · cohort ≥ {Math.round(s.cohortThreshold * 100)}%
        </span>
        <span className={styles.toggleText}>{open ? 'hide settings' : 'change'}</span>
      </button>
      {open && (
        <div className={styles.panelBody}>
          <div className={styles.group}>
            <h4>1. Weights - what matters most {sum !== 100 && <small>(sum {sum}% - saved as shares of 100%)</small>}</h4>
            <div className={styles.sliders}>
              <Slider label="Shared Snyk vulnerabilities" value={w('weightVulnerabilities')} onChange={(v) => set('weightVulnerabilities', v / 100)} hint="Same advisory in both: one fix removes it in both." />
              <Slider label="Same vulnerable jars" value={w('weightJars')} onChange={(v) => set('weightJars', v / 100)} hint="Same libraries to upgrade." />
              <Slider label="Platform (Spring Boot, Java)" value={w('weightPlatform')} onChange={(v) => set('weightPlatform', v / 100)} hint="Same migration steps, so outcomes transfer." />
              <Slider label="Same Snyk Code rules" value={w('weightCode')} onChange={(v) => set('weightCode', v / 100)} hint="Same code fixes can be reused." />
            </div>
          </div>
          <div className={styles.group}>
            <h4>2. When are two vulnerable jars "the same"?</h4>
            <Choice<JarMatch>
              value={s.jarMatch}
              onChange={(v) => set('jarMatch', v)}
              options={[
                { id: 'EXACT', label: 'Exact version', hint: '2.13.3 ≠ 2.13.5' },
                { id: 'RELEASE_LINE', label: 'Same release line', hint: '2.13.3 = 2.13.5, 2.13 ≠ 2.14 (recommended)' },
                { id: 'LIBRARY', label: 'Same library', hint: 'any version: 2.9 = 2.17' },
              ]}
            />
          </div>
          <div className={styles.group}>
            <h4>3. Platform: Spring Boot and Java</h4>
            <label className={styles.check}>
              <input type="checkbox" checked={s.includeJava} onChange={(e) => set('includeJava', e.target.checked)} />
              Consider Java <small>- Snyk findings do not depend on the JDK; Java only changes which fixes are reachable (Spring Boot 3+ needs Java 17).</small>
            </label>
            {s.includeJava && (
              <>
                <Choice<JavaRule>
                  value={s.javaRule}
                  onChange={(v) => set('javaRule', v)}
                  options={[
                    { id: 'BAND', label: 'Below 17 / 17+', hint: 'same side of the Spring Boot 3 gate = 1, else 0 (recommended)' },
                    { id: 'DISTANCE', label: 'Distance', hint: '1 − |a − b| ÷ 9: 8 vs 17 = 0' },
                    { id: 'EXACT', label: 'Exact release', hint: 'same Java = 1, else 0' },
                  ]}
                />
                <Slider label="Spring Boot's share of the platform part" value={Math.round(s.bootShare * 100)} onChange={(v) => set('bootShare', v / 100)} hint={`Java gets the remaining ${100 - Math.round(s.bootShare * 100)}%.`} />
              </>
            )}
            <Slider
              label="Spring Boot score for the same major, another line (2.3 vs 2.7)"
              value={Math.round(s.bootSameMajor * 100)}
              onChange={(v) => set('bootSameMajor', v / 100)}
              hint="Same line (2.7.2 vs 2.7.18) always scores 100%, another major 0%."
            />
          </div>
          <div className={styles.group}>
            <h4>4. Cohorts</h4>
            <Slider label="Join repositories into one cohort at similarity ≥" value={Math.round(s.cohortThreshold * 100)} min={10} max={90} onChange={(v) => set('cohortThreshold', v / 100)} hint="Lower = fewer, bigger cohorts; higher = tighter groups." />
            <label className={styles.check}>
              <input type="checkbox" checked={s.separateBootMajors} onChange={(e) => set('separateBootMajors', e.target.checked)} />
              Never mix Spring Boot majors in one cohort <small>(2.x and 3.x need different migrations)</small>
            </label>
          </div>
          <div className={styles.actions}>
            <Button variant="primary" icon={<Save size={14} />} loading={save.isPending} disabled={!changed || sum === 0} onClick={() => save.mutate(s)}>
              Save and recalculate everything
            </Button>
            <Button variant="ghost" icon={<RotateCcw size={14} />} onClick={() => setS(DEFAULT_SETTINGS)}>
              Defaults
            </Button>
            {save.isSuccess && !changed && <Badge tone="ok">recalculated</Badge>}
            {save.isError && <Badge tone="bad">{(save.error as Error).message}</Badge>}
            <small className={styles.muted}>Saved for the whole team: Similar repositories, Migration waves and every cohort use it.</small>
          </div>
        </div>
      )}
    </section>
  );
}

// ------------------------------------------------------------------------------------------------ cohort matrix

/** Heat colour for a similarity: one hue, darker = more similar. */
const heat = (v: number) => `color-mix(in oklab, var(--brand-600) ${Math.round(Math.max(0, Math.min(1, v)) * 85)}%, var(--surface))`;

/** Every member against every other member of one cohort; click a cell for that pair's math. */
export function CohortMatrixDialog({ rank, onClose }: { rank: number; onClose: () => void }) {
  const m = useCohortMatrix(rank);
  const [pair, setPair] = useState<[number, number] | null>(null);
  const d = m.data;
  const short = (slug: string) => slug.split('/').pop() ?? slug;
  return (
    <FullscreenDialog
      onClose={onClose}
      title={
        <span className={styles.dTitle}>
          <Sigma size={16} /> Cohort #{rank} {d ? `· ${d.name}` : ''}
        </span>
      }
    >
      {!d ? (
        <Skeleton height={300} />
      ) : (
        <div className={styles.matrixWrap}>
          <p className={styles.facts}>
            <span>
              <b>{d.members.length}</b> repositories
            </span>
            <span>
              average similarity <b>{pct(d.cohesion)}</b>
            </span>
            <span>
              lowest pair <b>{pct(d.minimum)}</b>
            </span>
            <span>
              highest pair <b>{pct(d.maximum)}</b>
            </span>
            <small>Each cell compares the row with the column. Click a cell for its full math.</small>
          </p>
          <div className={styles.matrixScroll}>
            <table className={styles.matrix}>
              <thead>
                <tr>
                  <th />
                  {d.members.map((mm) => (
                    <th key={mm.projectId} className={styles.colHead} title={mm.slug}>
                      <span>{short(mm.slug)}</span>
                    </th>
                  ))}
                  <th className={styles.avgHead}>Avg to others</th>
                </tr>
              </thead>
              <tbody>
                {d.members.map((row, i) => (
                  <tr key={row.projectId}>
                    <th className={styles.rowHead} title={row.slug}>
                      {row.pilot && <Badge tone="brand">pilot</Badge>} {short(row.slug)}
                      <small>
                        {row.bootNow ? `Boot ${row.bootNow}` : 'no Boot'} · Java {row.javaNow ?? '?'}
                      </small>
                    </th>
                    {d.members.map((col, k) => {
                      const c = d.matrix[i]?.[k];
                      return (
                        <td key={col.projectId} className={styles.cell}>
                          {c ? (
                            <button
                              type="button"
                              style={{ background: heat(c.total), color: c.total > 0.55 ? 'var(--ink-inverse)' : 'var(--ink-1)' }}
                              onClick={() => setPair([row.projectId, col.projectId])}
                              title={`${row.slug} vs ${col.slug}\nvulnerabilities ${pct(c.vulnerabilities)} · jars ${pct(c.jars)} · platform ${pct(c.platform)} · code ${pct(c.code)}`}
                            >
                              {Math.round(c.total * 100)}
                            </button>
                          ) : (
                            <span className={styles.self}>—</span>
                          )}
                        </td>
                      );
                    })}
                    <td className={styles.avg}>{pct(d.averageToOthers[i] ?? 0)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {pair && <PairMath a={pair[0]} b={pair[1]} />}
        </div>
      )}
    </FullscreenDialog>
  );
}

// ------------------------------------------------------------------------------------------------ pair math

function MathRow({ label, m, counts, note }: { label: string; m: SetMath; counts?: [string, string]; note?: ReactNode }) {
  return (
    <tr>
      <td>{label}</td>
      <td className={styles.r}>{formatNumber(m.countA)}</td>
      <td className={styles.r}>{formatNumber(m.countB)}</td>
      <td className={styles.r}>
        <b>{formatNumber(m.shared)}</b>
      </td>
      <td className={styles.r}>{formatNumber(m.union)}</td>
      <td className={styles.r}>
        <b>{pct(m.score)}</b>
      </td>
      <td className={styles.muted}>{note ?? (counts ? `${counts[0]} / ${counts[1]}` : '')}</td>
    </tr>
  );
}

function List({ title, items, render }: { title: string; items: string[]; render?: (s: string) => ReactNode }) {
  if (items.length === 0) return null;
  return (
    <details className={styles.list}>
      <summary>
        {title} <b>({formatNumber(items.length)})</b>
      </summary>
      <ul>
        {items.slice(0, 400).map((x) => (
          <li key={x}>{render ? render(x) : x}</li>
        ))}
        {items.length > 400 && <li>+{items.length - 400} more</li>}
      </ul>
    </details>
  );
}

/** Every count and list behind one pair's similarity, expandable on demand. */
export function PairMath({ a, b }: { a: number; b: number }) {
  const q = usePairMath(a, b);
  const p = q.data;
  if (!p) return <Skeleton height={200} />;
  const A = p.a.slug.split('/').pop();
  const B = p.b.slug.split('/').pop();
  const s = p.settings;
  const jarRule = s.jarMatch === 'EXACT' ? 'exact version' : s.jarMatch === 'LIBRARY' ? 'same library' : 'same release line';
  return (
    <div className={styles.pair}>
      <header className={styles.pairHead}>
        <span>
          <Link to={`/projects/${p.a.projectId}`}>{p.a.slug}</Link> vs <Link to={`/projects/${p.b.projectId}`}>{p.b.slug}</Link>
        </span>
        <strong>{pct(p.total)}</strong>
      </header>
      <code className={styles.formula}>{p.formula}</code>

      <table className={styles.mathTable}>
        <thead>
          <tr>
            <th>Part (weight)</th>
            <th className={styles.r}>{A}</th>
            <th className={styles.r}>{B}</th>
            <th className={styles.r}>Shared</th>
            <th className={styles.r}>All distinct</th>
            <th className={styles.r}>Score</th>
            <th />
          </tr>
        </thead>
        <tbody>
          <MathRow label={`Open Snyk vulnerabilities (${Math.round(s.weightVulnerabilities * 100)}%)`} m={p.vulnerabilities} note="shared ÷ all distinct" />
          <MathRow label={`Vulnerable jars - exact version${s.jarMatch === 'EXACT' ? ' (counts)' : ''}`} m={p.jarsExact} note={s.jarMatch === 'EXACT' ? `weight ${Math.round(s.weightJars * 100)}%` : 'for comparison'} />
          <MathRow label={`Vulnerable jars - same release line${s.jarMatch === 'RELEASE_LINE' ? ' (counts)' : ''}`} m={p.jarsSameLine} note={s.jarMatch === 'RELEASE_LINE' ? `weight ${Math.round(s.weightJars * 100)}%` : 'for comparison'} />
          <MathRow label={`Snyk Code rules (${Math.round(s.weightCode * 100)}%)`} m={p.codeRules} note="shared ÷ all distinct" />
          <tr>
            <td>Platform ({Math.round(s.weightPlatform * 100)}%)</td>
            <td className={styles.r}>
              Boot {p.platform.bootA ?? '—'}
              {s.includeJava ? ` · Java ${p.platform.javaA ?? '?'}` : ''}
            </td>
            <td className={styles.r}>
              Boot {p.platform.bootB ?? '—'}
              {s.includeJava ? ` · Java ${p.platform.javaB ?? '?'}` : ''}
            </td>
            <td colSpan={2} className={styles.muted}>
              Boot {pct(p.platform.bootScore)}
              {s.includeJava ? ` × ${Math.round(s.bootShare * 100)}% + Java ${pct(p.platform.javaScore)} × ${100 - Math.round(s.bootShare * 100)}%` : ' (Java not considered)'}
            </td>
            <td className={styles.r}>
              <b>{pct(p.platform.score)}</b>
            </td>
            <td />
          </tr>
        </tbody>
      </table>
      <p className={styles.muted}>
        Jars are compared by <b>{jarRule}</b> (change it in "How similarity is calculated"). {A} has {formatNumber(p.onlyA)} vulnerabilities {B} does not; {B} has{' '}
        {formatNumber(p.onlyB)} that {A} does not.
      </p>

      <section className={styles.block}>
        <h4>Vulnerable jars, library by library</h4>
        <p className={styles.muted}>
          {p.commonJars.filter((j) => j.match === 'exact').length} exact · {p.commonJars.filter((j) => j.match === 'same line').length} same release line ·{' '}
          {p.commonJars.filter((j) => j.match === 'different line').length} different line · {p.jarsOnlyA.length} only in {A} · {p.jarsOnlyB.length} only in {B}
        </p>
        <details className={styles.list} open={p.commonJars.length <= 30}>
          <summary>
            Libraries both have <b>({p.commonJars.length})</b>
          </summary>
          <table className={styles.jarTable}>
            <thead>
              <tr>
                <th>Library</th>
                <th>{A}</th>
                <th>{B}</th>
                <th>Match</th>
              </tr>
            </thead>
            <tbody>
              {p.commonJars.map((j) => (
                <tr key={j.library}>
                  <td>{j.library}</td>
                  <td>{j.versionA}</td>
                  <td>{j.versionB}</td>
                  <td>
                    <Badge tone={j.match === 'exact' ? 'ok' : j.match === 'same line' ? 'brand' : 'warn'}>{j.match}</Badge>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </details>
        <List title={`Only in ${A}`} items={p.jarsOnlyA} />
        <List title={`Only in ${B}`} items={p.jarsOnlyB} />
      </section>

      <section className={styles.block}>
        <h4>All libraries they use (not only vulnerable) - not part of the score</h4>
        {p.libraries.available ? (
          <>
            <p className={styles.muted}>
              {A}: <b>{formatNumber(p.libraries.totalA)}</b> libraries · {B}: <b>{formatNumber(p.libraries.totalB)}</b> · shared <b>{formatNumber(p.libraries.sharedLibraries)}</b> (
              {pct(p.libraries.scoreByLibrary)}) · same version <b>{formatNumber(p.libraries.sharedExactVersion)}</b>. {p.libraries.note}
            </p>
            <List title="Shared libraries" items={p.libraries.sharedNames} />
            <List title={`Only in ${A}`} items={p.libraries.onlyA} />
            <List title={`Only in ${B}`} items={p.libraries.onlyB} />
          </>
        ) : (
          <p className={styles.muted}>{p.libraries.note}</p>
        )}
      </section>

      <section className={styles.block}>
        <h4>Shared vulnerabilities ({formatNumber(p.sharedAdvisories.length)})</h4>
        <details className={styles.list}>
          <summary>Show them</summary>
          <table className={styles.jarTable}>
            <tbody>
              {p.sharedAdvisories.map((x) => (
                <tr key={x.id}>
                  <td>
                    <Badge tone={x.severity === 'CRITICAL' || x.severity === 'HIGH' ? 'bad' : x.severity === 'MEDIUM' ? 'warn' : 'neutral'}>{x.severity.toLowerCase()}</Badge>
                  </td>
                  <td>{x.library}</td>
                  <td>{x.title}</td>
                  <td className={styles.muted}>{x.id}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </details>
      </section>

      <section className={styles.block}>
        <h4>Snyk Code rules</h4>
        <List title="Both have" items={p.sharedRules} />
        <List title={`Only in ${A}`} items={p.rulesOnlyA} />
        <List title={`Only in ${B}`} items={p.rulesOnlyB} />
        {p.sharedRules.length + p.rulesOnlyA.length + p.rulesOnlyB.length === 0 && <p className={styles.muted}>Neither has Snyk Code findings.</p>}
      </section>
    </div>
  );
}

/** One pair's math in a popup (from the Similar repositories table). */
export function PairMathDialog({ a, b, onClose }: { a: number; b: number; onClose: () => void }) {
  return (
    <FullscreenDialog onClose={onClose} title={<span className={styles.dTitle}><Sigma size={16} /> How similar are these two?</span>}>
      <PairMath a={a} b={b} />
    </FullscreenDialog>
  );
}
