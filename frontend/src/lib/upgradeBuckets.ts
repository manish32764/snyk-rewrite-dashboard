import type { UpgradePlanRow } from '@/api/types';

/** The user's four possible next steps for an upgrade. */
export type Bucket = 'safe' | 'review' | 'breaking' | 'pending';
export type BucketFilter = Bucket | 'all';

export function bucketOf(row: UpgradePlanRow): Bucket {
  switch (row.verdict) {
    case 'COMPATIBLE':
      return 'safe';
    case 'REVIEW':
      return 'review';
    case 'BREAKING':
      return 'breaking';
    default:
      return 'pending';
  }
}

export function countBuckets(rows: UpgradePlanRow[]): Record<Bucket, number> {
  const counts: Record<Bucket, number> = { safe: 0, review: 0, breaking: 0, pending: 0 };
  rows.forEach((r) => counts[bucketOf(r)]++);
  return counts;
}
