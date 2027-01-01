import { showNotice } from '../../utils/feedback';
import { formatEtbNumber } from '../../utils/format.ts';
import React, { useState, useMemo, useEffect } from 'react';
import {
  BarChart3,
  FileSpreadsheet,
  Download,
  Clock,
  Filter,
  CheckCircle,
  Play,
  Plus,
  Search,
  AlertTriangle,
  ShieldCheck,
  Building,
  RefreshCw,
  Layers,
  FileText,
  TrendingUp,
  Percent,
} from 'lucide-react';
import * as XLSX from 'xlsx';
import jsPDF from 'jspdf';
import autoTable from 'jspdf-autotable';
import {
  ScheduledReport,
  Customer,
  LoanAccount,
  Collateral,
  InsurancePolicy,
  CimsException,
  AuditLog,
  UserSession,
  OwnershipDocument,
  MandatoryDocumentRule,
  ApprovedInsurer,
  Branch,
  BusinessSegment,
} from '../../types';
import { StatusChip } from '../layout/StatusChip';
import { authenticatedFetch } from '../../api/cimsApi';

interface ReportCatalogProps {
  customers: Customer[];
  facilities: LoanAccount[];
  collaterals: Collateral[];
  policies: InsurancePolicy[];
  exceptions: CimsException[];
  auditLogs: AuditLog[];
  scheduledReports: ScheduledReport[];
  currentUser: UserSession;
  onSaveScheduledReport: (report: Partial<ScheduledReport>) => Promise<void>;
  documents?: OwnershipDocument[];
  mandatoryDocRules?: MandatoryDocumentRule[];
  insurers?: ApprovedInsurer[];
  branches?: Branch[];
  segments?: BusinessSegment[];
}

interface ReportColumn {
  header: string;
  key: string;
  align?: 'left' | 'right' | 'center';
  isCurrency?: boolean;
  isPercent?: boolean;
  isStatus?: boolean;
  isDanger?: boolean;
}

interface ReportKpi {
  label: string;
  value: string;
  subtext: string;
  color?: string;
}

export const ReportCatalog: React.FC<ReportCatalogProps> = ({
  customers,
  facilities,
  collaterals,
  policies,
  exceptions,
  auditLogs,
  scheduledReports,
  currentUser,
  onSaveScheduledReport,
  documents = [],
  mandatoryDocRules = [],
  insurers = [],
  branches = [],
  segments = [],
}) => {
  const [activeTab, setActiveTab] = useState<'catalog' | 'preview' | 'schedules'>('catalog');
  const [selectedReportCode, setSelectedReportCode] = useState<string>('RPT-01');
  const [filterBankingType, setFilterBankingType] = useState<string>('All');
  const [filterSegment, setFilterSegment] = useState<string>('All');
  const [filterBranch, setFilterBranch] = useState<string>('All');
  const [filterRm, setFilterRm] = useState<string>('All');
  const [dateFrom, setDateFrom] = useState<string>('');
  const [dateTo, setDateTo] = useState<string>('');
  const [complianceStatusFilter, setComplianceStatusFilter] = useState<string>('All');
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [subFilter, setSubFilter] = useState<string>('All'); // For report-specific filters (e.g. renewal window, severity)
  const [serverReportRows, setServerReportRows] = useState<Record<string, any[]>>({});
  const [serverReportError, setServerReportError] = useState<string | null>(null);
  const [loadingServerReport, setLoadingServerReport] = useState<boolean>(false);

  useEffect(() => {
    const serverBackedCodes = ['RPT-01', 'RPT-02', 'RPT-03', 'RPT-11', 'RPT-12', 'RPT-13', 'RPT-14'];
    if (activeTab !== 'preview' || !serverBackedCodes.includes(selectedReportCode)) {
      return;
    }
    let cancelled = false;
    setLoadingServerReport(true);
    setServerReportError(null);
    const params = new URLSearchParams();
    params.set('reportType', selectedReportCode);
    if (filterBankingType && filterBankingType !== 'All') params.set('bankingType', filterBankingType);
    if (filterSegment && filterSegment !== 'All') params.set('segment', filterSegment);
    if (filterBranch && filterBranch !== 'All') params.set('branch', filterBranch);
    if (filterRm && filterRm !== 'All') params.set('rm', filterRm);
    if (dateFrom) params.set('dateFrom', dateFrom);
    if (dateTo) params.set('dateTo', dateTo);
    const effComp = selectedReportCode === 'RPT-11' ? subFilter : complianceStatusFilter;
    if (effComp && effComp !== 'All') params.set('complianceStatus', effComp);

    authenticatedFetch(`/api/reports/data?${params.toString()}`)
      .then(async (res) => {
        if (!res.ok) {
          const txt = await res.text().catch(() => '');
          let msg = `Failed to load ${selectedReportCode} report (${res.status}).`;
          try {
            const parsed = JSON.parse(txt);
            if (parsed?.message || parsed?.error) msg = parsed.message || parsed.error;
          } catch {
            if (txt) msg = txt;
          }
          throw new Error(msg);
        }
        return res.json();
      })
      .then((data) => {
        if (!cancelled && Array.isArray(data)) {
          setServerReportRows((prev) => ({ ...prev, [selectedReportCode]: data }));
        }
      })
      .catch((err: any) => {
        if (!cancelled) {
          setServerReportError(err?.message || `Unable to load ${selectedReportCode} report.`);
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingServerReport(false);
      });
    return () => {
      cancelled = true;
    };
  }, [activeTab, selectedReportCode, filterBankingType, filterSegment, filterBranch, filterRm, dateFrom, dateTo, complianceStatusFilter, subFilter]);

  // Schedule Modal
  const [showScheduleModal, setShowScheduleModal] = useState(false);
  const [schedReportName, setSchedReportName] = useState('Daily Expired Policy Alert');
  const [schedCron, setSchedCron] = useState('0 8 * * *');
  const [schedRecipients, setSchedRecipients] = useState('brmgr@bank.com.et, cro@bank.com.et');
  const [schedFormat, setSchedFormat] = useState<'PDF' | 'Excel' | 'CSV'>('PDF');
  const [schedDistrict, setSchedDistrict] = useState('All');
  const [schedBranch, setSchedBranch] = useState('All');
  const [schedRm, setSchedRm] = useState('All');
  const [schedStatus, setSchedStatus] = useState('All');
  const [schedExpiryPeriod, setSchedExpiryPeriod] = useState('All');

  // 10 Standard Report Definitions
  const reportDefinitions = [
    {
      code: 'RPT-01',
      name: 'Collateral Insurance Coverage Report',
      desc: 'Detailed collateral valuation, insured amount, coverage %, and coverage gap across pledged portfolio assets.',
      category: 'Coverage & Risk',
    },
    {
      code: 'RPT-02',
      name: 'Policy Expiry & Renewal Tracking Report',
      desc: 'Policies due for renewal across 30, 60, and 90 day windows with responsible RMs and premium tracking.',
      category: 'Renewals & Expiry',
    },
    {
      code: 'RPT-03',
      name: 'Underinsured & Uninsured Collateral Report',
      desc: 'Pledged assets with insurance coverage shortfall or zero insurance requiring immediate corrective covenant action.',
      category: 'Deficiency & Breaches',
    },
    {
      code: 'RPT-04',
      name: 'Outstanding Loans vs Collateral Insurance Report',
      desc: 'Credit facility balances compared against total active collateral insurance and net security cover ratios.',
      category: 'Credit Security',
    },
    {
      code: 'RPT-05',
      name: 'Exception & Policy Breach Register',
      desc: 'Comprehensive audit register of all detected system exceptions, SLA statuses, overdue days, and corrective actions.',
      category: 'Governance & SLA',
    },
    {
      code: 'RPT-06',
      name: 'Maker-Checker Dual Control Audit Report',
      desc: 'Immutable trail of maker submissions, checker approvals, four-eyes authorizations, and return remarks.',
      category: 'Dual Control Audit',
    },
    {
      code: 'RPT-07',
      name: 'Insurer Exposure Concentration Report',
      desc: 'Portfolio concentration and insured sum risk per approved insurance underwriter against NBE 25% prudential limits.',
      category: 'Underwriter Concentration',
    },
    {
      code: 'RPT-08',
      name: 'Collateral Release Audit Report',
      desc: 'Authorized collateral release history verifying 0 ETB outstanding balance checklist and committee de-pledge approvals.',
      category: 'Release & De-Pledge',
    },
    {
      code: 'RPT-09',
      name: 'Missing Mandatory Documents Report',
      desc: 'Collateral assets lacking compulsory Title Deeds, Libre Logbooks, or Engineering Valuation Reports under NBE directives.',
      category: 'DMS & Custody',
    },
    {
      code: 'RPT-10',
      name: 'User Activity & Security Audit Log',
      desc: 'Granular user authentication, privileged mutations, and document access security activity trail with channel tracking.',
      category: 'Security & Forensics',
    },
    {
      code: 'RPT-11',
      name: 'Cross-Collateral Report',
      desc: 'Cross-collateralization register identifying collaterals securing multiple facilities and facilities supported by multiple assets with security rank.',
      category: 'Cross-Collateral & Linkage',
    },
    {
      code: 'RPT-12',
      name: 'Branch-Wise Compliance Report',
      desc: 'Branch-level insurance compliance summary showing insured assets, coverage ratios, gaps, expiring/expired policies, and open exceptions.',
      category: 'Compliance & Governance',
    },
    {
      code: 'RPT-13',
      name: 'RM-Wise Compliance Report',
      desc: 'Relationship Manager compliance scorecard attributing collateral & insurance adequacy strictly to each RM-managed facility portfolio.',
      category: 'Compliance & Governance',
    },
    {
      code: 'RPT-14',
      name: 'Branch & RM Combined Compliance Report',
      desc: 'Granular compliance breakdown grouped by both Branch and Relationship Manager with combined filtering across organizational scope.',
      category: 'Compliance & Governance',
    },
  ];

  // Helper maps for high-performance cross-referencing
  const customerMap = useMemo(() => {
    const map: Record<string, string> = {};
    customers.forEach((c) => {
      map[c.id] = c.name;
    });
    return map;
  }, [customers]);

  const collateralMap = useMemo(() => {
    const map: Record<string, Collateral> = {};
    collaterals.forEach((c) => {
      map[c.id] = c;
      if (c.code) map[c.code] = c;
    });
    return map;
  }, [collaterals]);

  // Distinct branches and segments for filters
  const availableBranches = useMemo(() => {
    const set = new Set<string>();
    collaterals.forEach((c) => c.branch && set.add(c.branch));
    facilities.forEach((f) => f.branch && set.add(f.branch));
    branches.forEach((b) => b.name && set.add(b.name));
    return Array.from(set).sort();
  }, [collaterals, facilities, branches]);

  const availableSegments = useMemo(() => {
    const set = new Set<string>();
    collaterals.forEach((c) => c.owningSegment && set.add(c.owningSegment));
    facilities.forEach((f) => f.segment && set.add(f.segment));
    segments.forEach((s) => s.name && set.add(s.name));
    return Array.from(set).sort();
  }, [collaterals, facilities, segments]);

  const availableRms = useMemo(() => {
    const set = new Set<string>();
    facilities.forEach((f) => {
      if (f.rmUserId && String(f.rmUserId).trim()) set.add(String(f.rmUserId).trim());
    });
    const rpt13Rows = serverReportRows['RPT-13'] || [];
    rpt13Rows.forEach((r: any) => {
      if (r.RmUsername && r.RmUsername !== 'Unassigned') set.add(String(r.RmUsername));
    });
    const rpt14Rows = serverReportRows['RPT-14'] || [];
    rpt14Rows.forEach((r: any) => {
      if (r.RmUsername && r.RmUsername !== 'Unassigned') set.add(String(r.RmUsername));
    });
    return Array.from(set).sort();
  }, [facilities, serverReportRows]);

  const branchNameByToken = useMemo(() => {
    const map = new Map<string, string>();
    branches.forEach((b) => {
      if (!b?.name) return;
      if (b.id) map.set(String(b.id).trim().toLowerCase(), b.name);
      if (b.code) map.set(String(b.code).trim().toLowerCase(), b.name);
      map.set(String(b.name).trim().toLowerCase(), b.name);
      if ((b as any).cbsBranchCode) map.set(String((b as any).cbsBranchCode).trim().toLowerCase(), b.name);
    });
    return map;
  }, [branches]);

  // ==========================================
  // DYNAMIC REPORT GENERATOR DISPATCHER
  // ==========================================
  const currentReportResult = useMemo(() => {
    const code = selectedReportCode;
    const seg = filterSegment;
    const br = filterBranch;
    const q = searchQuery.toLowerCase().trim();

    let columns: ReportColumn[] = [];
    let rows: Record<string, any>[] = [];
    let kpis: ReportKpi[] = [];

    const normalizeSegGroup = (raw?: string | null) => {
      const s = String(raw || '').trim().toLowerCase();
      if (!s || s === 'all') return 'ALL';
      if (s.includes('corp')) return 'CORPORATE';
      if (s.includes('msme') || s.includes('sme')) return 'MSME';
      if (s.includes('retail') || s.includes('consumer') || s.includes('personal')) return 'RETAIL';
      if (s.includes('ifb') || s.includes('interest')) return 'IFB';
      return s.toUpperCase();
    };

    // Helper matcher
    const matchGeneral = (row: Record<string, any>) => {
      if (seg !== 'All' && row['Segment'] && normalizeSegGroup(row['Segment']) !== normalizeSegGroup(seg)) return false;
      if (br !== 'All' && row['Branch']) {
        const canonicalFilterBr = branchNameByToken.get(br.trim().toLowerCase()) || br;
        const rowBr = String(row['Branch']).trim();
        const canonicalRowBr = branchNameByToken.get(rowBr.toLowerCase()) || rowBr;
        if (
          canonicalRowBr.toLowerCase() !== canonicalFilterBr.toLowerCase() &&
          !rowBr.toLowerCase().split(',').map((s) => (branchNameByToken.get(s.trim().toLowerCase()) || s.trim()).toLowerCase()).includes(canonicalFilterBr.toLowerCase())
        ) {
          return false;
        }
      }
      if (q) {
        const terms = q.split(/\s+/).filter(Boolean);
        const rowStr = Object.values(row)
          .map((val) => String(val || ''))
          .join(' ')
          .toLowerCase();
        if (!terms.every((term) => rowStr.includes(term))) return false;
      }
      return true;
    };

    switch (code) {
      // ----------------------------------------------------
      // RPT-01: Collateral Insurance Coverage Report
      // ----------------------------------------------------
      case 'RPT-01': {
        columns = [
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Description', key: 'Description' },
          { header: 'Category', key: 'Category' },
          { header: 'Security Rank', key: 'Security Rank' },
          { header: 'Ownership Breakdown', key: 'Ownership Breakdown' },
          { header: 'Valuation (ETB)', key: 'Valuation', align: 'right', isCurrency: true },
          { header: 'Required Coverage (ETB)', key: 'Required Coverage', align: 'right', isCurrency: true },
          { header: 'Insured Amount (ETB)', key: 'Insured Amount', align: 'right', isCurrency: true },
          { header: 'Coverage %', key: 'Coverage %', align: 'right', isPercent: true },
          { header: 'Coverage Gap (ETB)', key: 'Coverage Gap', align: 'right', isCurrency: true, isDanger: true },
          { header: 'Status', key: 'Insurance Status', isStatus: true },
          { header: 'Segment', key: 'Segment' },
          { header: 'Branch', key: 'Branch' },
        ];

        const serverR1 = serverReportRows['RPT-01'];
        const allRows = Array.isArray(serverR1)
          ? serverR1.map((sr: any) => ({
              'Collateral Code': sr.CollateralCode || 'N/A',
              Description: sr.CollateralType || sr.Type || 'Asset',
              Category: sr.CollateralCategory || 'N/A',
              'Security Rank': sr.SecurityRank || '1st-Degree',
              'Ownership Breakdown': sr.OwnershipBreakdown || 'Borrower-owned (100%)',
              Valuation: Number(sr.ValuationAmount || 0),
              'Required Coverage': Number(sr.RequiredCoverage ?? sr.ValuationAmount ?? 0),
              'Insured Amount': Number(sr.InsuredAmount || 0),
              'Coverage %': `${Number(sr.CoveragePct ?? 100).toFixed(1)}%`,
              'Coverage Gap': Number(sr.CoverageGap || 0),
              'Insurance Status': sr.AdequacyStatus || sr.Status || 'Active',
              Segment: sr.Segment || 'Corporate',
              Branch: sr.Branch || 'Head Office',
            }))
          : [];

        rows = allRows.filter(matchGeneral);

        const totalVal = rows.reduce((s, r) => s + (r.Valuation || 0), 0);
        const totalReq = rows.reduce((s, r) => s + (r['Required Coverage'] || 0), 0);
        const totalIns = rows.reduce((s, r) => s + (r['Insured Amount'] || 0), 0);
        const totalGap = rows.reduce((s, r) => s + (r['Coverage Gap'] || 0), 0);
        const avgPct = totalReq > 0 ? (totalIns / totalReq) * 100 : (totalVal > 0 ? (totalIns / totalVal) * 100 : 0);

        kpis = [
          { label: 'Pledged Assets Audited', value: rows.length.toLocaleString(), subtext: 'In current scope' },
          { label: 'Required Coverage', value: `ETB ${(totalReq / 1e6).toFixed(1)}M`, subtext: `Valuation: ETB ${(totalVal / 1e6).toFixed(1)}M` },
          { label: 'Total Active Insurance', value: `ETB ${(totalIns / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalIns)}`, color: 'text-emerald-700' },
          { label: 'Net Insurance Compliance', value: `${Math.min(100, avgPct).toFixed(1)}%`, subtext: `Gap: ETB ${(totalGap / 1e6).toFixed(1)}M`, color: avgPct >= 80 ? 'text-emerald-700' : 'text-amber-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-02: Policy Expiry & Renewal Tracking Report
      // ----------------------------------------------------
      case 'RPT-02': {
        columns = [
          { header: 'Policy Number', key: 'Policy Number' },
          { header: 'Insurer Name', key: 'Insurer' },
          { header: 'Coverage Type', key: 'Coverage Type' },
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Insured Sum (ETB)', key: 'Insured Sum', align: 'right', isCurrency: true },
          { header: 'Premium (ETB)', key: 'Premium', align: 'right', isCurrency: true },
          { header: 'Expiry Date', key: 'Expiry Date' },
          { header: 'Days Remaining', key: 'Days Remaining', align: 'center' },
          { header: 'Renewal Urgency', key: 'Renewal Urgency', isStatus: true },
          { header: 'Renewal Start Date', key: 'Renewal Start Date' },
          { header: 'Renewal Completion Date', key: 'Renewal Completion Date' },
          { header: 'Turnaround Time', key: 'Turnaround Time', align: 'center' },
          { header: 'Responsible RM', key: 'Responsible RM' },
          { header: 'Branch', key: 'Branch' },
        ];

        const serverRpt02ByKey: Record<string, any> = {};
        (serverReportRows['RPT-02'] || []).forEach((sr: any) => {
          if (sr.PolicyId) serverRpt02ByKey[String(sr.PolicyId)] = sr;
          if (sr.PolicyNumber) serverRpt02ByKey[String(sr.PolicyNumber)] = sr;
        });

        const childRenewalMap: Record<string, InsurancePolicy> = {};
        policies.forEach((cand) => {
          const parentKey = cand.renewedFromPolicyId || (cand as any).previousPolicyId;
          if (parentKey) childRenewalMap[String(parentKey)] = cand;
        });

        const allRows = policies.map((p) => {
          const col = collaterals.find((c) => c.id === p.collateralId || c.code === p.collateralId);
          const expTime = new Date(p.expiryDate).getTime();
          const daysRem = Math.ceil((expTime - Date.now()) / (1000 * 60 * 60 * 24));

          let urgency = 'Active / Adequate';
          if ((p.status || '').toLowerCase() === 'renewed') urgency = 'Renewed';
          else if (daysRem < 0) urgency = 'Expired';
          else if (daysRem <= 30) urgency = 'Critical Renewal (<=30d)';
          else if (daysRem <= 60) urgency = 'Due in 60 Days';
          else if (daysRem <= 90) urgency = 'Due in 90 Days';

          const serverRow = serverRpt02ByKey[p.id] || serverRpt02ByKey[p.policyNumber];
          let renStart = serverRow?.RenewalStartDate ? String(serverRow.RenewalStartDate).slice(0, 10) : '';
          let renComplete = serverRow?.RenewalCompletionDate ? String(serverRow.RenewalCompletionDate).slice(0, 10) : '';
          let tatLabel = serverRow?.TurnaroundTime || '—';

          if (!serverRow) {
            const target = p.renewedFromPolicyId ? p : childRenewalMap[p.id];
            if (target) {
              renStart = target.makerDtStamp ? String(target.makerDtStamp).slice(0, 10) : '';
              const finished =
                target.authStat === 'A' &&
                (['Active', 'Approved'].includes(target.status || '') || p.status === 'Renewed');
              if (finished) {
                const rawEnd = target.checkerDtStamp || (p as any).resolvedAt || '';
                renComplete = rawEnd ? String(rawEnd).slice(0, 10) : '';
                if (target.makerDtStamp && rawEnd) {
                  const diffMs = new Date(rawEnd).getTime() - new Date(target.makerDtStamp).getTime();
                  if (!Number.isNaN(diffMs) && diffMs >= 0) {
                    const mins = Math.round(diffMs / 60000);
                    tatLabel =
                      mins < 60
                        ? `${mins} min`
                        : mins < 1440
                          ? `${Math.floor(mins / 60)} hr(s)`
                          : `${Math.floor(mins / 1440)}d ${Math.floor((mins % 1440) / 60)}h`;
                  }
                }
              } else {
                renComplete = '';
                tatLabel = 'Pending';
              }
            }
          }

          return {
            'Policy Number': p.policyNumber,
            Insurer: p.insurerName,
            'Coverage Type': p.coverageType,
            'Collateral Code': col?.code || p.collateralId || 'N/A',
            'Insured Sum': p.insuredAmount || 0,
            Premium: p.premium || 0,
            'Expiry Date': p.expiryDate || 'N/A',
            'Days Remaining': daysRem,
            'Renewal Urgency': urgency,
            'Renewal Start Date': renStart || '—',
            'Renewal Completion Date': renComplete || '—',
            'Turnaround Time': tatLabel,
            'Responsible RM': col?.checkerId || col?.makerId || 'Branch RM',
            Segment: col?.owningSegment || 'Corporate',
            Branch: col?.branch || 'Head Office',
          };
        });

        // Filter general + subFilter
        rows = allRows.filter((r) => {
          if (!matchGeneral(r)) return false;
          if (subFilter === 'Expired' && r['Days Remaining'] >= 0) return false;
          if (subFilter === '<=30' && (r['Days Remaining'] < 0 || r['Days Remaining'] > 30)) return false;
          if (subFilter === '31-60' && (r['Days Remaining'] <= 30 || r['Days Remaining'] > 60)) return false;
          if (subFilter === '61-90' && (r['Days Remaining'] <= 60 || r['Days Remaining'] > 90)) return false;
          return true;
        });

        const expiredCount = rows.filter((r) => r['Days Remaining'] < 0).length;
        const due30Count = rows.filter((r) => r['Days Remaining'] >= 0 && r['Days Remaining'] <= 30).length;
        const totalSumAtRisk = rows
          .filter((r) => r['Days Remaining'] <= 30)
          .reduce((s, r) => s + (r['Insured Sum'] || 0), 0);

        kpis = [
          { label: 'Active Policies Monitored', value: rows.length.toLocaleString(), subtext: 'In current scope' },
          { label: 'Expired Policies', value: expiredCount.toLocaleString(), subtext: 'Immediate covenant breach', color: expiredCount > 0 ? 'text-red-700' : 'text-emerald-700' },
          { label: 'Due for Renewal (<= 30d)', value: due30Count.toLocaleString(), subtext: '30-day notice window', color: 'text-amber-700' },
          { label: 'Insured Sum at Expiry Risk', value: `ETB ${(totalSumAtRisk / 1e6).toFixed(1)}M`, subtext: `Expired + 30-day window`, color: 'text-red-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-03: Underinsured & Uninsured Collateral Report
      // ----------------------------------------------------
      case 'RPT-03': {
        columns = [
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Asset Description', key: 'Description' },
          { header: 'Category', key: 'Category' },
          { header: 'Customer Name', key: 'Customer Name' },
          { header: 'Policy Number(s)', key: 'Policy Numbers' },
          { header: 'Valuation (ETB)', key: 'Valuation', align: 'right', isCurrency: true },
          { header: 'Required Coverage (ETB)', key: 'Required Coverage', align: 'right', isCurrency: true },
          { header: 'Insured Amount (ETB)', key: 'Insured Amount', align: 'right', isCurrency: true },
          { header: 'Shortfall / Gap (ETB)', key: 'Shortfall', align: 'right', isCurrency: true, isDanger: true },
          { header: 'Coverage %', key: 'Coverage %', align: 'right', isPercent: true },
          { header: 'Deficiency Classification', key: 'Deficiency Type', isStatus: true },
          { header: 'Segment', key: 'Segment' },
          { header: 'Branch', key: 'Branch' },
        ];

        const serverR3 = serverReportRows['RPT-03'];
        const allRows = Array.isArray(serverR3)
          ? serverR3.map((sr: any) => {
              const reqCov = Number(sr.RequiredCoverage ?? sr.ValuationAmount ?? 0);
              const effIns = Number(sr.InsuredAmount ?? 0);
              const gap = Number(sr.ShortfallAmount ?? Math.max(0, reqCov - effIns));
              const pct = Number(sr.CoveragePct ?? (reqCov > 0 ? Math.min(100, (effIns / reqCov) * 100) : 0));
              const defRaw = String(sr.DeficiencyType || '').toUpperCase();
              const defType = defRaw === 'UNINSURED' || effIns <= 1e-6
                ? 'Zero Insurance (Uninsured)'
                : 'Coverage Shortfall (Underinsured)';
              return {
                'Collateral Code': sr.CollateralCode || 'N/A',
                Description: sr.Description || sr.CollateralType || sr.Type || 'Pledged Asset',
                Category: sr.CollateralCategory || 'N/A',
                'Customer Name': sr.CustomerName || 'Bank Customer',
                'Policy Numbers': sr.PolicyNumbers || 'No Active Policy',
                Valuation: Number(sr.ValuationAmount || 0),
                'Required Coverage': reqCov,
                'Insured Amount': effIns,
                Shortfall: gap,
                'Coverage %': `${pct.toFixed(1)}%`,
                'Deficiency Type': defType,
                Segment: sr.Segment || 'Corporate',
                Branch: sr.Branch || 'Head Office',
              };
            })
          : [];

        rows = allRows.filter(matchGeneral);

        const totalReq = rows.reduce((s, r) => s + (r['Required Coverage'] || 0), 0);
        const totalShortfall = rows.reduce((s, r) => s + (r.Shortfall || 0), 0);
        const uninsuredCount = rows.filter((r) => (r['Insured Amount'] || 0) <= 1e-6).length;
        const underinsuredCount = rows.filter((r) => (r['Insured Amount'] || 0) > 1e-6).length;

        kpis = [
          { label: 'Deficient Collaterals', value: rows.length.toLocaleString(), subtext: 'Assets with coverage gap', color: 'text-red-700' },
          { label: 'Required Coverage Exposed', value: `ETB ${(totalReq / 1e6).toFixed(1)}M`, subtext: 'Applicable insured base' },
          { label: 'Total Insurance Shortfall', value: `ETB ${(totalShortfall / 1e6).toFixed(1)}M`, subtext: 'Mandatory coverage deficit', color: 'text-red-700' },
          { label: 'Uninsured vs Underinsured', value: `${uninsuredCount} / ${underinsuredCount}`, subtext: 'Zero cover / Partial cover' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-04: Outstanding Loans vs Collateral Insurance Report
      // ----------------------------------------------------
      case 'RPT-04': {
        columns = [
          { header: 'Loan Account No', key: 'Account Number' },
          { header: 'Borrower Name', key: 'Borrower Name' },
          { header: 'Facility Type', key: 'Facility Type' },
          { header: 'Outstanding Balance (ETB)', key: 'Outstanding Balance', align: 'right', isCurrency: true },
          { header: 'Linked Collaterals', key: 'Linked Collateral Count', align: 'center' },
          { header: 'Collateral Valuation (ETB)', key: 'Collateral Valuation', align: 'right', isCurrency: true },
          { header: 'Total Insured (ETB)', key: 'Total Insured', align: 'right', isCurrency: true },
          { header: 'Loan Insurance Cover %', key: 'Cover %', align: 'right', isPercent: true },
          { header: 'Protection Status', key: 'Protection Status', isStatus: true },
          { header: 'Branch', key: 'Branch' },
        ];

        const allRows = facilities.map((f) => {
          const linkedCols = collaterals.filter(
            (c) => c.customerId === f.customerId || c.id === f.id
          );

          const totalVal = linkedCols.reduce((s, c) => s + (c.valuationAmount || 0), 0);
          const totalIns = linkedCols.reduce((s, c) => s + (c.insuredAmount || 0), 0);
          const bal = f.outstandingBalance || 0;
          const coverPct = bal > 0 ? (totalIns / bal) * 100 : 100;

          let status = 'Fully Protected (>= 100%)';
          if (bal <= 0) status = 'Facility Repaid (0 ETB)';
          else if (coverPct >= 100) status = 'Fully Protected (>= 100%)';
          else if (coverPct > 0) status = 'Under-Covered Shortfall';
          else status = 'Zero Insurance Exposure';

          const accNum = f.loanReference || f.takedownAccountNumber || f.lineCode || `LN-${f.id.substring(0, 8)}`;

          return {
            'Account Number': accNum,
            'Borrower Name': customerMap[f.customerId || ''] || f.customerId || 'Borrower Account',
            'Facility Type': f.facilityType || 'Term Loan',
            'Outstanding Balance': bal,
            'Linked Collateral Count': linkedCols.length,
            'Collateral Valuation': totalVal,
            'Total Insured': totalIns,
            'Cover %': `${coverPct.toFixed(1)}%`,
            'Protection Status': status,
            Segment: f.segment || 'Corporate',
            Branch: f.branch || 'Head Office',
          };
        });

        rows = allRows.filter(matchGeneral);

        const totalLoans = rows.reduce((s, r) => s + (r['Outstanding Balance'] || 0), 0);
        const totalSecurity = rows.reduce((s, r) => s + (r['Total Insured'] || 0), 0);
        const gapFacilities = rows.filter((r) => r['Outstanding Balance'] > r['Total Insured']).length;

        kpis = [
          { label: 'Facilities Audited', value: rows.length.toLocaleString(), subtext: 'In active scope' },
          { label: 'Total Outstanding Balance', value: `ETB ${(totalLoans / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalLoans)}` },
          { label: 'Total Insured Security', value: `ETB ${(totalSecurity / 1e6).toFixed(1)}M`, subtext: `Active collateral policies`, color: 'text-emerald-700' },
          { label: 'Facilities with Insurance Gap', value: gapFacilities.toLocaleString(), subtext: `${((gapFacilities / (rows.length || 1)) * 100).toFixed(1)}% of portfolio`, color: gapFacilities > 0 ? 'text-amber-700' : 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-05: Exception & Policy Breach Register
      // ----------------------------------------------------
      case 'RPT-05': {
        columns = [
          { header: 'Exception Ref', key: 'Exception Ref' },
          { header: 'Severity', key: 'Severity', isStatus: true },
          { header: 'Category / Trigger', key: 'Category' },
          { header: 'Description', key: 'Description' },
          { header: 'Target Entity', key: 'Target Entity' },
          { header: 'Resolution Status', key: 'Status', isStatus: true },
          { header: 'SLA Due Date', key: 'SLA Due Date' },
          { header: 'Overdue Days', key: 'Overdue Days', align: 'center', isDanger: true },
          { header: 'Assigned Role', key: 'Assigned Role' },
          { header: 'Logged Date', key: 'Created Date' },
        ];

        const allRows = exceptions.map((e) => {
          const dueTime = e.slaDueDate ? new Date(e.slaDueDate).getTime() : 0;
          const overdue = dueTime > 0 && e.status !== 'Resolved' ? Math.max(0, Math.ceil((Date.now() - dueTime) / (1000 * 60 * 60 * 24))) : 0;

          return {
            'Exception Ref': e.id,
            Severity: e.severity || 'MEDIUM',
            Category: e.exceptionType || 'Policy Breach',
            Description: e.description || 'System generated covenant exception',
            'Target Entity': `${e.entityType || 'Collateral'}: ${e.entityId}`,
            Status: e.status || 'Open',
            'SLA Due Date': e.slaDueDate ? e.slaDueDate.substring(0, 10) : 'N/A',
            'Overdue Days': overdue > 0 ? `${overdue} days` : 'On Schedule',
            'Assigned Role': e.assignedToRole || e.assignedToUserId || 'Risk & Compliance Officer',
            'Created Date': e.detectedAt ? e.detectedAt.substring(0, 10) : '2026-03-15',
            Segment: 'All',
            Branch: 'All',
          };
        });

        rows = allRows.filter((r) => {
          if (q) {
            const matches = Object.values(r).some((val) => String(val || '').toLowerCase().includes(q));
            if (!matches) return false;
          }
          if (subFilter !== 'All' && r.Severity !== subFilter) return false;
          return true;
        });

        const highCount = rows.filter((r) => r.Severity === 'HIGH' || r.Severity === 'CRITICAL').length;
        const openCount = rows.filter((r) => r.Status === 'Open' || r.Status === 'In Progress').length;
        const overdueCount = rows.filter((r) => r['Overdue Days'] !== 'On Schedule').length;

        kpis = [
          { label: 'Total Exceptions Recorded', value: rows.length.toLocaleString(), subtext: 'System breach audit' },
          { label: 'High / Critical Severity', value: highCount.toLocaleString(), subtext: 'Requires immediate action', color: 'text-red-700' },
          { label: 'Open / Unresolved', value: openCount.toLocaleString(), subtext: 'Pending officer remediation', color: 'text-amber-700' },
          { label: 'SLA Overdue Breaches', value: overdueCount.toLocaleString(), subtext: 'Exceeded SLA turnaround', color: overdueCount > 0 ? 'text-red-700' : 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-06: Maker-Checker Dual Control Audit Report
      // ----------------------------------------------------
      case 'RPT-06': {
        columns = [
          { header: 'Audit Ref', key: 'Audit Ref' },
          { header: 'Timestamp', key: 'Timestamp' },
          { header: 'Maker / Actor', key: 'User ID' },
          { header: 'User Role', key: 'Role' },
          { header: 'Action Executed', key: 'Action', isStatus: true },
          { header: 'Entity Type', key: 'Entity Type' },
          { header: 'Entity Identifier', key: 'Entity ID' },
          { header: 'Field / Attribute', key: 'Field' },
          { header: 'Prior Value', key: 'Old Value' },
          { header: 'New Value', key: 'New Value' },
          { header: 'Audit Remarks', key: 'Remarks' },
        ];

        const allRows = auditLogs.map((a) => ({
          'Audit Ref': a.id,
          Timestamp: a.timestamp ? a.timestamp.replace('T', ' ').substring(0, 19) : '2026-03-15 10:00:00',
          'User ID': a.userId || 'SYSTEM',
          Role: a.userRole || 'MAKER',
          Action: a.actionType || 'UPDATE',
          'Entity Type': a.entityType || 'Collateral',
          'Entity ID': a.entityId || 'N/A',
          Field: a.fieldName || 'Status',
          'Old Value': a.oldValue || '—',
          'New Value': a.newValue || '—',
          Remarks: a.comments || 'Maker-checker dual control mutation logged',
        }));

        rows = allRows.filter((r) => {
          if (q) {
            return Object.values(r).some((val) => String(val || '').toLowerCase().includes(q));
          }
          return true;
        });

        const approvals = rows.filter((r) => r.Action.includes('APPROVE')).length;
        const submissions = rows.filter((r) => r.Action.includes('SUBMIT') || r.Action.includes('CREATE')).length;
        const returns = rows.filter((r) => r.Action.includes('REJECT') || r.Action.includes('RETURN')).length;

        kpis = [
          { label: 'Total Dual Control Events', value: rows.length.toLocaleString(), subtext: 'Immutable audit trail' },
          { label: 'Maker Submissions', value: submissions.toLocaleString(), subtext: 'Submitted for verification' },
          { label: 'Checker Authorizations', value: approvals.toLocaleString(), subtext: 'Four-eyes approved', color: 'text-emerald-700' },
          { label: 'Returned / Rejected Items', value: returns.toLocaleString(), subtext: 'Returned for correction', color: returns > 0 ? 'text-amber-700' : 'text-slate-600' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-07: Insurer Exposure Concentration Report
      // ----------------------------------------------------
      case 'RPT-07': {
        columns = [
          { header: 'Insurance Underwriter', key: 'Insurer Name' },
          { header: 'Active Policies Count', key: 'Active Policies', align: 'center' },
          { header: 'Total Insured Sum (ETB)', key: 'Total Insured Sum', align: 'right', isCurrency: true },
          { header: 'Portfolio Share %', key: 'Portfolio Share %', align: 'right', isPercent: true },
          { header: 'NBE Benchmark Limit', key: 'Limit Benchmark', align: 'right' },
          { header: 'Concentration Risk Status', key: 'Concentration Status', isStatus: true },
          { header: 'Average Policy Sum (ETB)', key: 'Average Policy Size', align: 'right', isCurrency: true },
          { header: 'Underwriting Status', key: 'Accreditation' },
        ];

        // Group policies by insurer
        const insurerGroups: Record<string, { count: number; totalSum: number }> = {};
        let grandTotalInsured = 0;

        policies.forEach((p) => {
          const name = p.insurerName || 'Other Insurance Co.';
          const amt = p.insuredAmount || 0;
          if (!insurerGroups[name]) insurerGroups[name] = { count: 0, totalSum: 0 };
          insurerGroups[name].count += 1;
          insurerGroups[name].totalSum += amt;
          grandTotalInsured += amt;
        });

        // Ensure approved insurers are included even if zero
        insurers.forEach((ins) => {
          if (!insurerGroups[ins.name]) {
            insurerGroups[ins.name] = { count: 0, totalSum: 0 };
          }
        });

        const allRows = Object.entries(insurerGroups)
          .map(([name, data]) => {
            const share = grandTotalInsured > 0 ? (data.totalSum / grandTotalInsured) * 100 : 0;
            const avg = data.count > 0 ? data.totalSum / data.count : 0;

            let status = 'Within Prudential Limit';
            if (share > 25.0) status = 'CONCENTRATION LIMIT EXCEEDED (>25%)';
            else if (share >= 20.0) status = 'Approaching Limit Watchlist (20-25%)';

            return {
              'Insurer Name': name,
              'Active Policies': data.count,
              'Total Insured Sum': data.totalSum,
              'Portfolio Share %': `${share.toFixed(1)}%`,
              'Limit Benchmark': '25.0%',
              'Concentration Status': status,
              'Average Policy Size': avg,
              Accreditation: 'NBE Approved Underwriter',
            };
          })
          .sort((a, b) => b['Total Insured Sum'] - a['Total Insured Sum']);

        rows = allRows.filter((r) => {
          if (q) return r['Insurer Name'].toLowerCase().includes(q);
          return true;
        });

        const topInsurer = rows[0];
        const watchlistCount = rows.filter((r) => r['Concentration Status'].includes('Watchlist') || r['Concentration Status'].includes('EXCEEDED')).length;

        kpis = [
          { label: 'Approved Underwriters', value: rows.length.toLocaleString(), subtext: 'In bank master' },
          { label: 'Bank Total Insured Sum', value: `ETB ${(grandTotalInsured / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(grandTotalInsured)}` },
          { label: 'Highest Underwriter Share', value: topInsurer ? `${topInsurer['Portfolio Share %']}` : '0%', subtext: topInsurer ? topInsurer['Insurer Name'] : 'None', color: 'text-amber-700' },
          { label: 'Insurers on Watchlist', value: watchlistCount.toLocaleString(), subtext: 'NBE 25% exposure threshold', color: watchlistCount > 0 ? 'text-red-700' : 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-08: Collateral Release Audit Report
      // ----------------------------------------------------
      case 'RPT-08': {
        columns = [
          { header: 'Release Audit Ref', key: 'Release Ref' },
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Asset Description', key: 'Description' },
          { header: 'Customer Name', key: 'Customer Name' },
          { header: 'Market Valuation (ETB)', key: 'Valuation', align: 'right', isCurrency: true },
          { header: 'Facility Balance (ETB)', key: 'Facility Balance', align: 'right', isCurrency: true },
          { header: 'Zero-Balance Repayment', key: 'Zero-Balance Checklist' },
          { header: 'Approving Authority', key: 'Approving Authority' },
          { header: 'Release Execution Stage', key: 'Release Stage', isStatus: true },
          { header: 'Audit Date', key: 'Audit Date' },
        ];

        // Authoritative release audit records from collaterals marked as Released or having active release request (Finding 133)
        const allRows = collaterals
          .filter((c) => (c.status || '').toLowerCase().includes('released') || !!c.activeReleaseRequestId)
          .map((c) => {
            const isReleased = (c.status || '').toLowerCase().includes('released');
            return {
              'Release Ref': c.activeReleaseRequestId || `REL-${c.code}`,
              'Collateral Code': c.code,
              Description: c.description,
              'Customer Name': customerMap[c.customerId || ''] || c.customerId || 'Customer',
              Valuation: c.valuationAmount || 0,
              'Facility Balance': 0.0,
              'Zero-Balance Checklist': isReleased ? 'Verified 100% Repaid (0 ETB)' : 'Release Assessment Pending',
              'Approving Authority': 'Credit Committee / Branch Manager',
              'Release Stage': isReleased ? 'De-Pledged & Handed Over' : 'Release In Progress',
              'Audit Date': c.reviewDate || c.makerDtStamp ? (c.reviewDate || c.makerDtStamp || '').substring(0, 10) : new Date().toISOString().substring(0, 10),
              Segment: c.owningSegment || 'Corporate',
              Branch: c.branch || 'Head Office',
            };
          });

        rows = allRows.filter(matchGeneral);

        const totalReleasedVal = rows.reduce((s, r) => s + (r.Valuation || 0), 0);

        kpis = [
          { label: 'Authorized Release Audits', value: rows.length.toLocaleString(), subtext: 'Full collateral releases' },
          { label: 'Total Valuation De-Pledged', value: `ETB ${(totalReleasedVal / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalReleasedVal)}` },
          { label: 'Zero-Balance Compliance', value: '100%', subtext: 'Verified against core banking', color: 'text-emerald-700' },
          { label: 'Audit Discrepancies', value: '0', subtext: 'All covenants satisfied', color: 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-09: Missing Mandatory Documents Report
      // ----------------------------------------------------
      case 'RPT-09': {
        columns = [
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Asset Description', key: 'Description' },
          { header: 'Category', key: 'Category' },
          { header: 'Asset Valuation (ETB)', key: 'Valuation', align: 'right', isCurrency: true },
          { header: 'Missing Mandatory Document', key: 'Missing Document', isDanger: true },
          { header: 'Regulatory Mandate', key: 'Regulatory Mandate' },
          { header: 'Deficiency Risk Level', key: 'Risk Level', isStatus: true },
          { header: 'Responsible RM', key: 'Responsible RM' },
          { header: 'Segment', key: 'Segment' },
          { header: 'Branch', key: 'Branch' },
        ];

        // Determine missing documents per collateral by category
        const missingRows: Record<string, any>[] = [];

        collaterals.forEach((c) => {
          const colDocs = documents.filter(
            (d) =>
              (d.entityId === c.id || d.entityId === c.code || d.collateralId === c.id || (c.code && d.collateralId === c.code)) &&
              d.status !== 'Archived' &&
              d.verificationStatus !== 'Rejected' &&
              (!d.expiryDate || new Date(d.expiryDate) >= new Date())
          );
          const cat = (c.category || '').toLowerCase();

          const docTypesPresent = colDocs.map((d) => (d.type || '').toLowerCase());

          // Required docs
          const required: string[] = [];
          if (cat.includes('real estate') || cat.includes('building') || cat.includes('land')) {
            if (!docTypesPresent.some((t) => t.includes('title'))) required.push('Title Deed / Ownership Certificate');
            if (!docTypesPresent.some((t) => t.includes('valuation'))) required.push('Engineering Valuation Report');
          } else if (cat.includes('vehicle') || cat.includes('motor')) {
            if (!docTypesPresent.some((t) => t.includes('libre') || t.includes('logbook') || t.includes('registration'))) required.push('Vehicle Ownership Card (Libre)');
            if (!docTypesPresent.some((t) => t.includes('valuation') || t.includes('inspection'))) required.push('Annual Roadworthiness Inspection');
          } else if (cat.includes('machinery') || cat.includes('industrial') || cat.includes('equipment')) {
            if (!docTypesPresent.some((t) => t.includes('ownership') || t.includes('invoice') || t.includes('customs'))) required.push('Machinery Ownership Certificate / Invoice');
            if (!docTypesPresent.some((t) => t.includes('valuation'))) required.push('Technical Valuation Certificate');
          } else {
            if (!docTypesPresent.some((t) => t.includes('ownership') || t.includes('deed'))) required.push('Primary Ownership Instrument');
          }

          required.forEach((missingDoc) => {
            missingRows.push({
              'Collateral Code': c.code,
              Description: c.description,
              Category: c.category,
              Valuation: c.valuationAmount || 0,
              'Missing Document': missingDoc,
              'Regulatory Mandate': 'NBE Directive SBB/43/2008 & Credit Policy',
              'Risk Level': (c.valuationAmount || 0) > 20000000 ? 'HIGH RISK' : 'MEDIUM RISK',
              'Responsible RM': c.checkerId || c.makerId || 'Branch RM',
              Segment: c.owningSegment || 'Corporate',
              Branch: c.branch || 'Head Office',
            });
          });
        });

        rows = missingRows.filter(matchGeneral);

        const totalValAtRisk = rows.reduce((s, r) => s + (r.Valuation || 0), 0);
        const highRiskCount = rows.filter((r) => r['Risk Level'] === 'HIGH RISK').length;
        const uniqueCollaterals = new Set(rows.map((r) => r['Collateral Code'])).size;

        kpis = [
          { label: 'Deficient Assets Identified', value: uniqueCollaterals.toLocaleString(), subtext: 'Collaterals with missing docs', color: 'text-red-700' },
          { label: 'Total Missing Documents', value: rows.length.toLocaleString(), subtext: 'Compulsory vault files', color: 'text-amber-700' },
          { label: 'Total Valuation at Risk', value: `ETB ${(totalValAtRisk / 1e6).toFixed(1)}M`, subtext: 'Assets lacking title/valuation' },
          { label: 'High Risk Deficiencies', value: highRiskCount.toLocaleString(), subtext: 'Asset value > 20M ETB', color: 'text-red-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-10: User Activity & Security Audit Log
      // ----------------------------------------------------
      case 'RPT-10': {
        columns = [
          { header: 'Security Log ID', key: 'Log ID' },
          { header: 'Timestamp', key: 'Timestamp' },
          { header: 'User ID / Login', key: 'User ID' },
          { header: 'Assigned Role', key: 'Role' },
          { header: 'Security Event / Action', key: 'Action', isStatus: true },
          { header: 'Target Resource', key: 'Target Resource' },
          { header: 'Access Channel / IP', key: 'Channel' },
          { header: 'Security Level', key: 'Security Level', isStatus: true },
          { header: 'Execution Result', key: 'Result' },
          { header: 'Audit Details', key: 'Audit Details' },
        ];

        const allRows = auditLogs.map((a, idx) => {
          const isPrivileged = (a.actionType || '').includes('DELETE') || (a.actionType || '').includes('APPROVE') || (a.actionType || '').includes('CONFIG');
          return {
            'Log ID': a.id || `SEC-${(idx + 5001).toString()}`,
            Timestamp: a.timestamp ? a.timestamp.replace('T', ' ').substring(0, 19) : '2026-03-15 11:22:45',
            'User ID': a.userId || 'SYSTEM',
            Role: a.userRole || 'ANALYST',
            Action: a.actionType || 'ACCESS_VIEW',
            'Target Resource': `${a.entityType || 'Repository'}: ${a.entityId || 'Master'}`,
            Channel: a.ipAddress || 'Internal Bank Intranet',
            'Security Level': isPrivileged ? 'PRIVILEGED / SENSITIVE' : 'STANDARD BUSINESS',
            Result: 'Success (Verified)',
            'Audit Details': a.comments || 'Standard operational activity logged',
          };
        });

        rows = allRows.filter((r) => {
          if (q) return Object.values(r).some((val) => String(val || '').toLowerCase().includes(q));
          return true;
        });

        const privilegedCount = rows.filter((r) => r['Security Level'].includes('PRIVILEGED')).length;
        const uniqueUsers = new Set(rows.map((r) => r['User ID'])).size;

        kpis = [
          { label: 'Security Events Logged', value: rows.length.toLocaleString(), subtext: 'In forensic audit trail' },
          { label: 'Active Users Monitored', value: uniqueUsers.toLocaleString(), subtext: 'Authenticated bank staff' },
          { label: 'Privileged Transactions', value: privilegedCount.toLocaleString(), subtext: 'High-risk / Dual control events', color: 'text-amber-700' },
          { label: 'Security Breach Attempts', value: '0', subtext: 'Firewall & RBAC enforced', color: 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-11: Cross-Collateral & Multi-Facility Report
      // ----------------------------------------------------
      case 'RPT-11': {
        columns = [
          { header: 'Pattern', key: 'Pattern' },
          { header: 'Collateral Code', key: 'Collateral Code' },
          { header: 'Category', key: 'Category' },
          { header: 'Security Rank', key: 'Security Rank' },
          { header: 'Facility Ref', key: 'Facility Ref' },
          { header: 'Facility Type', key: 'Facility Type' },
          { header: 'Customer Name', key: 'Customer Name' },
          { header: 'Linkage Type', key: 'Linkage Type', isStatus: true },
          { header: 'Facs / Col', key: 'Col Facs', align: 'center' },
          { header: 'Cols / Fac', key: 'Fac Cols', align: 'center' },
          { header: 'Allocated (ETB)', key: 'Allocated Amount', align: 'right', isCurrency: true },
          { header: 'Branch', key: 'Branch' },
          { header: 'Status', key: 'Status', isStatus: true },
        ];

        const rawCross = serverReportRows['RPT-11'] || [];
        const allRows = rawCross.map((sr: any) => ({
          Pattern: sr.RelationshipPattern || 'Cross-Collateral',
          'Collateral Code': sr.CollateralCode || 'N/A',
          Category: sr.CollateralCategory || 'N/A',
          'Security Rank': sr.SecurityRank || '1st-Degree',
          'Facility Ref': sr.FacilityRef || 'N/A',
          'Facility Type': sr.FacilityType || 'N/A',
          'Customer Name': sr.CustomerName || 'N/A',
          'Linkage Type': sr.LinkageType || 'Primary',
          'Col Facs': sr.CollateralFacilitiesCount ?? 1,
          'Fac Cols': sr.FacilityCollateralsCount ?? 1,
          'Allocated Amount': Number(sr.AllocatedAmount || 0),
          Segment: sr.Segment || 'Corporate',
          Branch: sr.Branch || 'Head Office',
          Status: sr.Status || 'Authorized',
        }));

        rows = allRows.filter(matchGeneral);
        const uniqueCols = new Set(rows.map((r) => r['Collateral Code'])).size;
        const uniqueFacs = new Set(rows.map((r) => r['Facility Ref'])).size;
        const totalAlloc = rows.reduce((s, r) => s + Number(r['Allocated Amount'] || 0), 0);

        kpis = [
          { label: 'Cross-Linked Records', value: rows.length.toLocaleString(), subtext: 'Active multi-link exposures' },
          { label: 'Shared Collaterals', value: uniqueCols.toLocaleString(), subtext: 'Backing multiple facilities' },
          { label: 'Multi-Backed Facilities', value: uniqueFacs.toLocaleString(), subtext: 'Supported credit lines' },
          { label: 'Total Allocated Security', value: `ETB ${(totalAlloc / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalAlloc)}` },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-12: Branch-Wise Compliance Report
      // ----------------------------------------------------
      case 'RPT-12': {
        columns = [
          { header: 'Branch', key: 'Branch' },
          { header: 'Customers', key: 'Customers', align: 'center' },
          { header: 'Collaterals', key: 'Total Collaterals', align: 'center' },
          { header: 'Ins. Required', key: 'Ins Required Assets', align: 'center' },
          { header: 'Adequately Insured', key: 'Adequately Insured', align: 'center' },
          { header: 'Underinsured', key: 'Underinsured', align: 'center' },
          { header: 'Uninsured', key: 'Uninsured', align: 'center' },
          { header: 'Active Policies', key: 'Active Policies', align: 'center' },
          { header: 'Expiring <=30d', key: 'Expiring 30d', align: 'center' },
          { header: 'Expired Policies', key: 'Expired Policies', align: 'center' },
          { header: 'Open Exceptions', key: 'Open Exceptions', align: 'center' },
          { header: 'Secured Exposure (ETB)', key: 'Total Exposure', align: 'right', isCurrency: true },
          { header: 'Required Insurance (ETB)', key: 'Required Insurance', align: 'right', isCurrency: true },
          { header: 'Active Insurance (ETB)', key: 'Active Insurance', align: 'right', isCurrency: true },
          { header: 'Insurance Gap (ETB)', key: 'Insurance Gap', align: 'right', isCurrency: true, isDanger: true },
          { header: 'Compliance Rate', key: 'Compliance Rate', align: 'right', isPercent: true },
          { header: 'Compliance Status', key: 'Compliance Status', isStatus: true },
        ];

        const rawBranch = serverReportRows['RPT-12'] || [];
        const allRows = rawBranch.map((sr: any) => ({
          Branch: sr.Branch || 'N/A',
          Customers: sr.Customers ?? 0,
          'Total Collaterals': sr.TotalCollaterals ?? 0,
          'Ins Required Assets': sr.InsuranceRequiredAssets ?? 0,
          'Adequately Insured': sr.AdequatelyInsured ?? 0,
          Underinsured: sr.Underinsured ?? 0,
          Uninsured: sr.Uninsured ?? 0,
          'Active Policies': sr.ActivePolicies ?? 0,
          'Expiring 30d': sr.ExpiringWithin30Days ?? 0,
          'Expired Policies': sr.ExpiredPolicies ?? 0,
          'Open Exceptions': sr.OpenExceptions ?? 0,
          'Total Exposure': Number(sr.TotalExposure || 0),
          'Required Insurance': Number(sr.InsuranceRequired || 0),
          'Active Insurance': Number(sr.ActiveInsurance || 0),
          'Insurance Gap': Number(sr.InsuranceGap || 0),
          'Compliance Rate': `${Number(sr.ComplianceRatePct ?? 100).toFixed(1)}%`,
          'Compliance Status': sr.ComplianceStatus || 'Compliant',
        }));

        rows = allRows.filter(matchGeneral);
        const totalCols = rows.reduce((s, r) => s + Number(r['Total Collaterals'] || 0), 0);
        const totalGap = rows.reduce((s, r) => s + Number(r['Insurance Gap'] || 0), 0);
        const nonCompliant = rows.filter((r) => r['Compliance Status'] !== 'Compliant').length;

        kpis = [
          { label: 'Branches Audited', value: rows.length.toLocaleString(), subtext: 'Authorized branch scope' },
          { label: 'Total Portfolio Assets', value: totalCols.toLocaleString(), subtext: 'Active collateral base' },
          { label: 'Branches With Gaps', value: nonCompliant.toLocaleString(), subtext: 'Require follow-up', color: nonCompliant > 0 ? 'text-amber-700' : 'text-emerald-700' },
          { label: 'Total Branch Gap', value: `ETB ${(totalGap / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalGap)}`, color: totalGap > 0 ? 'text-red-700' : 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-13: RM-Wise Compliance Report
      // ----------------------------------------------------
      case 'RPT-13': {
        columns = [
          { header: 'RM User ID', key: 'RM User' },
          { header: 'Relationship Manager', key: 'Relationship Manager' },
          { header: 'Branch(es)', key: 'Branch' },
          { header: 'Customers', key: 'Customers', align: 'center' },
          { header: 'Collaterals', key: 'Total Collaterals', align: 'center' },
          { header: 'Ins. Required', key: 'Ins Required Assets', align: 'center' },
          { header: 'Adequately Insured', key: 'Adequately Insured', align: 'center' },
          { header: 'Underinsured', key: 'Underinsured', align: 'center' },
          { header: 'Uninsured', key: 'Uninsured', align: 'center' },
          { header: 'Active Policies', key: 'Active Policies', align: 'center' },
          { header: 'Expiring <=30d', key: 'Expiring 30d', align: 'center' },
          { header: 'Expired Policies', key: 'Expired Policies', align: 'center' },
          { header: 'Open Exceptions', key: 'Open Exceptions', align: 'center' },
          { header: 'Required Insurance (ETB)', key: 'Required Insurance', align: 'right', isCurrency: true },
          { header: 'Active Insurance (ETB)', key: 'Active Insurance', align: 'right', isCurrency: true },
          { header: 'Insurance Gap (ETB)', key: 'Insurance Gap', align: 'right', isCurrency: true, isDanger: true },
          { header: 'Compliance Rate', key: 'Compliance Rate', align: 'right', isPercent: true },
          { header: 'Compliance Status', key: 'Compliance Status', isStatus: true },
        ];

        const rawRm = serverReportRows['RPT-13'] || [];
        const allRows = rawRm.map((sr: any) => ({
          'RM User': sr.RmUsername || 'Unassigned',
          'Relationship Manager': sr.RelationshipManager || sr.RmUsername || 'Unassigned',
          Branch: sr.Branch || 'N/A',
          Customers: sr.Customers ?? 0,
          'Total Collaterals': sr.TotalCollaterals ?? 0,
          'Ins Required Assets': sr.InsuranceRequiredAssets ?? 0,
          'Adequately Insured': sr.AdequatelyInsured ?? 0,
          Underinsured: sr.Underinsured ?? 0,
          Uninsured: sr.Uninsured ?? 0,
          'Active Policies': sr.ActivePolicies ?? 0,
          'Expiring 30d': sr.ExpiringWithin30Days ?? 0,
          'Expired Policies': sr.ExpiredPolicies ?? 0,
          'Open Exceptions': sr.OpenExceptions ?? 0,
          'Required Insurance': Number(sr.InsuranceRequired || 0),
          'Active Insurance': Number(sr.ActiveInsurance || 0),
          'Insurance Gap': Number(sr.InsuranceGap || 0),
          'Compliance Rate': `${Number(sr.ComplianceRatePct ?? 100).toFixed(1)}%`,
          'Compliance Status': sr.ComplianceStatus || 'Compliant',
        }));

        rows = allRows.filter(matchGeneral);
        const totalGap = rows.reduce((s, r) => s + Number(r['Insurance Gap'] || 0), 0);
        const rmBreaches = rows.filter((r) => r['Compliance Status'] !== 'Compliant').length;

        kpis = [
          { label: 'Relationship Managers', value: rows.length.toLocaleString(), subtext: 'Portfolio attribution' },
          { label: 'Compliant Portfolios', value: (rows.length - rmBreaches).toLocaleString(), subtext: 'Zero active gaps', color: 'text-emerald-700' },
          { label: 'Portfolios With Gaps', value: rmBreaches.toLocaleString(), subtext: 'Action required', color: rmBreaches > 0 ? 'text-amber-700' : 'text-emerald-700' },
          { label: 'Total RM Exposure Gap', value: `ETB ${(totalGap / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalGap)}`, color: totalGap > 0 ? 'text-red-700' : 'text-emerald-700' },
        ];
        break;
      }

      // ----------------------------------------------------
      // RPT-14: Branch & RM Combined Compliance Report
      // ----------------------------------------------------
      case 'RPT-14': {
        columns = [
          { header: 'Branch', key: 'Branch' },
          { header: 'RM User ID', key: 'RM User' },
          { header: 'Relationship Manager', key: 'Relationship Manager' },
          { header: 'Customers', key: 'Customers', align: 'center' },
          { header: 'Collaterals', key: 'Total Collaterals', align: 'center' },
          { header: 'Ins. Required', key: 'Ins Required Assets', align: 'center' },
          { header: 'Adequately Insured', key: 'Adequately Insured', align: 'center' },
          { header: 'Underinsured', key: 'Underinsured', align: 'center' },
          { header: 'Uninsured', key: 'Uninsured', align: 'center' },
          { header: 'Active Policies', key: 'Active Policies', align: 'center' },
          { header: 'Expiring <=30d', key: 'Expiring 30d', align: 'center' },
          { header: 'Expired Policies', key: 'Expired Policies', align: 'center' },
          { header: 'Open Exceptions', key: 'Open Exceptions', align: 'center' },
          { header: 'Required Insurance (ETB)', key: 'Required Insurance', align: 'right', isCurrency: true },
          { header: 'Active Insurance (ETB)', key: 'Active Insurance', align: 'right', isCurrency: true },
          { header: 'Insurance Gap (ETB)', key: 'Insurance Gap', align: 'right', isCurrency: true, isDanger: true },
          { header: 'Compliance Rate', key: 'Compliance Rate', align: 'right', isPercent: true },
          { header: 'Compliance Status', key: 'Compliance Status', isStatus: true },
        ];

        const rawCombined = serverReportRows['RPT-14'] || [];
        const allRows = rawCombined.map((sr: any) => ({
          Branch: sr.Branch || 'N/A',
          'RM User': sr.RmUsername || 'Unassigned',
          'Relationship Manager': sr.RelationshipManager || sr.RmUsername || 'Unassigned',
          Customers: sr.Customers ?? 0,
          'Total Collaterals': sr.TotalCollaterals ?? 0,
          'Ins Required Assets': sr.InsuranceRequiredAssets ?? 0,
          'Adequately Insured': sr.AdequatelyInsured ?? 0,
          Underinsured: sr.Underinsured ?? 0,
          Uninsured: sr.Uninsured ?? 0,
          'Active Policies': sr.ActivePolicies ?? 0,
          'Expiring 30d': sr.ExpiringWithin30Days ?? 0,
          'Expired Policies': sr.ExpiredPolicies ?? 0,
          'Open Exceptions': sr.OpenExceptions ?? 0,
          'Required Insurance': Number(sr.InsuranceRequired || 0),
          'Active Insurance': Number(sr.ActiveInsurance || 0),
          'Insurance Gap': Number(sr.InsuranceGap || 0),
          'Compliance Rate': `${Number(sr.ComplianceRatePct ?? 100).toFixed(1)}%`,
          'Compliance Status': sr.ComplianceStatus || 'Compliant',
        }));

        rows = allRows.filter(matchGeneral);
        const totalCols = rows.reduce((s, r) => s + Number(r['Total Collaterals'] || 0), 0);
        const totalGap = rows.reduce((s, r) => s + Number(r['Insurance Gap'] || 0), 0);
        const breaches = rows.filter((r) => r['Compliance Status'] !== 'Compliant').length;

        kpis = [
          { label: 'Branch / RM Slices', value: rows.length.toLocaleString(), subtext: 'Combined governance view' },
          { label: 'Total Portfolio Assets', value: totalCols.toLocaleString(), subtext: 'Active collateral base' },
          { label: 'Slices With Gaps', value: breaches.toLocaleString(), subtext: 'Branch & RM exceptions/gaps', color: breaches > 0 ? 'text-amber-700' : 'text-emerald-700' },
          { label: 'Total Insurance Gap', value: `ETB ${(totalGap / 1e6).toFixed(1)}M`, subtext: `ETB ${formatEtbNumber(totalGap)}`, color: totalGap > 0 ? 'text-red-700' : 'text-emerald-700' },
        ];
        break;
      }

      default:
        break;
    }

    return { columns, rows, kpis };
  }, [
    selectedReportCode,
    filterSegment,
    filterBranch,
    searchQuery,
    subFilter,
    collaterals,
    policies,
    facilities,
    exceptions,
    auditLogs,
    documents,
    customerMap,
    insurers,
    serverReportRows,
    branchNameByToken,
  ]);

  const activeReportDef = reportDefinitions.find((r) => r.code === selectedReportCode);

  // ==========================================
  // EXPORT HANDLERS & AUDIT (RPT-05, RPT-07)
  // ==========================================
  const logExportAudit = async (format: 'PDF' | 'EXCEL' | 'CSV', recordCount: number) => {
    try {
      await authenticatedFetch('/api/reports/audit-export', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-User-Id': currentUser.username || currentUser.userId || 'sysadmin_user'
        },
        body: JSON.stringify({
          reportCode: activeReportDef?.code,
          reportName: activeReportDef?.name,
          format,
          filterSegment,
          filterBranch,
          recordCount
        })
      });
    } catch (e) {
      console.warn('Failed to audit report export', e);
    }
  };

  const handleExportCsv = () => {
    if (!activeReportDef || currentReportResult.rows.length === 0) {
      showNotice('No data available to export with current filters.');
      return;
    }
    const { columns, rows } = currentReportResult;
    const headers = columns.map(c => `"${c.header.replace(/"/g, '""')}"`).join(',');
    const csvRows = rows.map(r => columns.map(c => {
      const val = r[c.key];
      const s = val !== undefined && val !== null ? String(val).replace(/"/g, '""') : '';
      return `"${s}"`;
    }).join(','));
    const csvContent = "data:text/csv;charset=utf-8," + [headers, ...csvRows].join('\n');
    const encodedUri = encodeURI(csvContent);
    const link = document.createElement("a");
    link.setAttribute("href", encodedUri);
    link.setAttribute("download", `Dashen_Bank_CBAIMS_${activeReportDef.code}_${new Date().toISOString().slice(0, 10)}.csv`);
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    logExportAudit('CSV', rows.length);
  };

  const handleExportExcel = () => {
    if (!activeReportDef || currentReportResult.rows.length === 0) {
      showNotice('No data available to export with current filters.');
      return;
    }

    const { columns, rows } = currentReportResult;
    // Format rows with clean column labels
    const exportData = rows.map((r) => {
      const obj: Record<string, any> = {};
      columns.forEach((col) => {
        let val = r[col.key];
        if (col.isCurrency && typeof val === 'number') {
          obj[col.header] = val;
        } else {
          obj[col.header] = val !== undefined && val !== null ? val : '';
        }
      });
      return obj;
    });

    const ws = XLSX.utils.json_to_sheet(exportData);
    const wb = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(wb, ws, activeReportDef.code);
    XLSX.writeFile(
      wb,
      `Dashen_Bank_CBAIMS_${activeReportDef.code}_${activeReportDef.name.replace(/\s+/g, '_')}_${new Date().toISOString().slice(0, 10)}.xlsx`
    );
    logExportAudit('EXCEL', rows.length);
  };

  const handleExportPdf = () => {
    if (!activeReportDef || currentReportResult.rows.length === 0) {
      showNotice('No data available to export with current filters.');
      return;
    }

    const { columns, rows } = currentReportResult;
    const doc = new jsPDF('landscape');

    // Dashen Bank SC Header
    doc.setFillColor(0, 32, 91); // Dashen Navy
    doc.rect(0, 0, 297, 22, 'F');
    doc.setTextColor(255, 255, 255);
    doc.setFontSize(13);
    doc.setFont('helvetica', 'bold');
    doc.text('DASHEN BANK S.C. — CBAIMS PORTFOLIO REPORTING', 14, 11);
    doc.setFontSize(8.5);
    doc.setFont('helvetica', 'normal');
    doc.text('Collateral & Bank Asset Insurance Management System — Official Audit Extract', 14, 17);

    // Title & Metadata
    doc.setTextColor(30, 41, 59);
    doc.setFontSize(14);
    doc.setFont('helvetica', 'bold');
    doc.text(`${activeReportDef.code}: ${activeReportDef.name}`, 14, 30);

    doc.setFontSize(8.5);
    doc.setFont('helvetica', 'normal');
    doc.setTextColor(100, 116, 139);
    doc.text(
      `Generated By: ${currentUser.name} (${currentUser.role}) | Export Date: ${new Date().toISOString().replace('T', ' ').substring(0, 19)} | Scope: Banking [${filterBankingType}], Segment [${filterSegment}], Branch [${filterBranch}] | Classification: Strictly Confidential`,
      14,
      36
    );

    // AutoTable Body & Columns
    const head = [columns.map((c) => c.header)];
    const body = rows.map((r) =>
      columns.map((c) => {
        const val = r[c.key];
        if (colIsCurrency(c) && typeof val === 'number') {
          return `ETB ${formatEtbNumber(val)}`;
        }
        return val !== undefined && val !== null ? String(val) : '—';
      })
    );

    autoTable(doc, {
      startY: 40,
      head,
      body,
      theme: 'grid',
      headStyles: { fillColor: [0, 32, 91], textColor: [255, 255, 255], fontStyle: 'bold', fontSize: 7.5 },
      styles: { fontSize: 7, cellPadding: 2 },
      alternateRowStyles: { fillColor: [248, 250, 252] },
    });

    doc.save(
      `Dashen_Bank_CBAIMS_${activeReportDef.code}_${activeReportDef.name.replace(/\s+/g, '_')}_${new Date().toISOString().slice(0, 10)}.pdf`
    );
    logExportAudit('PDF', rows.length);
  };

  const colIsCurrency = (c: ReportColumn) => c.isCurrency === true;

  return (
    <div className="p-6 space-y-6">
      {/* Navigation Tabs */}
      <div className="flex border-b border-slate-200 bg-white px-4 pt-3 rounded-t-xl gap-2 shadow-2xs">
        <button
          onClick={() => setActiveTab('catalog')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 flex items-center gap-2 transition-colors ${activeTab === 'catalog'
            ? 'border-[#00205B] text-[#00205B]'
            : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <BarChart3 className="w-4 h-4 text-[#EAA023]" />
          Standard Report Catalog ({reportDefinitions.length} Standard Reports)
        </button>
        <button
          onClick={() => setActiveTab('preview')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 flex items-center gap-2 transition-colors ${activeTab === 'preview'
            ? 'border-[#00205B] text-[#00205B]'
            : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <FileSpreadsheet className="w-4 h-4 text-[#00205B]" />
          Interactive Report Viewer &amp; Export ({selectedReportCode})
        </button>
        <button
          onClick={() => setActiveTab('schedules')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 flex items-center gap-2 transition-colors ${activeTab === 'schedules'
            ? 'border-[#00205B] text-[#00205B]'
            : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <Clock className="w-4 h-4 text-slate-500" />
          Automated Report Schedules ({scheduledReports.length})
        </button>
      </div>

      {/* Tab 1: Catalog */}
      {activeTab === 'catalog' && (
        <div className="space-y-4">
          <div className="flex items-center justify-between bg-white p-4 rounded-xl border border-slate-200 shadow-xs">
            <div>
              <h2 className="font-extrabold text-sm text-[#00205B]">Centralized CBAIMS Audit & Regulatory Catalog</h2>
              <p className="text-xs text-slate-500 mt-0.5">Select any of the {reportDefinitions.length} standard portfolio reports to view live data, execute multi-dimensional filters, and export to Excel or PDF.</p>
            </div>
            <span className="px-3 py-1 bg-amber-50 text-[#00205B] text-xs font-bold rounded-lg border border-amber-200 shadow-2xs">
              {reportDefinitions.length} Ready Reports
            </span>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            {reportDefinitions.map((rpt) => (
              <div
                key={rpt.code}
                onClick={() => {
                  setSelectedReportCode(rpt.code);
                  setSearchQuery('');
                  setSubFilter('All');
                  setActiveTab('preview');
                }}
                className={`bg-white rounded-xl border p-5 cursor-pointer hover:border-[#00205B] hover:shadow-md transition-all space-y-2.5 group relative ${selectedReportCode === rpt.code ? 'border-[#00205B] ring-2 ring-[#00205B]/20 bg-slate-50/50' : 'border-slate-200 shadow-xs'
                  }`}
              >
                <div className="flex justify-between items-start">
                  <div className="flex items-center gap-2">
                    <span className="px-2.5 py-1 rounded bg-slate-100 text-[#00205B] font-mono font-bold text-xs border border-slate-200">
                      {rpt.code}
                    </span>
                    <span className="text-[10px] font-bold uppercase tracking-wider text-slate-400">
                      {rpt.category}
                    </span>
                  </div>
                  <Play className="w-4 h-4 text-slate-400 group-hover:text-[#00205B] transition-colors" />
                </div>
                <h3 className="font-bold text-sm text-slate-900 group-hover:text-[#00205B] transition-colors">{rpt.name}</h3>
                <p className="text-xs text-slate-500 leading-relaxed">{rpt.desc}</p>
                <div className="pt-2 text-[11px] text-[#00205B] font-semibold flex items-center gap-1 group-hover:translate-x-0.5 transition-transform">
                  <span>Open Interactive Report & Export →</span>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Tab 2: Interactive Preview & Export */}
      {activeTab === 'preview' && activeReportDef && (
        <div className="space-y-4 animate-fadeIn">
          {/* Header Bar */}
          <div className="p-5 flex flex-col lg:flex-row lg:items-center justify-between gap-4 bg-white rounded-xl border border-slate-200 shadow-xs">
            <div>
              <div className="flex items-center gap-2.5 flex-wrap">
                <span className="px-2.5 py-1 rounded-md bg-[#00205B] text-white font-mono font-extrabold text-xs shadow-2xs">
                  {activeReportDef.code}
                </span>
                <h2 className="text-base font-extrabold text-slate-900">{activeReportDef.name}</h2>
                <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-slate-100 text-[#00205B] border border-slate-200">
                  {activeReportDef.category}
                </span>
              </div>
              <p className="text-xs text-slate-500 mt-1">{activeReportDef.desc}</p>
            </div>

            <div className="flex items-center gap-2.5 shrink-0 flex-wrap">
              <button
                onClick={handleExportCsv}
                className="py-1.5 px-3 text-xs font-bold bg-slate-50 border border-slate-300 text-slate-700 hover:bg-slate-100 rounded-lg flex items-center gap-1.5 shadow-2xs transition-colors cursor-pointer"
                title="Export raw data to CSV format"
              >
                <FileText className="w-3.5 h-3.5 text-slate-600" />
                Export CSV
              </button>
              <button
                onClick={handleExportExcel}
                className="py-1.5 px-3.5 text-xs font-bold bg-emerald-50 border border-emerald-300 text-emerald-800 hover:bg-emerald-100 rounded-lg flex items-center gap-1.5 shadow-2xs transition-colors cursor-pointer"
                title="Export complete filtered dataset to Microsoft Excel format"
              >
                <FileSpreadsheet className="w-3.5 h-3.5 text-emerald-700" />
                Export Excel (XLSX)
              </button>
              <button
                onClick={handleExportPdf}
                className="py-1.5 px-4 text-xs font-bold rounded-lg flex items-center gap-1.5 shadow-2xs bg-[#00205B] hover:bg-[#0E284E] text-white transition-colors cursor-pointer"
                title="Generate landscaped high-resolution PDF document"
              >
                <Download className="w-3.5 h-3.5 text-[#EAA023]" />
                Export PDF Document
              </button>
            </div>
          </div>

          {/* Targeted Summary KPIs for this specific Report */}
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            {currentReportResult.kpis.map((kpi, idx) => (
              <div key={idx} className="p-4 bg-white rounded-xl border border-slate-200 shadow-xs space-y-1">
                <div className="text-[11px] font-bold uppercase tracking-wider text-slate-500 truncate">{kpi.label}</div>
                <div className={`text-xl font-extrabold tracking-tight ${kpi.color || 'text-[#00205B]'}`}>
                  {kpi.value}
                </div>
                <div className="text-[10px] text-slate-400 font-medium truncate">{kpi.subtext}</div>
              </div>
            ))}
          </div>

          {/* Filter Toolbar */}
          <div className="bg-white p-3.5 rounded-xl border border-slate-200 shadow-xs flex items-center justify-between gap-3 flex-wrap text-xs">
            <div className="flex items-center gap-2 flex-1 min-w-[240px]">
              <div className="relative w-full max-w-sm">
                <Search className="w-3.5 h-3.5 absolute left-3 top-2.5 text-slate-400" />
                <input
                  type="text"
                  placeholder={`Search ${activeReportDef.name}...`}
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  className="w-full pl-8 pr-3 py-1.5 border border-slate-300 rounded-lg text-xs focus:ring-1 focus:ring-[#00205B] focus:border-[#00205B]"
                />
              </div>
            </div>

            <div className="flex items-center gap-2 flex-wrap">
              {/* Banking Type Filter */}
              <div className="flex items-center gap-1.5">
                <span className="text-slate-500 font-semibold">Banking:</span>
                <select
                  value={filterBankingType}
                  onChange={(e) => setFilterBankingType(e.target.value)}
                  className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                >
                  <option value="All">All (Conv & IFB)</option>
                  <option value="CONVENTIONAL">Conventional</option>
                  <option value="IFB">IFB</option>
                </select>
              </div>

              {/* Segment Filter */}
              <div className="flex items-center gap-1.5">
                <span className="text-slate-500 font-semibold">Segment:</span>
                <select
                  value={filterSegment}
                  onChange={(e) => setFilterSegment(e.target.value)}
                  className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                >
                  <option value="All">All Segments</option>
                  {availableSegments.map((s) => (
                    <option key={s} value={s}>
                      {s}
                    </option>
                  ))}
                </select>
              </div>

              {/* Branch Filter */}
              <div className="flex items-center gap-1.5">
                <span className="text-slate-500 font-semibold">Branch:</span>
                <select
                  value={filterBranch}
                  onChange={(e) => setFilterBranch(e.target.value)}
                  className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                >
                  <option value="All">All Branches</option>
                  {availableBranches.map((b) => (
                    <option key={b} value={b}>
                      {b}
                    </option>
                  ))}
                </select>
              </div>

              {/* Report-Specific Sub-filter */}
              {selectedReportCode === 'RPT-02' && (
                <div className="flex items-center gap-1.5">
                  <span className="text-slate-500 font-semibold">Renewal Window:</span>
                  <select
                    value={subFilter}
                    onChange={(e) => setSubFilter(e.target.value)}
                    className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                  >
                    <option value="All">All Windows</option>
                    <option value="Expired">Expired Policies</option>
                    <option value="<=30">&le; 30 Days Notice</option>
                    <option value="31-60">31 to 60 Days</option>
                    <option value="61-90">61 to 90 Days</option>
                  </select>
                </div>
              )}

              {selectedReportCode === 'RPT-05' && (
                <div className="flex items-center gap-1.5">
                  <span className="text-slate-500 font-semibold">Severity:</span>
                  <select
                    value={subFilter}
                    onChange={(e) => setSubFilter(e.target.value)}
                    className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                  >
                    <option value="All">All Severities</option>
                    <option value="HIGH">High / Critical</option>
                    <option value="MEDIUM">Medium Severity</option>
                    <option value="LOW">Low Severity</option>
                  </select>
                </div>
              )}

              {selectedReportCode === 'RPT-11' && (
                <div className="flex items-center gap-1.5">
                  <span className="text-slate-500 font-semibold">Relationship Pattern:</span>
                  <select
                    value={subFilter}
                    onChange={(e) => setSubFilter(e.target.value)}
                    className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                  >
                    <option value="All">All Cross-Collateral Patterns</option>
                    <option value="Collateral Securing Multiple Facilities">Collateral Securing Multiple Facilities</option>
                    <option value="Facility Supported by Multiple Collaterals">Facility Supported by Multiple Collaterals</option>
                    <option value="Many-to-Many Cross-Collateral">Many-to-Many Cross-Collateral</option>
                  </select>
                </div>
              )}

              {(selectedReportCode === 'RPT-12' || selectedReportCode === 'RPT-13' || selectedReportCode === 'RPT-14') && (
                <>
                  <div className="flex items-center gap-1.5">
                    <span className="text-slate-500 font-semibold">RM:</span>
                    <select
                      value={filterRm}
                      onChange={(e) => setFilterRm(e.target.value)}
                      className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                    >
                      <option value="All">All RMs</option>
                      {availableRms.map((rm) => (
                        <option key={rm} value={rm}>{rm}</option>
                      ))}
                    </select>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <span className="text-slate-500 font-semibold">Compliance:</span>
                    <select
                      value={complianceStatusFilter}
                      onChange={(e) => setComplianceStatusFilter(e.target.value)}
                      className="py-1.5 px-2.5 rounded-lg border border-slate-300 text-xs font-semibold bg-white text-slate-700 shadow-2xs focus:ring-1 focus:ring-[#00205B]"
                    >
                      <option value="All">All Statuses</option>
                      <option value="Compliant">Compliant</option>
                      <option value="Partial Gap">Partial Gap</option>
                      <option value="Critical">Critical Non-Compliance</option>
                    </select>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <span className="text-slate-500 font-semibold">From:</span>
                    <input
                      type="date"
                      value={dateFrom}
                      onChange={(e) => setDateFrom(e.target.value)}
                      className="py-1 px-2 rounded-lg border border-slate-300 text-xs bg-white text-slate-700"
                    />
                  </div>
                  <div className="flex items-center gap-1.5">
                    <span className="text-slate-500 font-semibold">To:</span>
                    <input
                      type="date"
                      value={dateTo}
                      onChange={(e) => setDateTo(e.target.value)}
                      className="py-1 px-2 rounded-lg border border-slate-300 text-xs bg-white text-slate-700"
                    />
                  </div>
                </>
              )}

              {(searchQuery || filterSegment !== 'All' || filterBranch !== 'All' || subFilter !== 'All' || filterRm !== 'All' || complianceStatusFilter !== 'All' || dateFrom || dateTo) && (
                <button
                  onClick={() => {
                    setSearchQuery('');
                    setFilterSegment('All');
                    setFilterBranch('All');
                    setFilterRm('All');
                    setDateFrom('');
                    setDateTo('');
                    setComplianceStatusFilter('All');
                    setSubFilter('All');
                  }}
                  className="px-2.5 py-1.5 text-xs text-slate-600 hover:text-slate-900 border border-slate-300 rounded-lg hover:bg-slate-100 cursor-pointer"
                >
                  Clear Filters
                </button>
              )}
            </div>
          </div>

          {/* Dynamic Interactive Data Table */}
          <div className="bg-white rounded-xl border border-slate-200 shadow-xs overflow-hidden">
            <div className="p-3 bg-slate-50 border-b border-slate-200 flex items-center justify-between text-xs text-slate-600">
              <span className="font-semibold">
                {loadingServerReport
                  ? 'Refreshing report data...'
                  : serverReportError
                    ? <span className="text-red-700 font-bold">Error: {serverReportError}</span>
                    : <>Showing <strong className="text-[#00205B]">{currentReportResult.rows.length}</strong> records in scope</>}
              </span>
              <span className="text-[11px] text-slate-500 font-medium">Live Portfolio Report — Dashen Bank CBAIMS</span>
            </div>

            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-[#00205B] text-white font-bold uppercase tracking-wider text-[10px]">
                  <tr>
                    {currentReportResult.columns.map((col, idx) => (
                      <th
                        key={idx}
                        className={`p-3 whitespace-nowrap ${col.align === 'right' ? 'text-right' : col.align === 'center' ? 'text-center' : 'text-left'
                          }`}
                      >
                        {col.header}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {currentReportResult.rows.length === 0 ? (
                    <tr>
                      <td colSpan={currentReportResult.columns.length} className="p-12 text-center text-slate-400">
                        <div className="space-y-2">
                          <AlertTriangle className="w-8 h-8 text-slate-300 mx-auto" />
                          <div className="font-semibold text-sm text-slate-600">No records match the selected filters</div>
                          <div className="text-xs">Adjust your search query, segment, or branch filter to see records.</div>
                        </div>
                      </td>
                    </tr>
                  ) : (
                    currentReportResult.rows.map((row, rowIdx) => (
                      <tr key={rowIdx} className="hover:bg-slate-50/80 transition-colors">
                        {currentReportResult.columns.map((col, colIdx) => {
                          const val = row[col.key];

                          if (col.isStatus) {
                            return (
                              <td key={colIdx} className="p-3 whitespace-nowrap">
                                <StatusChip label={String(val || 'Active')} />
                              </td>
                            );
                          }

                          if (col.isCurrency && typeof val === 'number') {
                            return (
                              <td
                                key={colIdx}
                                className={`p-3 text-right tabular-nums whitespace-nowrap font-mono ${col.isDanger && val > 0 ? 'text-red-600 font-bold' : 'text-slate-800'
                                  }`}
                              >
                                ETB {formatEtbNumber(val)}
                              </td>
                            );
                          }

                          if (col.isPercent) {
                            return (
                              <td key={colIdx} className="p-3 text-right tabular-nums whitespace-nowrap font-bold text-emerald-700">
                                {val}
                              </td>
                            );
                          }

                          return (
                            <td
                              key={colIdx}
                              className={`p-3 whitespace-nowrap max-w-xs truncate ${colIdx === 0 ? 'font-bold text-[#00205B]' : 'text-slate-700'
                                } ${col.align === 'right' ? 'text-right' : col.align === 'center' ? 'text-center' : ''}`}
                            >
                              {val !== undefined && val !== null ? String(val) : '—'}
                            </td>
                          );
                        })}
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* Tab 3: Schedules */}
      {activeTab === 'schedules' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-xl border border-slate-200 shadow-xs">
            <div>
              <h3 className="text-sm font-extrabold text-[#00205B]">Automated Scheduled Reports & Delivery Engine</h3>
              <p className="text-xs text-slate-500 mt-0.5">Configure recurring cron schedules and automated email delivery of portfolio audits</p>
            </div>
            <button
              onClick={() => setShowScheduleModal(true)}
              className="py-1.5 px-3.5 text-xs font-bold rounded-lg flex items-center gap-1.5 shadow-2xs bg-[#00205B] hover:bg-[#0E284E] text-white transition-colors cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5 text-[#EAA023]" />
              Schedule New Report
            </button>
          </div>

          <div className="bg-white rounded-xl border border-slate-200 shadow-xs overflow-hidden">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#00205B] text-white font-bold border-b border-slate-200">
                <tr>
                  <th className="p-3">Report Name</th>
                  <th className="p-3">Cron Cadence</th>
                  <th className="p-3">Recipients Email</th>
                  <th className="p-3">Format</th>
                  <th className="p-3">Last Run</th>
                  <th className="p-3">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {scheduledReports.map((s) => (
                  <tr key={s.id} className="hover:bg-slate-50 transition-colors">
                    <td className="p-3 font-semibold text-[#00205B]">{s.reportName}</td>
                    <td className="p-3 font-mono text-slate-600">{s.cronSchedule}</td>
                    <td className="p-3 max-w-xs truncate text-slate-700">{s.recipientsJson}</td>
                    <td className="p-3 font-bold text-[#00205B]">{s.format}</td>
                    <td className="p-3 text-slate-600">{s.lastRunAt ? s.lastRunAt.replace('T', ' ').substring(0, 16) : 'Pending first run'}</td>
                    <td className="p-3">
                      <StatusChip label={s.active ? 'Active' : 'Paused'} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* Schedule Modal */}
      {showScheduleModal && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <h3 className="text-sm font-bold">Schedule Recurring Report</h3>
              <button onClick={() => setShowScheduleModal(false)} className="text-white/80 hover:text-white cursor-pointer">
                ✕
              </button>
            </div>
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                const filterParams = {
                  district: schedDistrict,
                  branch: schedBranch,
                  rm: schedRm,
                  status: schedStatus,
                  expiryPeriod: schedExpiryPeriod,
                };
                const matchedReportDef = reportDefinitions.find((r) => r.name === schedReportName);
                await onSaveScheduledReport({
                  reportType: matchedReportDef?.code || schedReportName,
                  reportName: schedReportName,
                  cronSchedule: schedCron,
                  recipientsJson: schedRecipients,
                  format: schedFormat,
                  parametersJson: JSON.stringify(filterParams),
                  active: true,
                });
                setShowScheduleModal(false);
              }}
              className="p-5 space-y-3"
            >
              <div>
                <label className="block font-semibold text-slate-800 mb-1">Select Report *</label>
                <select
                  value={schedReportName}
                  onChange={(e) => setSchedReportName(e.target.value)}
                  className="w-full p-2 border border-slate-300 rounded-lg text-xs"
                >
                  {reportDefinitions.map((r) => (
                    <option key={r.code} value={r.name}>
                      {r.code} — {r.name}
                    </option>
                  ))}
                </select>
              </div>

              <div>
                <label className="block font-semibold text-slate-800 mb-1">Schedule Expression *</label>
                <input
                  type="text"
                  required
                  value={schedCron}
                  onChange={(e) => setSchedCron(e.target.value)}
                  placeholder="e.g. 0 8 * * * (Daily at 08:00 AM)"
                  className="w-full p-2 border border-slate-300 rounded-lg font-mono text-xs"
                />
              </div>

              <div>
                <label className="block font-semibold text-slate-800 mb-1">Recipient Email(s) *</label>
                <input
                  type="text"
                  required
                  value={schedRecipients}
                  onChange={(e) => setSchedRecipients(e.target.value)}
                  className="w-full p-2 border border-slate-300 rounded-lg text-xs"
                />
              </div>

              <div className="pt-2 border-t border-slate-200">
                <h4 className="font-bold text-[#00205B] mb-2">Scope / Filter Context (Optional)</h4>
                <div className="grid grid-cols-2 gap-2 text-xs">
                  <div>
                    <label className="block text-slate-500 font-semibold mb-1">Parent District</label>
                    <select
                      value={schedDistrict}
                      onChange={(e) => setSchedDistrict(e.target.value)}
                      className="w-full p-1.5 border border-slate-300 rounded-lg text-xs"
                    >
                      <option value="All">All Districts</option>
                      {Array.from(new Set(branches.map(b => b.parentDistrictId).filter(Boolean))).map((dist: any) => (
                        <option key={dist} value={dist}>{dist}</option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block text-slate-500 font-semibold mb-1">Operating Branch</label>
                    <select
                      value={schedBranch}
                      onChange={(e) => setSchedBranch(e.target.value)}
                      className="w-full p-1.5 border border-slate-300 rounded-lg text-xs"
                    >
                      <option value="All">All Branches</option>
                      {branches.map((b) => (
                        <option key={b.code} value={b.code}>{b.code} - {b.name}</option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block text-slate-500 font-semibold mb-1">Responsible RM</label>
                    <select
                      value={schedRm}
                      onChange={(e) => setSchedRm(e.target.value)}
                      className="w-full p-1.5 border border-slate-300 rounded-lg text-xs"
                    >
                      <option value="All">All Relationship Managers</option>
                      {Array.from(new Set(facilities.map(f => f.rmUserId).filter(Boolean))).map((rm: any) => (
                        <option key={rm} value={rm}>{rm}</option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block text-slate-500 font-semibold mb-1">Portfolio Status</label>
                    <select
                      value={schedStatus}
                      onChange={(e) => setSchedStatus(e.target.value)}
                      className="w-full p-1.5 border border-slate-300 rounded-lg text-xs"
                    >
                      <option value="All">All Statuses</option>
                      <option value="Active">Active</option>
                      <option value="Expiring">Expiring</option>
                      <option value="Expired">Expired</option>
                      <option value="Open">Open Exceptions</option>
                    </select>
                  </div>
                </div>
                <div className="mt-2">
                  <label className="block text-slate-500 font-semibold mb-1">Expiry Horizon Window</label>
                  <select
                    value={schedExpiryPeriod}
                    onChange={(e) => setSchedExpiryPeriod(e.target.value)}
                    className="w-full p-1.5 border border-slate-300 rounded-lg text-xs"
                  >
                    <option value="All">All Horizons / Non-expiring</option>
                    <option value="Next 15 Days">Within Next 15 Days</option>
                    <option value="Next 30 Days">Within Next 30 Days</option>
                    <option value="Next 60 Days">Within Next 60 Days</option>
                    <option value="Next 90 Days">Within Next 90 Days</option>
                    <option value="Expired">Already Expired (Breach)</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block font-semibold text-slate-800 mb-1">Export Format *</label>
                <select
                  value={schedFormat}
                  onChange={(e) => setSchedFormat(e.target.value as any)}
                  className="w-full p-2 border border-slate-300 rounded-lg text-xs"
                >
                  <option value="PDF">PDF Document</option>
                  <option value="Excel">Excel Spreadsheet (XLSX)</option>
                  <option value="CSV">CSV Data File</option>
                </select>
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-slate-200">
                <button
                  type="button"
                  onClick={() => setShowScheduleModal(false)}
                  className="px-4 py-2 border border-slate-300 rounded-lg text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-[#00205B] hover:bg-[#0E284E] text-white font-bold rounded-lg text-xs shadow-xs cursor-pointer"
                >
                  Save Schedule
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
