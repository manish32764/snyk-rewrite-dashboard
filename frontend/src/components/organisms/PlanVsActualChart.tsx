import type { TrackedPhase, TrackedPlanSummary } from '@/api/types';
import { useElementWidth } from '@/hooks/useElementWidth';
import { formatNumber, formatPercent } from '@/lib/format';
import styles from './PlanVsActualChart.module.css';

const HEIGHT = 230;
const M = { top: 24, right: 150, bottom: 30, left: 56 };

/**
 * Planned weighted risk after each phase (stepped line) against today's actual weighted risk (dashed level with a
 * marker at the phase the team is in). Below the plan line at the marker = ahead; above = behind.
 */
export function PlanVsActualChart({ summary, phases }: { summary: TrackedPlanSummary; phases: TrackedPhase[] }) {
  const [ref, width] = useElementWidth<HTMLDivElement>();
  const innerW = Math.max(120, width - M.left - M.right);
  const innerH = HEIGHT - M.top - M.bottom;
  const max = Math.max(1, summary.baselineRisk, summary.riskNow);
  const n = phases.length;
  const x = (phase: number) => (phase / Math.max(1, n)) * innerW;
  const y = (risk: number) => innerH - (risk / max) * innerH;

  const points = [[0, summary.baselineRisk], ...phases.map((p) => [p.number, p.plannedRiskAfter])] as [number, number][];
  const stepped = points
    .map(([ph, r], i) => (i === 0 ? `M${x(ph)},${y(r)}` : `H${x(ph)} V${y(r)}`))
    .join(' ');
  const position = Math.max(0, Math.min(n, summary.currentPhase - 1));
  const ticks = [0, 0.5, 1].map((t) => Math.round(max * t));

  return (
    <div ref={ref} className={styles.wrap}>
      <ul className={styles.legend}>
        <li>
          <span className={styles.planKey} /> Planned risk after each phase
        </li>
        <li>
          <span className={styles.actualKey} /> Actual risk today
        </li>
      </ul>
      <svg width={width} height={HEIGHT} role="img" aria-label="Planned versus actual risk">
        <g transform={`translate(${M.left},${M.top})`}>
          {ticks.map((t) => (
            <g key={t}>
              <line x1={0} x2={innerW} y1={y(t)} y2={y(t)} className={styles.grid} />
              <text x={-8} y={y(t)} dy="0.32em" textAnchor="end" className={styles.axis}>
                {formatNumber(t)}
              </text>
            </g>
          ))}
          <path d={stepped} className={styles.plan} />
          <line x1={0} x2={innerW} y1={y(summary.riskNow)} y2={y(summary.riskNow)} className={styles.actual} />
          <circle cx={x(position)} cy={y(summary.riskNow)} r={6} className={styles.marker} />
          <text x={innerW + 10} y={y(summary.riskNow)} dy="0.32em" className={styles.label}>
            today: {formatPercent(summary.riskNow / Math.max(1, summary.baselineRisk))} of start
          </text>
          <text x={0} y={innerH + 20} className={styles.axis}>
            Start
          </text>
          <text x={innerW} y={innerH + 20} textAnchor="end" className={styles.axis}>
            Phase {n}
          </text>
        </g>
      </svg>
    </div>
  );
}
