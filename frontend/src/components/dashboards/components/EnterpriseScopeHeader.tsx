import React from 'react';
import { RefreshCw, Calendar, Clock, Database, LayoutDashboard } from 'lucide-react';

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
    <div className="bg-white rounded-xl border border-slate-200/90 shadow-xs overflow-hidden">
      <div className="px-5 py-4 flex flex-col lg:flex-row lg:items-center justify-between gap-4">
        {/* Left: Obsidian icon badge + breadcrumb kicker + title matching Admin Console */}
        <div className="flex items-start gap-3.5 min-w-0">
          <div className="w-10 h-10 rounded-xl bg-[#0B1220] text-[#D48806] flex items-center justify-center shrink-0 shadow-xs">
            <LayoutDashboard className="w-5 h-5" />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-slate-500 flex-wrap">
              <span>Dashboard</span>
              <span className="text-slate-300">/</span>
              <span className="text-[#00205B]">{friendlyLevel}</span>
              <span className="text-slate-300">•</span>
              <span className="text-slate-600">{authorizedRole || 'Executive'}</span>
            </div>
            <h1 className="text-lg font-extrabold text-slate-900 tracking-tight truncate mt-0.5">
              {displayScope || 'Bank-Wide Overview'}
            </h1>
            <p className="text-xs text-slate-500 mt-0.5 truncate">
              {scopeBoundaryDescription ||
                (scopedBranchesCount !== undefined
                  ? `${scopedBranchesCount} ${scopedBranchesCount === 1 ? 'branch' : 'branches'}${
                      authorizedBranchesCount ? ` of ${authorizedBranchesCount}` : ''
                    }${totalBranchesCount ? ` (${totalBranchesCount} total)` : ''}`
                  : 'Portfolio exposure, collateral protection, and insurance compliance.')}
            </p>
          </div>
        </div>

        {/* Right: Clean slate telemetry pills + Refresh matching Admin Console */}
        <div className="flex items-center gap-2 flex-wrap self-start lg:self-auto text-[11px] shrink-0">
          <div
            className={`inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg border font-semibold ${
              hasSuccessfulCbsSync
                ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
                : 'bg-amber-50 text-amber-800 border-amber-200'
            }`}
            title={
              cbsFreshnessMessage ||
              (hasSuccessfulCbsSync ? `CBS Sync: ${cbsLastSyncedAt}` : 'No CBS sync recorded')
            }
          >
            <Database className="w-3.5 h-3.5 shrink-0" />
            <span
              className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                hasSuccessfulCbsSync ? 'bg-emerald-500' : 'bg-amber-500'
              }`}
            />
            <span className="truncate max-w-[190px]">
              {hasSuccessfulCbsSync ? `CBS: ${cbsLastSyncedAt}` : 'CBS: Not synced'}
            </span>
          </div>

          <div className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-50 border border-slate-200 text-slate-600">
            <Calendar className="w-3.5 h-3.5 text-slate-400 shrink-0" />
            <span className="font-semibold text-slate-800 tabular-nums">
              {asOfDate || new Date().toISOString().split('T')[0]}
            </span>
          </div>

          <div className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-slate-50 border border-slate-200 text-slate-600">
            <Clock className="w-3.5 h-3.5 text-slate-400 shrink-0" />
            <span className="font-semibold text-slate-800 tabular-nums">
              {lastRefresh || new Date().toLocaleTimeString()}
            </span>
          </div>

          {onRefresh && (
            <button
              onClick={onRefresh}
              disabled={isLoading}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-[#0B1220] hover:bg-slate-800 text-white font-semibold text-xs shadow-xs transition-colors cursor-pointer disabled:opacity-60"
              title="Refresh dashboard"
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
