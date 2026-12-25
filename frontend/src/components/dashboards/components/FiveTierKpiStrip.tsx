import { formatEtb, formatCompactEtb } from '../../../utils/format';
import React from 'react';
import {
  ShieldAlert,
  ShieldCheck,
  TrendingDown,
  AlertTriangle,
  FileWarning,
  FileCheck,
  Clock,
  HelpCircle,
  Building2,
  CreditCard,
  Users,
  Landmark,
  ArrowRight,
  Layers,
  Award,
  RotateCcw,
} from 'lucide-react';
import { DashboardSummary } from '../../../types';

interface FiveTierKpiStripProps {
  summary: DashboardSummary;
  onWhyClick?: (kpiKey: string, kpiTitle: string) => void;
  onActionDrillDown?: (filterType: string, filterValue: string, label: string) => void;
  className?: string;
}

interface MetricCardProps {
  label: string;
  value: string | number;
  sub: string;
  title?: string;
  accent?: 'navy' | 'emerald' | 'rose' | 'amber' | 'violet' | 'cyan';
  icon: React.ReactNode;
  whyKey?: string;
  whyTitle?: string;
  onWhyClick?: (kpiKey: string, kpiTitle: string) => void;
  onClick?: () => void;
  actionLabel?: string;
  progressPct?: number;
}

const ACCENT_MAP = {
  navy: {
    bar: 'bg-[#00205B]',
    iconBg: 'bg-[#00205B]/8 text-[#00205B]',
    value: 'text-[#00205B]',
    hover: 'hover:border-[#00205B]/40',
    action: 'text-[#00205B]',
  },
  emerald: {
    bar: 'bg-emerald-600',
    iconBg: 'bg-emerald-50 text-emerald-700',
    value: 'text-emerald-700',
    hover: 'hover:border-emerald-300',
    action: 'text-emerald-700',
  },
  rose: {
    bar: 'bg-rose-600',
    iconBg: 'bg-rose-50 text-rose-700',
    value: 'text-rose-700',
    hover: 'hover:border-rose-300',
    action: 'text-rose-700',
  },
  amber: {
    bar: 'bg-amber-500',
    iconBg: 'bg-amber-50 text-amber-700',
    value: 'text-amber-700',
    hover: 'hover:border-amber-300',
    action: 'text-amber-700',
  },
  violet: {
    bar: 'bg-violet-600',
    iconBg: 'bg-violet-50 text-violet-700',
    value: 'text-violet-900',
    hover: 'hover:border-violet-300',
    action: 'text-violet-700',
  },
  cyan: {
    bar: 'bg-cyan-600',
    iconBg: 'bg-cyan-50 text-cyan-700',
    value: 'text-slate-900',
    hover: 'hover:border-cyan-300',
    action: 'text-cyan-700',
  },
};

const MetricCard: React.FC<MetricCardProps> = ({
  label,
  value,
  sub,
  title,
  accent = 'navy',
  icon,
  whyKey,
  whyTitle,
  onWhyClick,
  onClick,
  actionLabel,
  progressPct,
}) => {
  const s = ACCENT_MAP[accent];
  return (
    <div
      onClick={onClick}
      className={`group relative overflow-hidden bg-white border border-slate-200/80 rounded-2xl p-4 shadow-[0_1px_3px_rgba(15,23,42,0.04)] transition-all duration-200 ${s.hover} ${
        onClick ? 'cursor-pointer hover:-translate-y-0.5 hover:shadow-md' : 'hover:shadow-sm'
      }`}
    >
      <div className={`absolute top-0 left-0 right-0 h-[3px] ${s.bar} opacity-85`} />
      <div className="flex items-start justify-between gap-2">
        <div className="flex items-center gap-2 min-w-0">
          <div className={`p-1.5 rounded-lg shrink-0 ${s.iconBg}`}>{icon}</div>
          <span className="text-[11px] font-bold text-slate-600 leading-tight truncate">{label}</span>
        </div>
        {onWhyClick && whyKey && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onWhyClick(whyKey, whyTitle || label);
            }}
            className="text-slate-300 hover:text-[#00205B] p-1 -mr-1 -mt-1 rounded-lg hover:bg-slate-100 transition-colors shrink-0"
            title="Explain this metric"
            aria-label={`Explain ${label}`}
          >
            <HelpCircle className="w-3.5 h-3.5" />
          </button>
        )}
      </div>

      <div
        className={`mt-3 text-xl sm:text-2xl font-extrabold tracking-tight tabular-nums truncate ${s.value}`}
        title={title}
      >
        {value}
      </div>

      {progressPct !== undefined && (
        <div className="mt-2 h-1.5 w-full bg-slate-100 rounded-full overflow-hidden">
          <div
            className={`h-full rounded-full transition-all duration-500 ${
              progressPct >= 90 ? 'bg-emerald-500' : progressPct >= 50 ? 'bg-amber-500' : 'bg-rose-500'
            }`}
            style={{ width: `${Math.min(100, Math.max(0, progressPct))}%` }}
          />
        </div>
      )}

      <div className="mt-1.5 flex items-center justify-between gap-2">
        <span className="text-[11px] text-slate-500 font-medium truncate" title={sub}>
          {sub}
        </span>
        {actionLabel && onClick && (
          <span className={`inline-flex items-center gap-0.5 text-[10px] font-bold shrink-0 ${s.action} group-hover:translate-x-0.5 transition-transform`}>
            {actionLabel}
            <ArrowRight className="w-3 h-3" />
          </span>
        )}
      </div>
    </div>
  );
};

export const FiveTierKpiStrip: React.FC<FiveTierKpiStripProps> = ({
  summary,
  onWhyClick,
  onActionDrillDown,
  className = '',
}) => {
  const formatCurrency = (val?: number) => formatCompactEtb(val);
  const coveragePct = Number((summary.insuranceComplianceRate ?? summary.insuranceCoveragePct ?? 0).toFixed(1));
  const concentrationPct = Number((summary.insurerConcentrationMaxPct ?? 0).toFixed(1));
  const totalCollaterals = summary.totalCollateralsCount ?? summary.activeCollateralsCount ?? 0;
  const expiring8to30 = Math.max(0, (summary.policiesExpiringWithin30Days ?? 0) - (summary.policiesDueWithin7DaysCount ?? 0));
  const collToLoanPct =
    summary.totalOutstandingExposure > 0
      ? `${((summary.totalCollateralMarketValue / summary.totalOutstandingExposure) * 100).toFixed(1)}%`
      : 'N/A';

  return (
    <div className={`space-y-5 ${className}`}>
      {/* EXECUTIVE HERO PULSE (Above the fold) */}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-3.5">
        <MetricCard
          label="Outstanding Exposure"
          value={formatCurrency(summary.totalOutstandingExposure)}
          title={formatEtb(summary.totalOutstandingExposure)}
          sub={`${(summary.totalFacilitiesCount ?? 0).toLocaleString()} active facilities • ${(summary.totalCustomersCount ?? 0).toLocaleString()} borrowers`}
          accent="navy"
          icon={<CreditCard className="w-4 h-4" />}
          whyKey="outstanding_exposure"
          whyTitle="Outstanding Lending Exposure"
          onWhyClick={onWhyClick}
        />
        <MetricCard
          label="Active Valid Insurance"
          value={formatCurrency(summary.totalValidActiveInsurance)}
          title={formatEtb(summary.totalValidActiveInsurance)}
          sub={`Req: ${formatCurrency(summary.totalInsuranceRequired)} • ${coveragePct}% compliant`}
          accent="emerald"
          icon={<ShieldCheck className="w-4 h-4" />}
          whyKey="active_insurance"
          whyTitle="Active Valid Insurance"
          onWhyClick={onWhyClick}
          progressPct={coveragePct}
        />
        <MetricCard
          label="Insurance Protection Gap"
          value={formatCurrency(summary.totalInsuranceGap)}
          title={formatEtb(summary.totalInsuranceGap)}
          sub={summary.totalInsuranceGap > 0 ? `${summary.uninsuredCollateralsCount ?? 0} uninsured • ${summary.underinsuredCollateralsCount ?? 0} underinsured` : 'Adequately covered across scope'}
          accent={summary.totalInsuranceGap > 0 ? 'rose' : 'emerald'}
          icon={<TrendingDown className="w-4 h-4" />}
          whyKey="insurance_gap"
          whyTitle="Insurance Protection Gap"
          onWhyClick={onWhyClick}
        />
        <MetricCard
          label="Net Security Value (NSV)"
          value={formatCurrency(summary.totalNetSecurityValue)}
          title={formatEtb(summary.totalNetSecurityValue)}
          sub={`${totalCollaterals.toLocaleString()} assets • Col/Loan: ${collToLoanPct}`}
          accent="navy"
          icon={<Landmark className="w-4 h-4" />}
          whyKey="collaterals"
          whyTitle="Pledged Collateral Assets"
          onWhyClick={onWhyClick}
        />
      </div>

      {/* BENTO ROW 1: Portfolio Fundamentals + Insurance Adequacy */}
      <div className="grid grid-cols-1 xl:grid-cols-2 gap-4">
        {/* Tier 1: Portfolio Fundamentals */}
        <section className="bg-white border border-slate-200/80 rounded-2xl p-4 sm:p-5 shadow-[0_1px_3px_rgba(15,23,42,0.04)] space-y-3.5">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <span className="w-2 h-5 rounded-full bg-[#00205B]" />
              <div>
                <h3 className="text-xs font-extrabold uppercase tracking-wider text-[#00205B]">
                  Portfolio Fundamentals
                </h3>
                <p className="text-[11px] text-slate-500">Core borrowers, lending lines, and pledged assets in scope</p>
              </div>
            </div>
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-slate-100 text-slate-600">Tier 1</span>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5">
            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3 flex flex-col gap-1">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500 flex items-center gap-1">
                  <Users className="w-3.5 h-3.5 text-[#00205B]" /> Borrowers
                </span>
                {onWhyClick && (
                  <button
                    type="button"
                    onClick={() => onWhyClick('customers', 'Customers Count')}
                    className="text-slate-300 hover:text-[#00205B]"
                    title="Explain this metric"
                  >
                    <HelpCircle className="w-3 h-3" />
                  </button>
                )}
              </div>
              <div className="text-xl font-extrabold text-slate-900 tabular-nums">
                {(summary.totalCustomersCount ?? 0).toLocaleString()}
              </div>
              <span className="text-[10px] text-slate-400">Authorized CIFs</span>
            </div>

            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3 flex flex-col gap-1">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500 flex items-center gap-1">
                  <Building2 className="w-3.5 h-3.5 text-[#00205B]" /> Facilities
                </span>
                {onWhyClick && (
                  <button
                    type="button"
                    onClick={() => onWhyClick('facilities', 'Credit Facilities Count')}
                    className="text-slate-300 hover:text-[#00205B]"
                    title="Explain this metric"
                  >
                    <HelpCircle className="w-3 h-3" />
                  </button>
                )}
              </div>
              <div className="text-xl font-extrabold text-slate-900 tabular-nums">
                {(summary.totalFacilitiesCount ?? 0).toLocaleString()}
              </div>
              <span className="text-[10px] text-slate-400">Active Accounts</span>
            </div>

            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3 flex flex-col gap-1 col-span-2 sm:col-span-1">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500 flex items-center gap-1">
                  <Layers className="w-3.5 h-3.5 text-[#00205B]" /> Collaterals
                </span>
                {onWhyClick && (
                  <button
                    type="button"
                    onClick={() => onWhyClick('collaterals', 'Pledged Collateral Assets')}
                    className="text-slate-300 hover:text-[#00205B]"
                    title="Explain this metric"
                  >
                    <HelpCircle className="w-3 h-3" />
                  </button>
                )}
              </div>
              <div className="text-xl font-extrabold text-slate-900 tabular-nums">
                {totalCollaterals.toLocaleString()}
              </div>
              <span className="text-[10px] text-slate-400">Unique Assets</span>
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100 text-[11px]">
            <span className="text-slate-500">
              Market Value: <strong className="text-slate-900 tabular-nums" title={formatEtb(summary.totalCollateralMarketValue)}>{formatCurrency(summary.totalCollateralMarketValue)}</strong>
            </span>
            <span className="text-slate-500">
              Coverage Ratio (Col/Loan): <strong className="text-[#00205B] tabular-nums">{collToLoanPct}</strong>
            </span>
          </div>
        </section>

        {/* Tier 2: Insurance Protection Breakdown */}
        <section className="bg-white border border-slate-200/80 rounded-2xl p-4 sm:p-5 shadow-[0_1px_3px_rgba(15,23,42,0.04)] space-y-3.5">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <span className="w-2 h-5 rounded-full bg-emerald-600" />
              <div>
                <h3 className="text-xs font-extrabold uppercase tracking-wider text-emerald-900">
                  Insurance Protection &amp; Adequacy
                </h3>
                <p className="text-[11px] text-slate-500">Requirement = MAX(Outstanding Balance, Collateral Value)</p>
              </div>
            </div>
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-emerald-50 text-emerald-700 border border-emerald-200/70">Tier 2</span>
          </div>

          <div className="grid grid-cols-3 gap-2.5">
            <div className="bg-rose-50/70 border border-rose-200/70 rounded-xl p-3">
              <div className="text-[10px] font-bold uppercase text-rose-700">Uninsured</div>
              <div className="text-xl font-extrabold text-rose-800 tabular-nums mt-0.5">
                {(summary.uninsuredCollateralsCount ?? 0).toLocaleString()}
              </div>
              <div className="text-[10px] text-rose-600 font-medium truncate">0% active cover</div>
            </div>
            <div className="bg-amber-50/70 border border-amber-200/70 rounded-xl p-3">
              <div className="text-[10px] font-bold uppercase text-amber-700">Underinsured</div>
              <div className="text-xl font-extrabold text-amber-800 tabular-nums mt-0.5">
                {(summary.underinsuredCollateralsCount ?? 0).toLocaleString()}
              </div>
              <div className="text-[10px] text-amber-700 font-medium truncate">&lt; 100% required</div>
            </div>
            <div className="bg-emerald-50/70 border border-emerald-200/70 rounded-xl p-3">
              <div className="text-[10px] font-bold uppercase text-emerald-700">Adequate</div>
              <div className="text-xl font-extrabold text-emerald-800 tabular-nums mt-0.5">
                {(summary.adequatelyInsuredCollateralsCount ?? 0).toLocaleString()}
              </div>
              <div className="text-[10px] text-emerald-700 font-medium truncate">&ge; 100% covered</div>
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100 text-[11px]">
            <button
              type="button"
              onClick={() => onWhyClick?.('insurance_required', 'Insurance Requirement')}
              className="text-slate-500 hover:text-[#00205B] inline-flex items-center gap-1"
            >
              Required: <strong className="text-slate-900 tabular-nums">{formatCurrency(summary.totalInsuranceRequired)}</strong>
              {onWhyClick && <HelpCircle className="w-3 h-3 text-slate-300" />}
            </button>
            <button
              type="button"
              onClick={() => onWhyClick?.('coverage_pct', 'Insurance Compliance Rate')}
              className="text-slate-500 hover:text-emerald-700 inline-flex items-center gap-1"
            >
              Compliance Rate: <strong className="text-emerald-700 tabular-nums">{coveragePct}%</strong>
              {onWhyClick && <HelpCircle className="w-3 h-3 text-slate-300" />}
            </button>
          </div>
        </section>
      </div>

      {/* Tier 3: Risk & Portfolio Compliance */}
      <section className="space-y-2.5">
        <div className="flex items-center justify-between px-1">
          <div className="flex items-center gap-2">
            <span className="w-2 h-2 rounded-full bg-rose-600" />
            <h3 className="text-xs font-extrabold uppercase tracking-wider text-slate-800">
              Risk &amp; Portfolio Compliance
            </h3>
          </div>
          <span className="text-[11px] text-slate-500">
            8–30 days expiring: <strong className="text-amber-700">{expiring8to30}</strong> • Open exceptions:{' '}
            <strong className="text-rose-700">{summary.openExceptionsCount ?? 0}</strong>
          </span>
        </div>

        <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">
          <MetricCard
            label="Uninsured Collateral"
            value={(summary.uninsuredCollateralsCount ?? 0).toLocaleString()}
            sub={`Val: ${formatCurrency(summary.uninsuredCollateralsMarketValue)}`}
            accent="rose"
            icon={<ShieldAlert className="w-4 h-4" />}
            whyKey="uninsured_collaterals"
            onWhyClick={onWhyClick}
            onClick={onActionDrillDown ? () => onActionDrillDown('status', 'Uninsured', 'Uninsured Collaterals') : undefined}
            actionLabel="Inspect"
          />
          <MetricCard
            label="Underinsured Collateral"
            value={(summary.underinsuredCollateralsCount ?? 0).toLocaleString()}
            sub={`Gap: ${formatCurrency(summary.underinsuredCollateralsGap)}`}
            accent="amber"
            icon={<AlertTriangle className="w-4 h-4" />}
            whyKey="underinsured_collaterals"
            onWhyClick={onWhyClick}
            onClick={onActionDrillDown ? () => onActionDrillDown('status', 'Underinsured', 'Underinsured Collaterals') : undefined}
            actionLabel="Inspect"
          />
          <MetricCard
            label="Expired Policies"
            value={(summary.expiredPoliciesCount ?? 0).toLocaleString()}
            sub="Current effective expired"
            accent="rose"
            icon={<FileWarning className="w-4 h-4" />}
            whyKey="expired_policies"
            onWhyClick={onWhyClick}
            onClick={onActionDrillDown ? () => onActionDrillDown('status', 'Expired', 'Expired Policies') : undefined}
            actionLabel="Inspect"
          />
          <MetricCard
            label="Due Within 7 Days"
            value={(summary.policiesDueWithin7DaysCount ?? 0).toLocaleString()}
            sub="Immediate renewal window"
            accent="rose"
            icon={<Clock className="w-4 h-4" />}
            whyKey="due_7_days"
            whyTitle="Policies Due Within 7 Days"
            onWhyClick={onWhyClick}
            onClick={onActionDrillDown ? () => onActionDrillDown('status', 'DueWithin7Days', 'Policies Due Within 7 Days') : undefined}
            actionLabel="Inspect"
          />
        </div>
      </section>

      {/* Tier 4 & Tier 5 Side by Side */}
      <div className="grid grid-cols-1 xl:grid-cols-2 gap-4">
        {/* Tier 4: Operations & Governance */}
        <section className="bg-white border border-slate-200/80 rounded-2xl p-4 sm:p-5 shadow-[0_1px_3px_rgba(15,23,42,0.04)] space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2 h-5 rounded-full bg-violet-600" />
              <h3 className="text-xs font-extrabold uppercase tracking-wider text-violet-900">
                Operations &amp; Governance
              </h3>
            </div>
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-violet-50 text-violet-700">Tier 4</span>
          </div>

          <div className="grid grid-cols-2 gap-2.5">
            <button
              type="button"
              onClick={() => onActionDrillDown?.('workflow', 'Renewals', 'Renewals in Progress')}
              className="text-left bg-slate-50/70 hover:bg-violet-50/60 border border-slate-200/70 hover:border-violet-300 rounded-xl p-3 transition-all cursor-pointer"
            >
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Renewals Active</span>
                <RotateCcw className="w-3.5 h-3.5 text-violet-600" />
              </div>
              <div className="text-xl font-extrabold text-violet-900 tabular-nums mt-1">
                {summary.renewalsInProgressCount ?? 0}
              </div>
            </button>

            <button
              type="button"
              onClick={() => onActionDrillDown?.('workflow', 'PendingApproval', 'Pending Approvals')}
              className="text-left bg-slate-50/70 hover:bg-violet-50/60 border border-slate-200/70 hover:border-violet-300 rounded-xl p-3 transition-all cursor-pointer"
            >
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Pending Approvals</span>
                <Clock className="w-3.5 h-3.5 text-violet-600" />
              </div>
              <div className="text-xl font-extrabold text-violet-900 tabular-nums mt-1">
                {summary.pendingApprovalsCount ?? 0}
              </div>
            </button>

            <button
              type="button"
              onClick={() => onActionDrillDown?.('exceptions', 'Open', 'Open Exceptions')}
              className="text-left bg-slate-50/70 hover:bg-violet-50/60 border border-slate-200/70 hover:border-violet-300 rounded-xl p-3 transition-all cursor-pointer"
            >
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Open Exceptions</span>
                <AlertTriangle className="w-3.5 h-3.5 text-rose-600" />
              </div>
              <div className="text-xl font-extrabold text-slate-900 tabular-nums mt-1">
                {summary.openExceptionsCount ?? 0}
              </div>
            </button>

            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Top Insurer</span>
                <Award className="w-3.5 h-3.5 text-violet-600" />
              </div>
              <div className="text-xl font-extrabold text-violet-900 tabular-nums mt-1">
                {summary.actualTopInsurerExposurePct ?? concentrationPct}%
              </div>
              <div className="text-[10px] text-slate-500 truncate" title={summary.actualTopInsurerName || 'Top Underwriter'}>
                {summary.actualTopInsurerName || 'Top Underwriter'} (Limit {summary.configuredInsurerConcentrationLimitPct ?? concentrationPct}%)
              </div>
            </div>
          </div>

          <div className="flex items-center justify-between pt-2 border-t border-slate-100 text-[11px] text-slate-500">
            <span>Returned tasks: <strong className="text-rose-700">{summary.returnedTasksCount ?? 0}</strong></span>
            <span>Overrides: <strong className="text-slate-800">{summary.overrideCount ?? 0}</strong></span>
          </div>
        </section>

        {/* Tier 5: Documentation Integrity */}
        <section className="bg-white border border-slate-200/80 rounded-2xl p-4 sm:p-5 shadow-[0_1px_3px_rgba(15,23,42,0.04)] space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2 h-5 rounded-full bg-cyan-600" />
              <h3 className="text-xs font-extrabold uppercase tracking-wider text-cyan-900">
                Documentation Integrity
              </h3>
            </div>
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-cyan-50 text-cyan-700">Tier 5</span>
          </div>

          <div className="grid grid-cols-2 gap-2.5">
            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3">
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Mandatory Complete</span>
                <FileCheck className="w-3.5 h-3.5 text-emerald-600" />
              </div>
              <div className="text-xl font-extrabold text-emerald-700 tabular-nums mt-1">
                {summary.mandatoryDocumentsCompleteCount ?? 0}
              </div>
            </div>

            <button
              type="button"
              onClick={() => onActionDrillDown?.('document', 'Missing', 'Missing Mandatory Documents')}
              className="text-left bg-slate-50/70 hover:bg-rose-50/60 border border-slate-200/70 hover:border-rose-300 rounded-xl p-3 transition-all cursor-pointer"
            >
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-semibold text-slate-500">Missing Mandatory</span>
                <FileWarning className="w-3.5 h-3.5 text-rose-600" />
              </div>
              <div className="text-xl font-extrabold text-rose-700 tabular-nums mt-1">
                {summary.missingMandatoryDocumentsCount ?? summary.missingDocumentsCount ?? 0}
              </div>
            </button>

            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3">
              <span className="text-[11px] font-semibold text-slate-500">Expired Docs</span>
              <div className="text-xl font-extrabold text-amber-700 tabular-nums mt-1">
                {summary.expiredDocumentsCount ?? 0}
              </div>
            </div>

            <div className="bg-slate-50/70 border border-slate-200/70 rounded-xl p-3">
              <span className="text-[11px] font-semibold text-slate-500">Expiring Soon</span>
              <div className="text-xl font-extrabold text-slate-900 tabular-nums mt-1">
                {summary.expiringDocumentsCount ?? 0}
              </div>
            </div>
          </div>

          <div className="pt-2 border-t border-slate-100 text-[11px] text-slate-500">
            Evaluated from active Mandatory Document Rules and verified vault files.
          </div>
        </section>
      </div>
    </div>
  );
};
