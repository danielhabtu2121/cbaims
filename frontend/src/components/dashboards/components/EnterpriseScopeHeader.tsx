import React from 'react';
import { RefreshCw, Calendar, Clock, Database, MapPin, ShieldCheck } from 'lucide-react';
import { formatRoleLabel } from '../../../utils/formatters';

interface EnterpriseScopeHeaderProps {
  scopeLevel: string;
  displayScope: string;
  authorizedRole: string;
  asOfDate?: string;
  lastRefresh?: string;
  cbsSyncStatus?: string;
  cbsLastSyncedAt?: string;
  cbsFreshnessMessage?: string;
  authorizedBranchesCount?: number;
  scopedBranchesCount?: number;
  totalBranchesCount?: number;
  scopeBoundaryDescription?: string;
  onRefresh?: () => void;
  isLoading?: boolean;
}

export const EnterpriseScopeHeader: React.FC<EnterpriseScopeHeaderProps> = ({
  scopeLevel,
  displayScope,
  authorizedRole,
  asOfDate,
  lastRefresh,
  cbsSyncStatus,
  cbsLastSyncedAt,
  cbsFreshnessMessage,
  authorizedBranchesCount,
  scopedBranchesCount,
  totalBranchesCount,
  scopeBoundaryDescription,
  onRefresh,
  isLoading = false,
}) => {
  const hasSuccessfulCbsSync =
    !!cbsLastSyncedAt &&
    cbsSyncStatus?.toLowerCase() !== 'not available' &&
    cbsSyncStatus?.toLowerCase() !== 'failed';

  const friendlyLevel = (scopeLevel || 'BANK_WIDE').replace(/_/g, ' ');

  return (
    <div className="relative overflow-hidden rounded-2xl bg-gradient-to-br from-[#00205B] via-[#0B2E6F] to-[#123D8B] text-white shadow-md border border-[#001845] border-b-[3px] border-b-[#D48806]">
      {/* Subtle ambient highlight */}
      <div
        className="pointer-events-none absolute -top-24 -right-24 w-80 h-80 rounded-full opacity-20"
        style={{ background: 'radial-gradient(circle, #D48806 0%, transparent 70%)' }}
      />
      <div
        className="pointer-events-none absolute -bottom-20 left-1/3 w-96 h-48 rounded-full opacity-10"
        style={{ background: 'radial-gradient(circle, #60A5FA 0%, transparent 70%)' }}
      />

      <div className="relative z-10 px-5 sm:px-6 py-5 flex flex-col lg:flex-row lg:items-center justify-between gap-4">
        {/* Left: Scope title & authorization hierarchy */}
        <div className="space-y-2 min-w-0">
          <div className="flex items-center gap-2 flex-wrap">
            <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[10px] font-extrabold uppercase tracking-wider bg-[#D48806] text-white shadow-xs">
              <ShieldCheck className="w-3 h-3" />
              {friendlyLevel}
            </span>
            <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-[10px] font-bold bg-white/12 text-blue-100 border border-white/15 backdrop-blur-xs">
              {formatRoleLabel(authorizedRole || 'EXEC')}
            </span>
            <span className="inline-flex items-center gap-1 text-[11px] font-medium text-blue-100/80">
              <MapPin className="w-3 h-3 text-[#FBBF24]" />
              Dashen Bank • Collateral &amp; Insurance Control Center
            </span>
          </div>

          <h2 className="text-xl sm:text-2xl font-extrabold tracking-tight text-white truncate">
            {displayScope || 'Bank-Wide Overview'}
          </h2>

          <p className="text-xs text-blue-100/85 font-medium max-w-3xl">
            {scopeBoundaryDescription ||
              (scopedBranchesCount !== undefined
                ? `Authorized boundary: ${scopedBranchesCount} scoped ${scopedBranchesCount === 1 ? 'branch' : 'branches'}${
                    authorizedBranchesCount ? ` of ${authorizedBranchesCount} permitted` : ''
                  }${totalBranchesCount ? ` (${totalBranchesCount} bank-wide branches)` : ''}`
                : 'Real-time portfolio exposure, collateral protection, and insurance compliance intelligence.')}
          </p>
        </div>

        {/* Right: Telemetry pills + Refresh button */}
        <div className="flex items-center gap-2 flex-wrap self-start lg:self-auto text-[11px]">
          <div
            className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border font-semibold backdrop-blur-xs transition-all ${
              hasSuccessfulCbsSync
                ? 'bg-emerald-500/20 text-emerald-100 border-emerald-400/35'
                : 'bg-amber-400/20 text-amber-100 border-amber-300/35'
            }`}
            title={
              cbsFreshnessMessage ||
              (hasSuccessfulCbsSync
                ? `CBS Last Successful Sync: ${cbsLastSyncedAt}`
                : 'No successful CBS synchronization recorded')
            }
          >
            <Database className="w-3.5 h-3.5 shrink-0" />
            <span
              className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                hasSuccessfulCbsSync ? 'bg-emerald-400 animate-pulse' : 'bg-amber-300'
              }`}
            />
            <span className="truncate max-w-[210px]">
              {hasSuccessfulCbsSync ? `CBS: ${cbsLastSyncedAt}` : cbsFreshnessMessage || 'CBS: Not synced'}
            </span>
          </div>

          <div className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-white/10 border border-white/15 text-blue-50 backdrop-blur-xs">
            <Calendar className="w-3.5 h-3.5 text-blue-200 shrink-0" />
            <span>
              As of <strong className="font-bold text-white">{asOfDate || new Date().toISOString().split('T')[0]}</strong>
            </span>
          </div>

          <div className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-white/10 border border-white/15 text-blue-50 backdrop-blur-xs">
            <Clock className="w-3.5 h-3.5 text-blue-200 shrink-0" />
            <strong className="font-bold text-white tabular-nums">
              {lastRefresh || new Date().toLocaleTimeString()}
            </strong>
          </div>

          {onRefresh && (
            <button
              onClick={onRefresh}
              disabled={isLoading}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-white text-[#00205B] hover:bg-blue-50 font-bold text-xs shadow-sm transition-all cursor-pointer disabled:opacity-60"
              title="Refresh Scope Telemetry"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              <span className="hidden sm:inline">Refresh</span>
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
