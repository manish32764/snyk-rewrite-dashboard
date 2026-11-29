import type { SeverityCounts, SolutionMember, UpgradeImpact } from '@/api/types';

const ZERO: SeverityCounts = { critical: 0, high: 0, medium: 0, low: 0 };

export const impactKey = (packageName: string, from: string, to: string) => `${packageName}|${from}|${to}`;

export type ImpactIndex = Map<string, UpgradeImpact>;

export function indexImpacts(list: UpgradeImpact[] | undefined): ImpactIndex {
  const m: ImpactIndex = new Map();
  list?.forEach((i) => m.set(impactKey(i.packageName, i.fromVersion, i.toVersion), i));
  return m;
}

export const memberImpact = (m: SolutionMember, index: ImpactIndex) =>
  m.toVersion ? index.get(impactKey(m.packageName, m.fromVersion, m.toVersion)) : undefined;

const add = (a: SeverityCounts, b: SeverityCounts): SeverityCounts => ({
  critical: a.critical + b.critical,
  high: a.high + b.high,
  medium: a.medium + b.medium,
  low: a.low + b.low,
});

export const total = (c: SeverityCounts) => c.critical + c.high + c.medium + c.low;

/** Known vulnerabilities of the jars a change touches, before and after it (jars with a known target only). */
export interface NetImpact {
  before: SeverityCounts;
  after: SeverityCounts;
  /** Positive = fewer vulnerabilities after the change. */
  net: number;
  measured: number;
  jars: number;
}

export function netImpact(members: SolutionMember[], index: ImpactIndex): NetImpact {
  let before = ZERO;
  let after = ZERO;
  let measured = 0;
  members.forEach((m) => {
    const i = memberImpact(m, index);
    if (i?.current && i.target) {
      before = add(before, i.current);
      after = add(after, i.target);
      measured++;
    }
  });
  return { before, after, net: total(before) - total(after), measured, jars: members.length };
}

export function sumNet(list: NetImpact[]): NetImpact {
  return list.reduce(
    (a, b) => ({
      before: add(a.before, b.before),
      after: add(a.after, b.after),
      net: a.net + b.net,
      measured: a.measured + b.measured,
      jars: a.jars + b.jars,
    }),
    { before: ZERO, after: ZERO, net: 0, measured: 0, jars: 0 },
  );
}
