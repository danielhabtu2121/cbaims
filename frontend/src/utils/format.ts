/**
 * Display-only currency and date/time formatting helpers.
 * Numeric values remain plain numbers in state, payloads and persistence;
 * these helpers never mutate stored values.
 */
export function formatEtb(value?: number | string | null): string {
  return `ETB ${formatEtbNumber(value)}`;
}

export function formatCurrency(value?: number | string | null, currency?: string | null): string {
  const code = currency && currency.trim() ? currency.trim().toUpperCase() : 'ETB';
  return `${code} ${formatEtbNumber(value)}`;
}

export function formatCompactEtb(value?: number | string | null): string {
  return formatCompactCurrency(value, 'ETB');
}

export function formatCompactCurrency(value?: number | string | null, currency?: string | null): string {
  const code = currency && currency.trim() ? currency.trim().toUpperCase() : 'ETB';
  const numeric = typeof value === 'number'
    ? value
    : Number(String(value ?? '').replace(/,/g, '').trim());
  if (!Number.isFinite(numeric)) return `${code} 0`;
  const abs = Math.abs(numeric);
  const sign = numeric < 0 ? '-' : '';
  if (abs >= 1e9) {
    return `${sign}${code} ${(abs / 1e9).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}B`;
  }
  if (abs >= 1e6) {
    return `${sign}${code} ${(abs / 1e6).toLocaleString('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}M`;
  }
  if (abs >= 1e3) {
    return `${sign}${code} ${(abs / 1e3).toLocaleString('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}K`;
  }
  return `${sign}${code} ${abs.toLocaleString('en-US', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`;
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

/** Formats ISO date/timestamp strings cleanly for tables (`YYYY-MM-DD`). */
export function formatDateDisplay(raw?: string | null): string {
  if (!raw || !String(raw).trim()) return '—';
  const s = String(raw).trim();
  const isoMatch = s.match(/^(\d{4}-\d{2}-\d{2})/);
  if (isoMatch) return isoMatch[1];
  return s;
}

/** Formats ISO timestamp strings cleanly (`YYYY-MM-DD HH:mm`). */
export function formatDateTimeDisplay(raw?: string | null): string {
  if (!raw || !String(raw).trim()) return '—';
  const s = String(raw).trim();
  const isoMatch = s.match(/^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})/);
  if (isoMatch) return `${isoMatch[1]} ${isoMatch[2]}`;
  return s;
}

/** Single source of truth for identifying CBS-originated master records across UI views. */
export function isCbsOriginated(record?: any): boolean {
  if (!record) return false;
  const src = String(record.source || '').trim().toUpperCase();
  const origin = String(record.originType || '').trim().toUpperCase();
  return (
    src === 'CBS_SIM' ||
    src === 'CBS_ORACLE' ||
    src === 'REAL_CBS' ||
    src === 'CBS' ||
    origin === 'CBS_IMPORTED' ||
    Boolean(record.cbsSyncStatus)
  );
}

export function getSourceDisplayLabel(record?: any): string {
  return isCbsOriginated(record) ? 'CBS-Synced' : 'Manual Entry';
}

/** Detects whether a collection shares one currency or mixes currencies. */
export function resolveAggregateCurrency(currencies: Array<string | null | undefined>): {
  currency: string;
  isMixed: boolean;
  currencies: string[];
} {
  const unique = Array.from(
    new Set(
      currencies
        .map((c) => (c && c.trim() ? c.trim().toUpperCase() : 'ETB'))
        .filter(Boolean)
    )
  );
  if (unique.length === 0) return { currency: 'ETB', isMixed: false, currencies: ['ETB'] };
  if (unique.length === 1) return { currency: unique[0], isMixed: false, currencies: unique };
  return { currency: unique[0], isMixed: true, currencies: unique };
}

export async function copyTextToClipboard(text: string): Promise<boolean> {
  if (!text) return false;
  try {
    if (navigator?.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // Fall back to execCommand below for non-HTTPS UAT hosts.
  }
  try {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.style.position = 'fixed';
    textarea.style.opacity = '0';
    document.body.appendChild(textarea);
    textarea.focus();
    textarea.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(textarea);
    return ok;
  } catch {
    return false;
  }
}
