/**
 * Display-only ETB formatting. Numeric values remain plain numbers in state,
 * payloads and persistence; this helper never changes the stored value.
 */
export function formatEtb(value?: number | string | null): string {
  return `ETB ${formatEtbNumber(value)}`;
}

export function formatCompactEtb(value?: number | string | null): string {
  const numeric = typeof value === 'number'
    ? value
    : Number(String(value ?? '').replace(/,/g, '').trim());
  if (!Number.isFinite(numeric)) return 'ETB 0';
  const abs = Math.abs(numeric);
  const sign = numeric < 0 ? '-' : '';
  if (abs >= 1e9) {
    return `${sign}ETB ${(abs / 1e9).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}B`;
  }
  if (abs >= 1e6) {
    return `${sign}ETB ${(abs / 1e6).toLocaleString('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}M`;
  }
  if (abs >= 1e3) {
    return `${sign}ETB ${(abs / 1e3).toLocaleString('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}K`;
  }
  return `${sign}ETB ${abs.toLocaleString('en-US', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`;
}

export function formatEtbNumber(value?: number | string | null): string {
  const numeric = typeof value === 'number'
    ? value
    : Number(String(value ?? '').replace(/,/g, '').trim());
  if (!Number.isFinite(numeric)) return '0.00';
  return numeric.toLocaleString('en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
}

/** Parses a formatted ETB display value back into a number for storage/API use. */
export function parseEtb(value?: number | string | null): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : 0;
  const numeric = Number(String(value ?? '').replace(/,/g, '').trim());
  return Number.isFinite(numeric) ? numeric : 0;
}
