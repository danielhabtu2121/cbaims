const NON_APPROVED_STATUSES = new Set([
  'draft',
  'pending approval',
  'pending exception approval',
  'rejected',
  'returned',
  'cancelled',
]);

/**
 * Returns true for records that are not saved drafts (i.e. submitted for
 * approval or exception, active/approved, rejected, returned, or cancelled).
 */
export function isNonDraftRecord(record?: { status?: string } | null): boolean {
  if (!record) return false;
  const status = String(record.status || '').trim().toLowerCase();
  return status !== 'draft';
}

/**
 * Returns true only for records that have completed workflow authorization
 * and are not currently in draft, pending, rejected, returned, or cancelled states.
 */
export function isApprovedRecord(record?: { status?: string; authStat?: string } | null): boolean {
  if (!record) return false;
  const auth = String(record.authStat || '').trim().toUpperCase();
  if (auth !== 'A') return false;
  const status = String(record.status || '').trim().toLowerCase();
  return !NON_APPROVED_STATUSES.has(status);
}

