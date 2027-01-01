import React from 'react';
import { formatStatusLabel } from '../../utils/formatters';

export type StatusVariant =
  | 'success'
  | 'warning'
  | 'danger'
  | 'info'
  | 'neutral';

interface StatusChipProps {
  label: string;
  variant?: StatusVariant;
  size?: 'sm' | 'md';
}

/**
 * Soft-tint status pill with a small color dot.
 * Negative/inactive/warning labels are always checked before positive substrings
 * so labels like "Inactive", "Unverified", "Uninsured", and "Partially Insured"
 * never mis-classify as green. Exception severities (Critical/High/Medium/Low)
 * also map to distinct visual tones.
 */
export const StatusChip: React.FC<StatusChipProps> = ({ label, variant, size = 'sm' }) => {
  let resolvedVariant: StatusVariant = variant || 'neutral';

  if (!variant) {
    const l = (label || '').trim().toLowerCase();

    // Exact short status codes & exception severities first
    if (l === 'o' || l === 'a') resolvedVariant = 'success';
    else if (l === 'u') resolvedVariant = 'warning';
    else if (l === 'r') resolvedVariant = 'danger';
    else if (l === 'critical' || l === 'high') resolvedVariant = 'danger';
    else if (l === 'medium') resolvedVariant = 'warning';
    else if (l === 'low') resolvedVariant = 'info';
    // Inactive / closed / retired states (must precede 'active')
    else if (
      l.includes('inactive') ||
      l.includes('disabled') ||
      l.includes('archived') ||
      l.includes('closed') ||
      l.includes('released') ||
      l.includes('cancelled') ||
      l.includes('canceled') ||
      l === 'recommended'
    ) resolvedVariant = 'neutral';
    // Hard failure / danger states (must precede 'insured' / 'approved' / 'verified')
    else if (
      l.includes('uninsured') ||
      l.includes('expired') ||
      l.includes('rejected') ||
      l.includes('disapproved') ||
      l.includes('failed') ||
      l.includes('default') ||
      l.includes('blocked') ||
      l.includes('overdue') ||
      l.includes('non-compliant') ||
      l.includes('error')
    ) resolvedVariant = 'danger';
    // Pending / partial / warning states (must precede 'insured' / 'verified' / 'active')
    else if (
      l.includes('unverified') ||
      l.includes('partially') ||
      l.includes('under-insured') ||
      l.includes('underinsured') ||
      l.includes('under ') ||
      l.includes('pending') ||
      l.includes('expiring') ||
      l.includes('draft') ||
      l.includes('returned') ||
      l.includes('stale') ||
      l.includes('warning')
    ) resolvedVariant = 'warning';
    // Informational / in-progress states
    else if (
      l.includes('info') ||
      l.includes('progress') ||
      l.includes('review') ||
      l === 'mandatory'
    ) resolvedVariant = 'info';
    // Positive / active / compliant states
    else if (
      l.includes('insured') ||
      l.includes('adequate') ||
      l.includes('active') ||
      l.includes('approved') ||
      l.includes('authorized') ||
      l.includes('verified') ||
      l.includes('synced') ||
      l.includes('fully') ||
      l.includes('valid') ||
      l.includes('open') ||
      l.includes('sent')
    ) resolvedVariant = 'success';
    else resolvedVariant = 'neutral';
  }

  const styles: Record<StatusVariant, { bg: string; color: string; border: string }> = {
    success: { bg: 'var(--success-bg)', color: 'var(--success)', border: 'var(--success-line)' },
    warning: { bg: 'var(--warning-bg)', color: 'var(--warning)', border: 'var(--warning-line)' },
    danger:  { bg: 'var(--danger-bg)',  color: 'var(--danger)',  border: 'var(--danger-line)' },
    info:    { bg: 'var(--info-bg)',    color: 'var(--info)',    border: 'var(--info-line)' },
    neutral: { bg: '#F1F4F8',           color: '#475467',        border: '#DDE3EA' },
  };

  const current = styles[resolvedVariant];

  return (
    <span
      className="stamp-chip"
      style={{
        backgroundColor: current.bg,
        color: current.color,
        borderColor: current.border,
        padding: size === 'sm' ? '2px 10px' : '4px 13px',
        fontSize: size === 'sm' ? '10.5px' : '11.5px',
      }}
    >
      <span className="stamp-chip-dot" style={{ backgroundColor: current.color }} />
      {formatStatusLabel(label)}
    </span>
  );
};
