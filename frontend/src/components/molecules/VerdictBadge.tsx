import { CircleCheck, CircleDashed, CircleX, Clock, ShieldQuestion, TriangleAlert } from 'lucide-react';
import type { AnalysisStatus, Verdict } from '@/api/types';
import { Spinner } from '../atoms/Spinner';
import { StatusChip } from './StatusChip';

/** Compatibility verdict for an upgrade, including the in-flight and not-yet-analysed states. */
export function VerdictBadge({ status, verdict }: { status: AnalysisStatus | null; verdict: Verdict | null }) {
  if (!status) {
    return <StatusChip tone="pending" icon={<CircleDashed size={14} />}>Not analysed</StatusChip>;
  }
  if (status === 'QUEUED') {
    return <StatusChip tone="neutral" icon={<Clock size={14} />}>Queued</StatusChip>;
  }
  if (status === 'RUNNING') {
    return <StatusChip tone="info" icon={<Spinner size={11} />}>Analysing</StatusChip>;
  }
  if (status === 'FAILED') {
    return <StatusChip tone="neutral" icon={<ShieldQuestion size={14} />}>Could not analyse</StatusChip>;
  }
  switch (verdict) {
    case 'COMPATIBLE':
      return <StatusChip tone="ok" icon={<CircleCheck size={14} />}>Compatible</StatusChip>;
    case 'REVIEW':
      return <StatusChip tone="warn" icon={<TriangleAlert size={14} />}>Needs review</StatusChip>;
    case 'BREAKING':
      return <StatusChip tone="bad" icon={<CircleX size={14} />}>Breaking</StatusChip>;
    default:
      return <StatusChip tone="neutral" icon={<ShieldQuestion size={14} />}>Unknown</StatusChip>;
  }
}
