import clsx from 'clsx';
import { RefreshCw } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { LandscapePoint } from '@/api/decisions';
import { useFetchMissingSnyk } from '@/hooks/decisions';
import { useElementWidth } from '@/hooks/useElementWidth';
import { Button } from '../atoms/Button';
import styles from './VersionLandscapeChart.module.css';

const HEIGHT = 300;
const M = { top: 18, right: 16, bottom: 92, left: 44 };
const SEGS = [
  { key: 'critical', label: 'Critical', color: 'var(--sev-critical)' },
  { key: 'high', label: 'High', color: 'var(--sev-high)' },
  { key: 'medium', label: 'Medium', color: 'var(--sev-medium)' },
  { key: 'low', label: 'Low', color: 'var(--sev-low)' },
] as const;

function niceMax(v: number) {
  if (v <= 5) return 5;
  const p = 10 ** Math.floor(Math.log10(v));
  const n = v / p;
  return (n <= 2 ? 2 : n <= 5 ? 5 : 10) * p;
}

const major = (v: string) => v.split(/[.-]/)[0] ?? v;

/** A bar's top segment: rounded 4px at the data end, square at the baseline side. */
function topPath(x: number, y: number, w: number, h: number) {
  const r = Math.min(4, h, w / 2);
  return `M${x},${y + h}V${y + r}Q${x},${y} ${x + r},${y}H${x + w - r}Q${x + w},${y} ${x + w},${y + r}V${y + h}Z`;
}

/**
 * Every version of a jar - in use somewhere, reported vulnerable, or recommended by Snyk - oldest to newest.
 * Bar height = vulnerabilities: the jar's own, stacked by severity, and (optionally) a hatched segment for the jars that
 * version brings in. Under each bar: how many repositories run it and how many Snyk recommends it to. Click a bar to add
 * it to the comparison.
 */
export function VersionLandscapeChart({
  coordinate,
  points,
  selected,
  onToggle,
}: {
  coordinate: string;
  points: LandscapePoint[];
  selected: string[];
  onToggle: (version: string) => void;
}) {
  const [ref, width] = useElementWidth<HTMLDivElement>();
  const [withTransitive, setWithTransitive] = useState(true);
  const [hover, setHover] = useState<number | null>(null);
  const [onlyMarked, setOnlyMarked] = useState(false);
  const fetchMissing = useFetchMissingSnyk();
  // Unknown versions, the ones repositories run or Snyk recommends first (they matter most), newest first.
  const unknown = useMemo(
    () =>
      points
        .filter((p) => p.own.source === 'UNKNOWN')
        .sort((a, b) => Number(b.recommendedFor > 0 || b.repositories > 0) - Number(a.recommendedFor > 0 || a.repositories > 0))
        .map((p) => ({ packageName: coordinate, toVersion: p.version })),
    [points, coordinate],
  );

  const shown = useMemo(() => (onlyMarked ? points.filter((p) => p.repositories > 0 || p.recommendedFor > 0) : points), [points, onlyMarked]);
  const band = Math.max(18, (Math.max(320, width) - M.left - M.right) / Math.max(1, shown.length));
  const innerW = band * shown.length;
  const svgW = innerW + M.left + M.right;
  const innerH = HEIGHT - M.top - M.bottom;
  const barW = Math.max(8, Math.min(36, band * 0.62));
  const totalOf = (p: LandscapePoint) => p.own.total + (withTransitive ? p.transitiveTotal.total : 0);
  const max = niceMax(Math.max(1, ...shown.map(totalOf)));
  const y = (v: number) => innerH - (v / max) * innerH;
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => Math.round(max * t));
  const rotate = band < 54;

  // Major-version bands under the axis ("2.x", "3.x") so the timeline reads as release lines.
  const majors = useMemo(() => {
    const out: { label: string; from: number; to: number }[] = [];
    shown.forEach((p, i) => {
      const m = major(p.version);
      const last = out[out.length - 1];
      if (last && last.label === m) last.to = i;
      else out.push({ label: m, from: i, to: i });
    });
    return out;
  }, [shown]);

  const best = useMemo(() => {
    const known = shown.filter((p) => p.own.source !== 'UNKNOWN');
    const score = (p: LandscapePoint) => {
      const t = withTransitive ? p.transitiveTotal : null;
      return (p.own.critical + (t?.critical ?? 0)) * 1e6 + (p.own.high + (t?.high ?? 0)) * 1e4 + (p.own.medium + (t?.medium ?? 0)) * 100 + p.own.low + (t?.low ?? 0);
    };
    return known.filter((p) => p.recommendedFor > 0 || p.repositories > 0).sort((a, b) => score(a) - score(b))[0]?.version;
  }, [shown, withTransitive]);

  const h = hover !== null ? shown[hover] : undefined;

  return (
    <section className={styles.wrap}>
      <header className={styles.head}>
        <div>
          <h3>Versions and their vulnerabilities</h3>
          <p>
            Every version in use across the repositories or recommended by Snyk, oldest → newest. Bar = vulnerabilities on that version
            {withTransitive ? ' plus those of the jars it brings in (hatched)' : ''}. ★ = Snyk recommends it (number of repositories). Click bars to compare them below.
          </p>
        </div>
        <div className={styles.toggles}>
          <label>
            <input type="checkbox" checked={withTransitive} onChange={(e) => setWithTransitive(e.target.checked)} /> Include jars it brings in
          </label>
          <label>
            <input type="checkbox" checked={onlyMarked} onChange={(e) => setOnlyMarked(e.target.checked)} /> Only versions in use or recommended
          </label>
          {unknown.length > 0 && (
            <Button size="sm" variant="secondary" icon={<RefreshCw size={13} />} loading={fetchMissing.isPending} onClick={() => fetchMissing.mutate(unknown.slice(0, 60))}>
              {fetchMissing.isPending ? 'Fetching, ~1 s per version…' : `Fetch ${Math.min(60, unknown.length)} unknown versions from Snyk`}
            </Button>
          )}
        </div>
      </header>

      <ul className={styles.legend} aria-label="Legend">
        {SEGS.map((s) => (
          <li key={s.key}>
            <span className={styles.swatch} style={{ background: s.color }} /> {s.label}
          </li>
        ))}
        {withTransitive && (
          <li>
            <span className={clsx(styles.swatch, styles.hatchSwatch)} /> Brought in by its dependencies
          </li>
        )}
        <li>
          <span className={styles.unknownSwatch} /> Not known yet
        </li>
        <li>
          <span className={styles.star}>★</span> Snyk recommends
        </li>
      </ul>

      <div className={styles.scroller} ref={ref}>
        <svg width={svgW} height={HEIGHT} role="img" aria-label="Vulnerabilities per version" onMouseLeave={() => setHover(null)}>
          <defs>
            <pattern id="landscape-hatch" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
              <rect width="6" height="6" fill="var(--surface-2)" />
              <line x1="0" y1="0" x2="0" y2="6" stroke="var(--ink-3)" strokeWidth="2" />
            </pattern>
          </defs>
          <g transform={`translate(${M.left},${M.top})`}>
            {ticks.map((t) => (
              <g key={t}>
                <line x1={0} x2={innerW} y1={y(t)} y2={y(t)} className={styles.grid} />
                <text x={-8} y={y(t)} dy="0.32em" textAnchor="end" className={styles.axis}>
                  {t}
                </text>
              </g>
            ))}
            {majors.slice(1).map((m) => (
              <line key={m.from} x1={m.from * band} x2={m.from * band} y1={0} y2={innerH + 70} className={styles.majorLine} />
            ))}
            {shown.map((p, i) => {
              const cx = i * band + band / 2;
              const x0 = cx - barW / 2;
              const isSel = selected.includes(p.version);
              const isHover = hover === i;
              const unknown = p.own.source === 'UNKNOWN';
              let acc = 0;
              const segs: { v: number; fill: string }[] = SEGS.map((s) => ({ v: p.own[s.key], fill: s.color }));
              if (withTransitive) segs.push({ v: p.transitiveTotal.total, fill: 'url(#landscape-hatch)' });
              const nonZero = segs.filter((s) => s.v > 0);
              return (
                <g key={p.version} className={styles.col} onMouseEnter={() => setHover(i)} onClick={() => onToggle(p.version)}>
                  <rect x={i * band} y={0} width={band} height={innerH + 60} className={clsx(styles.hit, isHover && styles.hitOn)} />
                  {unknown && <rect x={x0} y={innerH - 14} width={barW} height={14} rx={3} className={styles.unknownBar} />}
                  {nonZero.map((s, k) => {
                    const yTop = y(acc + s.v);
                    const hgt = y(acc) - yTop;
                    acc += s.v;
                    const gap = k > 0 ? 2 : 0; // 2px surface gap between stacked segments
                    const top = k === nonZero.length - 1;
                    return top ? (
                      <path key={k} d={topPath(x0, yTop, barW, Math.max(0, hgt - gap))} fill={s.fill} />
                    ) : (
                      <rect key={k} x={x0} y={yTop} width={barW} height={Math.max(0, hgt - gap)} fill={s.fill} />
                    );
                  })}
                  {!unknown && totalOf(p) === 0 && <rect x={x0} y={innerH - 3} width={barW} height={3} rx={1.5} className={styles.zeroBar} />}
                  {isSel && <rect x={x0 - 3} y={y(totalOf(p)) - 3} width={barW + 6} height={innerH - y(totalOf(p)) + 3} rx={5} className={styles.selRing} />}
                  {p.version === best && (
                    <text x={cx} y={y(totalOf(p)) - 8} textAnchor="middle" className={styles.bestTxt}>
                      lowest
                    </text>
                  )}
                  <text
                    x={cx}
                    y={innerH + 14}
                    textAnchor={rotate ? 'end' : 'middle'}
                    transform={rotate ? `rotate(-50 ${cx} ${innerH + 14})` : undefined}
                    className={clsx(styles.vlabel, (isSel || isHover) && styles.vlabelOn)}
                  >
                    {p.version}
                  </text>
                  {p.recommendedFor > 0 && (
                    <text x={cx} y={innerH + (rotate ? 62 : 32)} textAnchor="middle" className={styles.star}>
                      ★{p.recommendedFor}
                    </text>
                  )}
                </g>
              );
            })}
            <line x1={0} x2={innerW} y1={innerH} y2={innerH} className={styles.baseline} />
            {majors.map((m) => (
              <text key={m.from} x={((m.from + m.to + 1) / 2) * band} y={innerH + 84} textAnchor="middle" className={styles.major}>
                {m.label}.x
              </text>
            ))}
          </g>
        </svg>
        {h && (
          <div className={styles.tooltip} style={{ left: Math.min(svgW - 230, Math.max(0, M.left + hover! * band + band / 2 + 12)), top: 40 }}>
            <b>{h.version}</b>
            {h.own.source === 'UNKNOWN' ? (
              <div className={styles.trow}>Own vulnerabilities not known - fetch from Snyk in the table below.</div>
            ) : (
              SEGS.map((s) => (
                <div key={s.key} className={styles.trow}>
                  <span className={styles.swatch} style={{ background: s.color }} /> {s.label} <span className={styles.tval}>{h.own[s.key]}</span>
                </div>
              ))
            )}
            <div className={styles.trow}>
              <span className={clsx(styles.swatch, styles.hatchSwatch)} /> Brought in ({h.vulnerableTransitive} jars) <span className={styles.tval}>{h.transitiveTotal.total}</span>
            </div>
            {h.unknownTransitive > 0 && <div className={styles.tnote}>{h.unknownTransitive} brought-in jars not known yet</div>}
            <div className={styles.tnote}>
              {h.repositories > 0 ? `Runs in ${h.repositories} repositories` : 'No repository runs it yet'}
              {h.recommendedFor > 0 ? ` · Snyk recommends it in ${h.recommendedFor}` : ''}
            </div>
            <div className={styles.tnote}>{selected.includes(h.version) ? 'Click to remove from the comparison' : 'Click to compare'}</div>
          </div>
        )}
      </div>

      <details className={styles.tableView}>
        <summary>Table view</summary>
        <table>
          <thead>
            <tr>
              <th>Version</th>
              <th>Critical</th>
              <th>High</th>
              <th>Medium</th>
              <th>Low</th>
              <th>Brought in</th>
              <th>Repositories</th>
              <th>Snyk recommends</th>
            </tr>
          </thead>
          <tbody>
            {shown.map((p) => (
              <tr key={p.version}>
                <td>{p.version}</td>
                {p.own.source === 'UNKNOWN' ? (
                  <td colSpan={4}>not known</td>
                ) : (
                  SEGS.map((s) => <td key={s.key}>{p.own[s.key]}</td>)
                )}
                <td>{p.transitiveTotal.total}</td>
                <td>{p.repositories}</td>
                <td>{p.recommendedFor || ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </details>
    </section>
  );
}
