/**
 * Which optional changes to take: 0/1 knapsack by dynamic programming over integer risk points, solved for every
 * risk budget at once, which yields the Pareto frontier (most vulnerability reduction for each amount of risk).
 *
 *   best[b] = max over items of best[b - risk(i)] + value(i)      (each item at most once)
 *
 * Value is severity-weighted vulnerabilities fixed (critical 10, high 5, medium 2, low 1). Risk points come from the
 * evidence: proven 0, low 0, check 3, unknown 4, breaks 12 - so a known break is taken only when nothing else gives
 * the value. Changes that depend on another change are taken only together with it (the dependent's risk and value
 * are added to its prerequisite as one bundle).
 */

export interface Choice {
  id: string;
  value: number;
  risk: number;
  /** id of a change this one needs first, if optional itself */
  needs?: string | null;
}

export interface FrontierPoint {
  risk: number;
  value: number;
  ids: string[];
}

export const RISK_POINTS = { proven: 0, low: 0, check: 3, unknown: 4, breaks: 12 } as const;

/** Pareto-optimal selections, cheapest first; each point removes strictly more than the one before. */
export function frontier(items: Choice[]): FrontierPoint[] {
  // Bundle dependants into their prerequisite (one level is what the planner produces).
  const byId = new Map(items.map((i) => [i.id, i]));
  const roots = items.filter((i) => !i.needs || !byId.has(i.needs));
  const bundles = roots.map((r) => {
    const kids = items.filter((i) => i.needs === r.id);
    return {
      // Take the root alone, or the root with all of its dependants.
      options: [
        { ids: [r.id], value: r.value, risk: r.risk },
        ...(kids.length
          ? [{ ids: [r.id, ...kids.map((k) => k.id)], value: r.value + kids.reduce((s, k) => s + k.value, 0), risk: r.risk + kids.reduce((s, k) => s + k.risk, 0) }]
          : []),
      ],
    };
  });
  const maxRisk = bundles.reduce((s, b) => s + Math.max(...b.options.map((o) => o.risk)), 0);
  // dp[b] = best (value, ids) using total risk <= b; grouped knapsack (pick at most one option per bundle).
  let dp: { value: number; ids: string[] }[] = Array.from({ length: maxRisk + 1 }, () => ({ value: 0, ids: [] }));
  for (const b of bundles) {
    const next = dp.map((x) => ({ ...x }));
    for (let cap = 0; cap <= maxRisk; cap++) {
      for (const o of b.options) {
        if (o.risk > cap) continue;
        const cand = dp[cap - o.risk]!.value + o.value;
        if (cand > next[cap]!.value) next[cap] = { value: cand, ids: [...dp[cap - o.risk]!.ids, ...o.ids] };
      }
    }
    dp = next;
  }
  const out: FrontierPoint[] = [];
  dp.forEach((p, risk) => {
    if (!out.length || p.value > out[out.length - 1]!.value) out.push({ risk, value: p.value, ids: p.ids });
  });
  return out;
}

/** The knee of the frontier: the point after which each extra risk point buys the least (max distance to the chord). */
export function knee(points: FrontierPoint[]): FrontierPoint | undefined {
  if (points.length <= 2) return points[points.length - 1];
  const a = points[0]!;
  const z = points[points.length - 1]!;
  const dx = z.risk - a.risk || 1;
  const dy = z.value - a.value || 1;
  let best = a;
  let bestD = -1;
  for (const p of points) {
    const d = Math.abs(dy * (p.risk - a.risk) - dx * (p.value - a.value)) / Math.hypot(dx, dy);
    if (d > bestD) {
      bestD = d;
      best = p;
    }
  }
  return best;
}
