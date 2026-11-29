import { useMemo, useState } from 'react';
import type { TrendPoint } from '@/api/types';
import { useElementWidth } from '@/hooks/useElementWidth';
import { formatNumber } from '@/lib/format';
import { SEVERITIES, severityColor, severityKey, severityLabel } from '@/lib/severity';
import styles from './SeverityTrendChart.module.css';

const HEIGHT = 250;
const M = { top: 16, right: 108, bottom: 28, left: 48 };

function niceMax(v: number) {
  if (v <= 5) return 5;
  const p = 10 ** Math.floor(Math.log10(v));
  return Math.ceil(v / p) * p;
}

/**
 * Open issues per severity over scan days. One shared y-axis, 2px lines, direct end labels plus a legend,
 * crosshair + tooltip on hover. With a single scan day it shows dots; the curve grows as reports are uploaded.
 */
export function SeverityTrendChart({ points }: { points: TrendPoint[] }) {
  const [ref, width] = useElementWidth<HTMLDivElement>();
  const [hover, setHover] = useState<number | null>(null);
  const innerW = Math.max(120, width - M.left - M.right);
  const innerH = HEIGHT - M.top - M.bottom;

  const max = useMemo(
    () => niceMax(Math.max(1, ...points.flatMap((p) => SEVERITIES.map((s) => p.open[severityKey[s]])))),
    [points],
  );
  const x = (i: number) => (points.length <= 1 ? innerW / 2 : (i / (points.length - 1)) * innerW);
  const y = (v: number) => innerH - (v / max) * innerH;
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => Math.round(max * t));
  const hovered = hover !== null ? points[hover] : undefined;

  // End-label y positions, nudged apart so close values never overprint each other.
  const labelY = useMemo(() => {
    const last = points[points.length - 1];
    const out: Record<string, number> = {};
    if (!last) return out;
    const sorted = SEVERITIES.map((s) => ({ s, y: innerH - (last.open[severityKey[s]] / max) * innerH })).sort((a, b) => a.y - b.y);
    let prev = -Infinity;
    for (const item of sorted) {
      const yPos = Math.max(item.y, prev + 13);
      out[item.s] = yPos;
      prev = yPos;
    }
    return out;
  }, [points, innerH, max]);

  const onMove = (e: React.MouseEvent<SVGRectElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const px = e.clientX - rect.left;
    const i = points.length <= 1 ? 0 : Math.round((px / innerW) * (points.length - 1));
    setHover(Math.max(0, Math.min(points.length - 1, i)));
  };

  return (
    <div className={styles.wrap} ref={ref}>
      <ul className={styles.legend} aria-label="Legend">
        {SEVERITIES.map((s) => (
          <li key={s}>
            <span className={styles.swatch} style={{ background: severityColor[s] }} />
            {severityLabel[s]}
          </li>
        ))}
      </ul>
      <svg width={width} height={HEIGHT} role="img" aria-label="Open issues by severity over time">
        <g transform={`translate(${M.left},${M.top})`}>
          {ticks.map((t) => (
            <g key={t}>
              <line x1={0} x2={innerW} y1={y(t)} y2={y(t)} className={styles.grid} />
              <text x={-10} y={y(t)} dy="0.32em" textAnchor="end" className={styles.axis}>
                {formatNumber(t)}
              </text>
            </g>
          ))}
          {points.map((p, i) =>
            points.length <= 8 || i % Math.ceil(points.length / 8) === 0 ? (
              <text key={p.day} x={x(i)} y={innerH + 20} textAnchor="middle" className={styles.axis}>
                {new Date(p.day).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' })}
              </text>
            ) : null,
          )}
          {SEVERITIES.map((s) => {
            const k = severityKey[s];
            const d = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(i)},${y(p.open[k])}`).join(' ');
            const last = points[points.length - 1];
            return (
              <g key={s}>
                {points.length > 1 && <path d={d} fill="none" stroke={severityColor[s]} strokeWidth={2} strokeLinejoin="round" />}
                {points.length <= 1 &&
                  points.map((p, i) => (
                    <circle key={i} cx={x(i)} cy={y(p.open[k])} r={5} fill={severityColor[s]} stroke="var(--surface)" strokeWidth={2} />
                  ))}
                {last && (
                  <text x={x(points.length - 1) + 10} y={labelY[s] ?? y(last.open[k])} dy="0.32em" className={styles.endLabel}>
                    {severityLabel[s]} {formatNumber(last.open[k])}
                  </text>
                )}
              </g>
            );
          })}
          {hovered && hover !== null && (
            <g>
              <line x1={x(hover)} x2={x(hover)} y1={0} y2={innerH} className={styles.crosshair} />
              {SEVERITIES.map((s) => (
                <circle key={s} cx={x(hover)} cy={y(hovered.open[severityKey[s]])} r={4.5} fill={severityColor[s]} stroke="var(--surface)" strokeWidth={2} />
              ))}
            </g>
          )}
          <rect width={innerW} height={innerH} fill="transparent" onMouseMove={onMove} onMouseLeave={() => setHover(null)} />
        </g>
      </svg>
      {hovered && hover !== null && (
        <div className={styles.tooltip} style={{ left: Math.min(width - 190, M.left + x(hover) + 14), top: M.top + 30 }}>
          <strong>{new Date(hovered.day).toLocaleDateString('en-GB', { dateStyle: 'medium' })}</strong>
          {SEVERITIES.map((s) => (
            <div key={s} className={styles.row}>
              <span className={styles.swatch} style={{ background: severityColor[s] }} />
              <span>{severityLabel[s]}</span>
              <span className={styles.value}>{formatNumber(hovered.open[severityKey[s]])}</span>
            </div>
          ))}
          <div className={styles.row}>
            <span />
            <span>Resolved that day</span>
            <span className={styles.value}>{formatNumber(hovered.resolvedThatDay)}</span>
          </div>
        </div>
      )}
    </div>
  );
}
