import type { Severity, SeverityCounts } from '@/api/types';

export const SEVERITIES: readonly Severity[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'] as const;

export const severityKey: Record<Severity, keyof SeverityCounts> = {
  CRITICAL: 'critical',
  HIGH: 'high',
  MEDIUM: 'medium',
  LOW: 'low',
};

export const severityLabel: Record<Severity, string> = {
  CRITICAL: 'Critical',
  HIGH: 'High',
  MEDIUM: 'Medium',
  LOW: 'Low',
};

/** CSS custom property names; colour always ships with a text label. */
export const severityColor: Record<Severity, string> = {
  CRITICAL: 'var(--sev-critical)',
  HIGH: 'var(--sev-high)',
  MEDIUM: 'var(--sev-medium)',
  LOW: 'var(--sev-low)',
};

export const totalOf = (c: SeverityCounts) => c.critical + c.high + c.medium + c.low;

export const riskScore = (c: SeverityCounts) => c.critical * 10 + c.high * 5 + c.medium * 2 + c.low;
