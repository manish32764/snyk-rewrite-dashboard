import { useMemo, useState } from 'react';
import type { PlanView, SeverityCounts } from '@/api/types';
import { useElementWidth } from '@/hooks/useElementWidth';
import { formatNumber, formatPercent } from '@/lib/format';
import { SEVERITIES, severityColor, severityKey, severityLabel, totalOf } from '@/lib/severity';
import styles from './BurndownChart.module.css';

const HEIGHT = 260;
const M = { top: 28, right: 16, bottom: 30, left: 56 };

interface Column {
  label: string;
  remaining: SeverityCounts;
  risk: number;
}

/**
 * Projected open issues after each phase, stacked by severity (critical at the base, so it is the first band
 * to visibly shrink). Dashed markers show where half and four-fifths of the weighted risk are gone.
 */
export function BurndownChart({ plan }: { plan: PlanView }) {
  const [ref, width] = useElementWidth<HTMLDivElement>();
  const [hover, setHover] = useState<number | null>(null);

  const columns = useMemo<Column[]>(
    () => [
      { label: 'Now', remaining: plan.totals.openNow, risk: plan.totals.riskNow },
      ...plan.phases.map((p) => ({ label: `Phase ${p.number}`, remaining: p.remainingAfter, risk: p.remainingRiskAfter })),
    ],
    [plan],
  );
  const milestones = useMemo(() => {
    const now = plan.totals.riskNow || 1;
    const firstBelow = (share: number) => plan.phases.find((p) => p.remainingRiskAfter <= now * (1 - share))?.number;
    return [
      { share: 0.5, phase: firstBelow(0.5) },
      { share: 0.8, phase: firstBelow(0.8) },
    ].filter((m) => m.phase !== undefined) as { share: number; phase: number }[];
  }, [plan]);

  const innerW = Math.max(100, width - M.left - M.right);
  const innerH = HEIGHT - M.top - M.bottom;
  const max = Math.max(1, totalOf(plan.totals.openNow));
  const slot = innerW / columns.length;
  const gap = slot >= 6 ? 2 : 0;
  const barW = Math.max(1, slot - gap);
  const y = (v: number) => innerH - (v / max) * innerH;
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => Math.round(max * t));
  const order = [...SEVERITIES].reverse(); // LOW..CRITICAL from top; draw CRITICAL first at the base
  const hovered = hover !== null ? columns[hover] : undefined;

  return (
    <div className={styles.wrap} ref={ref}>
      <ul className={styles.legend}>
        {SEVERITIES.map((s) => (
          <li key={s}>
            <span className={styles.swatch} style={{ background: severityColor[s] }} />
            {severityLabel[s]}
          </li>
        ))}
        <li className={styles.legendNote}>Open issues remaining after each phase</li>
      </ul>
      <svg width={width} height={HEIGHT} role="img" aria-label="Projected burn-down of open issues by phase">
        <g transform={`translate(${M.left},${M.top})`}>
          {ticks.map((t) => (
            <g key={t}>
              <line x1={0} x2={innerW} y1={y(t)} y2={y(t)} className={styles.grid} />
              <text x={-8} y={y(t)} dy="0.32em" textAnchor="end" className={styles.axis}>
                {formatNumber(t)}
              </text>
            </g>
          ))}
          {columns.map((c, i) => {
            let base = innerH;
            return (
              <g key={c.label} opacity={hover === null || hover === i ? 1 : 0.55}>
                {order.slice().reverse().map((s) => {
                  const v = c.remaining[severityKey[s]];
                  const h = (v / max) * innerH;
                  base -= h;
                  return v > 0 ? <rect key={s} x={i * slot} y={base} width={barW} height={h} fill={severityColor[s]} /> : null;
                })}
              </g>
            );
          })}
          {milestones.map((m) => {
            const x = m.phase * slot + barW / 2;
            return (
              <g key={m.share}>
                <line x1={x} x2={x} y1={-14} y2={innerH} className={styles.milestone} />
                <text x={x + 4} y={-4} className={styles.milestoneLabel}>
                  {formatPercent(m.share)} of risk gone · phase {m.phase}
                </text>
              </g>
            );
          })}
          <text x={barW / 2} y={innerH + 18} textAnchor="middle" className={styles.axis}>
            Now
          </text>
          <text x={innerW} y={innerH + 18} textAnchor="end" className={styles.axis}>
            Phase {plan.phases.length}
          </text>
          <rect
            width={innerW}
            height={innerH}
            fill="transparent"
            onMouseMove={(e) => {
              const px = e.clientX - e.currentTarget.getBoundingClientRect().left;
              setHover(Math.max(0, Math.min(columns.length - 1, Math.floor(px / slot))));
            }}
            onMouseLeave={() => setHover(null)}
          />
        </g>
      </svg>
      {hovered && hover !== null && (
        <div className={styles.tooltip} style={{ left: Math.min(width - 210, M.left + hover * slot + 12) }}>
          <strong>{hovered.label === 'Now' ? 'Today' : `After ${hovered.label.toLowerCase()}`}</strong>
          {SEVERITIES.map((s) => (
            <div key={s} className={styles.row}>
              <span className={styles.swatch} style={{ background: severityColor[s] }} />
              <span>{severityLabel[s]}</span>
              <span className={styles.value}>{formatNumber(hovered.remaining[severityKey[s]])}</span>
            </div>
          ))}
          <div className={styles.row}>
            <span />
            <span>Weighted risk left</span>
            <span className={styles.value}>{formatPercent(hovered.risk / (plan.totals.riskNow || 1))}</span>
          </div>
        </div>
      )}
    </div>
  );
}
