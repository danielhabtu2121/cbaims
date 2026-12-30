import {
  formatEtbNumber,
  formatCompactCurrency,
  formatDateDisplay,
  formatDateTimeDisplay,
  getSourceDisplayLabel,
  isCbsOriginated,
  resolveAggregateCurrency,
  copyTextToClipboard,
} from '../../utils/format.ts';
import { fetchAllPagedRecords } from '../../utils/gridExport';
import React, { useState, useEffect, useMemo, useRef } from 'react';
import {
  Eye,
  RefreshCw,
  ArrowUpRight,
  Shield,
  ExternalLink,
  AlertTriangle,
  Copy,
  Check,
  ChevronDown,
  ChevronRight,
  Search,
  FolderOpen,
  ClipboardCheck,
  Pencil,
} from 'lucide-react';
import {
  Customer,
  LoanAccount,
  Collateral,
  InsurancePolicy,
  OwnershipDocument,
  UserSession,
  BusinessSegment,
  Branch,
  Customer360,
} from '../../types';
import { DataGrid, ColumnDef } from '../layout/DataGrid';
import { StatusChip } from '../layout/StatusChip';
import { Modal } from '../common/Modal';
import { cimsApi } from '../../api/cimsApi';

interface CustomerManagerProps {
  customers: Customer[];
  facilities: LoanAccount[];
  collaterals: Collateral[];
  policies: InsurancePolicy[];
  documents: OwnershipDocument[];
  segments?: BusinessSegment[];
  branches?: Branch[];
  currentUser: UserSession;
  selectedSegment?: string;
  initialCustomerId?: string | null;
  onNavigate?: (page: string, params?: Record<string, any>) => void;
  onRegisterManualCustomer: (cust: Partial<Customer>) => Promise<void>;
  onMaintainCustomer?: (customerId: string, changes: Record<string, any>) => Promise<void>;
}

type Tab360Id =
  | 'overview'
  | 'facilities'
  | 'collateral'
  | 'policies'
  | 'documents'
  | 'approvals'
  | 'exceptions'
  | 'audit';

const CopyButton: React.FC<{ value?: string | null; label?: string }> = ({ value, label }) => {
  const [copied, setCopied] = useState(false);
  if (!value || !value.trim()) return null;
  return (
    <button
      type="button"
      onClick={async (e) => {
        e.stopPropagation();
        const ok = await copyTextToClipboard(value.trim());
        if (ok) {
          setCopied(true);
          window.setTimeout(() => setCopied(false), 1500);
        }
      }}
      className="inline-flex items-center p-0.5 text-slate-400 hover:text-[#00205B] rounded transition-colors cursor-pointer"
      title={copied ? 'Copied!' : `Copy ${label || value}`}
      aria-label={`Copy ${label || value}`}
    >
      {copied ? <Check className="w-3 h-3 text-emerald-600" /> : <Copy className="w-3 h-3" />}
    </button>
  );
};

export const CustomerManager: React.FC<CustomerManagerProps> = ({
  customers,
  facilities,
  collaterals,
  policies,
  documents,
  segments,
  branches,
  currentUser,
  selectedSegment,
  initialCustomerId,
  onNavigate,
  onMaintainCustomer,
}) => {
  const [selectedCustomer, setSelectedCustomer] = useState<Customer | null>(null);
  const [customer360, setCustomer360] = useState<Customer360 | null>(null);
  const [loading360, setLoading360] = useState(false);
  const [fallback360Warning, setFallback360Warning] = useState(false);
  const [show360Modal, setShow360Modal] = useState(false);
  const [showMaintainModal, setShowMaintainModal] = useState(false);
  const [maintainFields, setMaintainFields] = useState<Partial<Customer>>({});
  const [maintainError, setMaintainError] = useState<string | null>(null);
  const [maintainSubmitting, setMaintainSubmitting] = useState(false);
  const [active360Tab, setActive360Tab] = useState<Tab360Id>('overview');
  const [selected360Policy, setSelected360Policy] = useState<InsurancePolicy | null>(null);
  const [expandedColIds, setExpandedColIds] = useState<Record<string, boolean>>({});
  const [auditSearch, setAuditSearch] = useState('');
  const latest360RequestRef = useRef(0);

  const [pagedCustomers, setPagedCustomers] = useState<Customer[]>(customers);
  const [totalCustomers, setTotalCustomers] = useState<number>(customers.length);
  const [custPage, setCustPage] = useState<number>(1);
  const [custPageSize, setCustPageSize] = useState<number>(25);
  const [custSearch, setCustSearch] = useState<string>('');
  const [custLoading, setCustLoading] = useState<boolean>(false);

  useEffect(() => {
    let active = true;
    const timer = setTimeout(async () => {
      setCustLoading(true);
      try {
        const segParam = selectedSegment && selectedSegment !== 'ALL' ? selectedSegment : '';
        const res = await cimsApi.getPagedCustomers(custPage - 1, custPageSize, custSearch, segParam);
        if (active && res && Array.isArray(res.content)) {
          setPagedCustomers(res.content);
          setTotalCustomers(res.totalElements ?? res.content.length);
        }
      } catch {
        if (active) {
          setPagedCustomers(customers);
          setTotalCustomers(customers.length);
        }
      } finally {
        if (active) setCustLoading(false);
      }
    }, custSearch ? 250 : 0);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [custPage, custPageSize, custSearch, selectedSegment, customers]);

  const updateUrlCustomerParam = (custId: string | null) => {
    if (typeof window === 'undefined') return;
    try {
      const url = new URL(window.location.href);
      if (custId) url.searchParams.set('customerId', custId);
      else url.searchParams.delete('customerId');
      window.history.replaceState({}, '', url.toString());
    } catch {
      // Ignore history API restrictions
    }
  };

  const close360Modal = () => {
    setShow360Modal(false);
    setSelected360Policy(null);
    updateUrlCustomerParam(null);
  };

  const load360Data = async (customer: Customer, options?: { preserveTab?: boolean }) => {
    const reqId = ++latest360RequestRef.current;
    const isSameCustomer = selectedCustomer?.id === customer.id;
    setSelectedCustomer(customer);
    setShow360Modal(true);
    setLoading360(true);
    setFallback360Warning(false);
    setSelected360Policy(null);
    updateUrlCustomerParam(customer.id);

    if (!options?.preserveTab && !isSameCustomer) {
      setActive360Tab('overview');
      setExpandedColIds({});
      setAuditSearch('');
      setCustomer360(null);
    }

    try {
      const data = await cimsApi.fetchCustomer360(customer.id);
      if (latest360RequestRef.current !== reqId) return;
      setCustomer360(data);
      if (data?.customer) {
        setSelectedCustomer(data.customer);
      }
    } catch (err) {
      if (latest360RequestRef.current !== reqId) return;
      console.error('Failed to load customer 360 data:', err);
      setFallback360Warning(true);
      const custCols = collaterals.filter((c) => c.customerId === customer.id || c.customerId === customer.cif);
      const custColIds = new Set(custCols.flatMap((c) => [c.id, c.code].filter(Boolean) as string[]));
      setCustomer360({
        customer,
        facilities: facilities.filter((f) => f.customerId === customer.id || f.customerId === customer.cif),
        collaterals: custCols,
        collateralFacilityLinks: [],
        insurancePolicies: policies.filter(
          (p) =>
            (customer.id && p.customerId === customer.id) ||
            (customer.cif && p.customerId === customer.cif) ||
            (p.collateralId && custColIds.has(p.collateralId))
        ),
        documents: documents.filter((d) => d.entityId === customer.id),
        pendingApprovals: [],
        exceptions: [],
        auditHistory: [],
      });
    } finally {
      if (latest360RequestRef.current === reqId) {
        setLoading360(false);
      }
    }
  };

  useEffect(() => {
    const queryCustomerId =
      typeof window !== 'undefined' ? new URLSearchParams(window.location.search).get('customerId') : null;
    const effectiveInitialId = initialCustomerId || queryCustomerId;
    if (!effectiveInitialId) return;

    const target = effectiveInitialId.trim().toLowerCase();
    const pool = [...pagedCustomers, ...customers];
    const found = pool.find((c) => c.id?.toLowerCase() === target || c.cif?.toLowerCase() === target);
    if (found) {
      load360Data(found);
      return;
    }

    let active = true;
    const reqId = ++latest360RequestRef.current;
    setLoading360(true);
    setFallback360Warning(false);
    setShow360Modal(true);
    cimsApi
      .fetchCustomer360(effectiveInitialId)
      .then((data) => {
        if (!active || latest360RequestRef.current !== reqId || !data?.customer) return;
        setSelectedCustomer(data.customer);
        setCustomer360(data);
        setLoading360(false);
      })
      .catch(() => {
        cimsApi
          .getPagedCustomers(0, 10, effectiveInitialId, '')
          .then((res) => {
            if (!active || !res?.content?.length) return;
            const remoteMatch =
              res.content.find((c: Customer) => c.id?.toLowerCase() === target || c.cif?.toLowerCase() === target) ||
              res.content[0];
            if (remoteMatch) load360Data(remoteMatch);
          })
          .catch(() => {
            if (active && latest360RequestRef.current === reqId) {
              setLoading360(false);
              setShow360Modal(false);
            }
          });
      });
    return () => {
      active = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [initialCustomerId]);

  const isMakerRole = currentUser.canCreate !== false;
  const availableSegments =
    segments && segments.length
      ? segments.filter((s) => s.active !== false)
      : [{ id: 'default-segment', name: currentUser.segment || 'Corporate Banking', active: true } as BusinessSegment];
  const availableBranches =
    branches && branches.length
      ? branches.filter((b) => b.active !== false)
      : [{ id: 'current-branch', name: currentUser.branch || 'Bole Special Branch', active: true } as Branch];

  const canMaintain = isMakerRole && !!onMaintainCustomer;

  const openMaintainModal = (customer: Customer) => {
    setMaintainFields({
      phone: customer.phone,
      email: customer.email,
      address: customer.address,
      riskRating: customer.riskRating,
      segment: customer.segment,
      branch: customer.branch,
    });
    setMaintainError(null);
    setShowMaintainModal(true);
  };

  const hasMaintainChanges = useMemo(() => {
    if (!selectedCustomer) return false;
    return (Object.keys(maintainFields) as (keyof Customer)[]).some(
      (k) => maintainFields[k] !== (selectedCustomer as any)[k]
    );
  }, [maintainFields, selectedCustomer]);

  const submitMaintain = async () => {
    if (!selectedCustomer || !onMaintainCustomer) return;
    if (selectedCustomer.authStat && selectedCustomer.authStat !== 'A') {
      setMaintainError(
        'This customer already has a transaction pending checker approval. Wait for it to clear before submitting another change.'
      );
      return;
    }
    setMaintainSubmitting(true);
    setMaintainError(null);
    try {
      const changes: Record<string, any> = {};
      (Object.keys(maintainFields) as (keyof Customer)[]).forEach((k) => {
        if (maintainFields[k] !== (selectedCustomer as any)[k]) {
          changes[k as string] = maintainFields[k];
        }
      });
      if (Object.keys(changes).length === 0) {
        setMaintainError('No fields were changed.');
        setMaintainSubmitting(false);
        return;
      }
      await onMaintainCustomer(selectedCustomer.id, changes);
      setShowMaintainModal(false);
    } catch (e: any) {
      setMaintainError(e?.message || 'Unable to submit the change for approval.');
    } finally {
      setMaintainSubmitting(false);
    }
  };

  const renderCountCell = (explicitCount: number | undefined, localFallback: number) => {
    if (typeof explicitCount === 'number') {
      return <span className="font-semibold tabular-nums">{explicitCount}</span>;
    }
    if (localFallback > 0) {
      return (
        <span className="font-semibold tabular-nums" title="Based on currently loaded portfolio slice">
          {localFallback}
        </span>
      );
    }
    return (
      <span className="text-slate-400 font-medium" title="Open Customer 360 to view exact count">
        —
      </span>
    );
  };

  const customerColumns: ColumnDef<Customer>[] = [
    { header: 'CIF', accessorKey: 'cif', sortable: true },
    { header: 'Customer Name', accessorKey: 'name', sortable: true },
    { header: 'Type', accessorKey: 'customerType' },
    { header: 'Segment', accessorKey: 'segment' },
    { header: 'Branch', accessorKey: 'branch' },
    { header: 'Phone', accessorKey: 'phone' },
    {
      header: 'Linked Facilities',
      align: 'center',
      getValue: (r) => {
        const remote = (r as any).linkedFacilityCount;
        return typeof remote === 'number'
          ? remote
          : facilities.filter((f) => f.customerId === r.id || f.customerId === r.cif).length;
      },
      cell: (r) =>
        renderCountCell(
          (r as any).linkedFacilityCount,
          facilities.filter((f) => f.customerId === r.id || f.customerId === r.cif).length
        ),
    },
    {
      header: 'Linked Collateral',
      align: 'center',
      getValue: (r) => {
        const remote = (r as any).linkedCollateralCount;
        return typeof remote === 'number'
          ? remote
          : collaterals.filter((c) => c.customerId === r.id || c.customerId === r.cif).length;
      },
      cell: (r) =>
        renderCountCell(
          (r as any).linkedCollateralCount,
          collaterals.filter((c) => c.customerId === r.id || c.customerId === r.cif).length
        ),
    },
    {
      header: 'Active Policies',
      align: 'center',
      getValue: (r) => {
        const remote = (r as any).activePolicyCount;
        if (typeof remote === 'number') return remote;
        const custColIds = collaterals
          .filter((c) => c.customerId === r.id || c.customerId === r.cif)
          .map((c) => c.id);
        return policies.filter(
          (p) => p.customerId === r.id || p.customerId === r.cif || custColIds.includes(p.collateralId)
        ).length;
      },
      cell: (r) => {
        const custColIds = collaterals
          .filter((c) => c.customerId === r.id || c.customerId === r.cif)
          .map((c) => c.id);
        const localCount = policies.filter(
          (p) => p.customerId === r.id || p.customerId === r.cif || custColIds.includes(p.collateralId)
        ).length;
        return renderCountCell((r as any).activePolicyCount, localCount);
      },
    },
    {
      header: 'Source',
      accessorKey: 'source',
      getValue: (r) => getSourceDisplayLabel(r),
      cell: (r) => (
        <span className="text-[11px] text-[#5B6B82] font-semibold">{getSourceDisplayLabel(r)}</span>
      ),
    },
    {
      header: 'Status',
      accessorKey: 'status',
      cell: (r) => <StatusChip label={r.status} />,
    },
    {
      header: 'Action',
      align: 'right',
      exportable: false,
      cell: (r) => (
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            load360Data(r);
          }}
          className="btn-secondary py-1 px-2.5 text-xs text-[#00205B] hover:text-[#00205B] font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer"
        >
          <Eye className="w-3.5 h-3.5" />
          View 360
        </button>
      ),
    },
  ];

  const currentFacilities = customer360?.facilities || [];
  const currentCollaterals = customer360?.collaterals || [];

  const customerCollateralByIdOrCode = useMemo(() => {
    const map = new Map<string, Collateral>();
    [...collaterals, ...currentCollaterals].forEach((c) => {
      if (c.id) map.set(c.id.trim().toLowerCase(), c);
      if (c.code) map.set(c.code.trim().toLowerCase(), c);
    });
    return map;
  }, [collaterals, currentCollaterals]);

  const currentPolicies = useMemo(() => {
    if (!customer360) return [];
    return customer360.insurancePolicies || [];
  }, [customer360]);

  const currentDocuments = customer360?.documents || [];
  const currentLinks = customer360?.collateralFacilityLinks || [];
  const currentApprovals = customer360?.pendingApprovals || [];
  const currentExceptions = customer360?.exceptions || [];
  const currentAudits = customer360?.auditHistory || [];

  const facilityCurrencyByKey = useMemo(() => {
    const map = new Map<string, string>();
    currentFacilities.forEach((f) => {
      const cur = (f.lineCurrency || 'ETB').toUpperCase();
      if (f.id) map.set(f.id.trim().toLowerCase(), cur);
      if (f.loanReference) map.set(f.loanReference.trim().toLowerCase(), cur);
      if (f.lineCode) map.set(f.lineCode.trim().toLowerCase(), cur);
    });
    return map;
  }, [currentFacilities]);

  const facCurrencyMeta = useMemo(
    () => resolveAggregateCurrency(currentFacilities.map((f) => f.lineCurrency)),
    [currentFacilities]
  );
  const colCurrencyMeta = useMemo(
    () => resolveAggregateCurrency(currentCollaterals.map((c) => c.currency)),
    [currentCollaterals]
  );

  const totalFacilityLimit = currentFacilities.reduce((sum, f) => sum + (f.approvedLimit || 0), 0);
  const totalOutstanding = currentFacilities.reduce((sum, f) => sum + (f.outstandingBalance || 0), 0);
  const totalCollateralVal = currentCollaterals.reduce((sum, c) => sum + (c.valuationAmount || 0), 0);
  const totalInsuredAmt = currentPolicies.reduce((sum, p) => sum + (p.insuredAmount || 0), 0);

  const utilizationPct = totalFacilityLimit > 0 ? Math.min(100, (totalOutstanding / totalFacilityLimit) * 100) : 0;
  const colCoveragePct = totalOutstanding > 0 ? (totalCollateralVal / totalOutstanding) * 100 : 0;
  const insCoveragePct = totalCollateralVal > 0 ? (totalInsuredAmt / totalCollateralVal) * 100 : 0;

  const expiredPolicyCount = useMemo(
    () =>
      currentPolicies.filter(
        (p) =>
          (p.status || '').toLowerCase() === 'expired' ||
          (p.expiryDate && new Date(p.expiryDate) < new Date())
      ).length,
    [currentPolicies]
  );

  const underInsuredPolicyCount = useMemo(
    () =>
      currentPolicies.filter((p) => {
        const key = (p.collateralId || '').trim().toLowerCase();
        const col = key ? customerCollateralByIdOrCode.get(key) : undefined;
        return col && col.valuationAmount > 0 && (p.insuredAmount || 0) < col.valuationAmount;
      }).length,
    [currentPolicies, customerCollateralByIdOrCode]
  );

  const filteredAudits = useMemo(() => {
    const q = auditSearch.trim().toLowerCase();
    if (!q) return currentAudits;
    return currentAudits.filter((a) =>
      [a.actionType, a.userId, a.roleCode, a.fieldName, a.oldValue, a.newValue, a.comments]
        .filter(Boolean)
        .some((v) => String(v).toLowerCase().includes(q))
    );
  }, [currentAudits, auditSearch]);

  const formatKpiDisplay = (amount: number, curMeta: { currency: string; isMixed: boolean; currencies: string[] }) => {
    const full = `${curMeta.currency} ${formatEtbNumber(amount)}`;
    const compact = formatCompactCurrency(amount, curMeta.currency);
    return {
      display: curMeta.isMixed ? `${compact} *` : full,
      tooltip: curMeta.isMixed
        ? `Mixed currencies (${curMeta.currencies.join(', ')}). Sum shown for quick reference — inspect individual rows for exact currency values.`
        : full,
    };
  };

  const limitKpi = formatKpiDisplay(totalFacilityLimit, facCurrencyMeta);
  const outstandingKpi = formatKpiDisplay(totalOutstanding, facCurrencyMeta);
  const collateralKpi = formatKpiDisplay(totalCollateralVal, colCurrencyMeta);
  const insuredKpi = formatKpiDisplay(totalInsuredAmt, colCurrencyMeta);

  const tabs: Array<{ id: Tab360Id; label: string; alert?: boolean }> = [
    { id: 'overview', label: 'Overview' },
    { id: 'facilities', label: `Facilities (${currentFacilities.length})` },
    { id: 'collateral', label: `Collateral (${currentCollaterals.length})` },
    { id: 'policies', label: `Insurance (${currentPolicies.length})`, alert: expiredPolicyCount > 0 || underInsuredPolicyCount > 0 },
    { id: 'documents', label: `Documents (${currentDocuments.length})` },
    { id: 'approvals', label: `Approvals (${currentApprovals.length})`, alert: currentApprovals.length > 0 },
    { id: 'exceptions', label: `Exceptions (${currentExceptions.length})`, alert: currentExceptions.length > 0 },
    { id: 'audit', label: `Audit (${currentAudits.length})` },
  ];

  const renderLoadingSkeleton = () => (
    <div className="space-y-4 animate-pulse" aria-label="Loading Customer 360 details">
      <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
        {[1, 2, 3].map((i) => (
          <div key={i} className="h-20 rounded-xl bg-slate-100 border border-slate-200" />
        ))}
      </div>
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <div className="h-48 rounded-xl bg-slate-100 border border-slate-200" />
        <div className="h-48 rounded-xl bg-slate-100 border border-slate-200" />
      </div>
    </div>
  );

  return (
    <div className="p-6 space-y-6">
      <DataGrid
        title="Customer Master & 360 View"
        subtitle="Comprehensive Single Customer View across Credit Facilities, Pledged Collateral, Insurance Coverages, and Approvals"
        data={pagedCustomers}
        columns={customerColumns}
        keyExtractor={(c) => c.id}
        onRowClick={(c) => load360Data(c)}
        searchPlaceholder="Search by CIF, Name, or TIN across all customers..."
        exportConfig={{
          fileNamePrefix: 'dashen_cbaims_customers',
          sheetName: 'Customers',
          subtitle: selectedSegment && selectedSegment !== 'ALL' ? `Segment: ${selectedSegment}` : 'Segment: All',
          fetchAllRows: async (q) => {
            const segParam = selectedSegment && selectedSegment !== 'ALL' ? selectedSegment : '';
            try {
              return await fetchAllPagedRecords((page, size) => cimsApi.getPagedCustomers(page, size, q, segParam));
            } catch {
              return pagedCustomers;
            }
          },
        }}
        serverSide={{
          totalItems: totalCustomers,
          currentPage: custPage,
          pageSize: custPageSize,
          searchQuery: custSearch,
          loading: custLoading,
          onPageChange: setCustPage,
          onPageSizeChange: (sz) => {
            setCustPageSize(sz);
            setCustPage(1);
          },
          onSearchChange: (q) => {
            setCustSearch(q);
            setCustPage(1);
          },
        }}
      />

      {/* Customer 360 Modal */}
      <Modal
        isOpen={show360Modal && Boolean(selectedCustomer)}
        onClose={close360Modal}
        size="4xl"
        zIndexClass="z-50"
        ariaLabel={selectedCustomer ? `Customer 360: ${selectedCustomer.name}` : 'Customer 360'}
        headerClassName="p-5 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex items-start justify-between gap-3 shrink-0"
        bodyClassName="flex flex-col flex-1 min-h-0 overflow-hidden"
        title={
          selectedCustomer ? (
            <div className="flex flex-wrap items-center gap-2.5 text-white">
              <span className="text-lg font-bold break-words">{selectedCustomer.name}</span>
              <StatusChip label={selectedCustomer.status} />
              <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-white/15 text-white border border-white/20 font-medium">
                {selectedCustomer.segment}
              </span>
            </div>
          ) : null
        }
        subtitle={
          selectedCustomer ? (
            <div className="text-xs text-slate-300 flex flex-wrap gap-x-4 gap-y-1">
              <span className="inline-flex items-center gap-1">
                CIF: <strong className="text-white font-mono">{selectedCustomer.cif}</strong>
                <CopyButton value={selectedCustomer.cif} label="CIF" />
              </span>
              <span>
                Branch: <strong className="text-white">{selectedCustomer.branch}</strong>
              </span>
              <span>
                Source: <strong className="text-white">{getSourceDisplayLabel(selectedCustomer)}</strong>
              </span>
            </div>
          ) : null
        }
        headerActions={
          selectedCustomer ? (
            <>
              {canMaintain && (
                <button
                  type="button"
                  onClick={() => openMaintainModal(selectedCustomer)}
                  className="text-[11px] font-bold px-3 py-1.5 rounded-lg bg-[#D48806] hover:bg-[#b87405] text-white shadow-xs transition-colors inline-flex items-center gap-1.5 cursor-pointer"
                  title="Submit a change to this customer for checker approval"
                >
                  <Pencil className="w-3.5 h-3.5" />
                  <span className="hidden sm:inline">Maintain / Edit</span>
                </button>
              )}
              <button
                type="button"
                onClick={() => load360Data(selectedCustomer, { preserveTab: true })}
                className="p-1.5 text-slate-300 hover:text-white rounded-lg hover:bg-white/10 transition cursor-pointer"
                title="Refresh 360 Data"
                aria-label="Refresh Customer 360 data"
              >
                <RefreshCw className={`w-4 h-4 ${loading360 ? 'animate-spin' : ''}`} />
              </button>
            </>
          ) : null
        }
      >
        {selectedCustomer && (
          <>
            {/* Quick KPI Bar */}
            <div className="grid grid-cols-2 md:grid-cols-4 bg-slate-50 border-b border-slate-200 p-3.5 text-center text-xs shrink-0 gap-3">
              <div className="min-w-0" title={limitKpi.tooltip}>
                <div className="text-slate-500 text-[11px] font-semibold truncate">Total Approved Limits</div>
                <div className="text-[#00205B] font-bold text-sm tabular-nums truncate">
                  {loading360 && !customer360 ? '—' : limitKpi.display}
                </div>
              </div>
              <div className="min-w-0" title={outstandingKpi.tooltip}>
                <div className="text-slate-500 text-[11px] font-semibold truncate">Total Outstanding Exposure</div>
                <div className="text-[#00205B] font-bold text-sm tabular-nums truncate">
                  {loading360 && !customer360 ? '—' : outstandingKpi.display}
                </div>
              </div>
              <div className="min-w-0" title={collateralKpi.tooltip}>
                <div className="text-slate-500 text-[11px] font-semibold truncate">Collateral Valuation</div>
                <div className="text-emerald-700 font-bold text-sm tabular-nums truncate">
                  {loading360 && !customer360 ? '—' : collateralKpi.display}
                </div>
              </div>
              <div className="min-w-0" title={insuredKpi.tooltip}>
                <div className="text-slate-500 text-[11px] font-semibold truncate">Insured Coverage</div>
                <div className="text-[#00205B] font-bold text-sm tabular-nums truncate">
                  {loading360 && !customer360 ? '—' : insuredKpi.display}
                </div>
              </div>
            </div>

            {(facCurrencyMeta.isMixed || colCurrencyMeta.isMixed) && (
              <div className="px-6 py-1.5 bg-amber-50 border-b border-amber-200 text-[11px] text-amber-900 flex items-center gap-1.5 shrink-0">
                <AlertTriangle className="w-3.5 h-3.5 text-amber-600 shrink-0" />
                <span>
                  * Portfolio spans multiple currencies (
                  {Array.from(new Set([...facCurrencyMeta.currencies, ...colCurrencyMeta.currencies])).join(', ')}
                  ). Check individual rows for exact per-currency figures.
                </span>
              </div>
            )}

            {fallback360Warning && (
              <div className="px-6 py-2 bg-rose-50 border-b border-rose-200 text-xs text-rose-900 flex flex-wrap items-center justify-between gap-2 shrink-0">
                <span className="flex items-center gap-2">
                  <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0" />
                  <span>
                    Unable to fetch live Customer 360 data from the server. Showing cached client records, which may be incomplete.
                  </span>
                </span>
                <button
                  type="button"
                  onClick={() => load360Data(selectedCustomer, { preserveTab: true })}
                  className="px-2.5 py-1 bg-rose-600 hover:bg-rose-700 text-white rounded text-[11px] font-semibold cursor-pointer"
                >
                  Retry
                </button>
              </div>
            )}

            {/* 360 Tabs */}
            <div
              role="tablist"
              aria-label="Customer 360 sections"
              className="flex border-b border-slate-200 bg-slate-50/70 px-6 gap-2 pt-2 overflow-x-auto shrink-0 z-10 scrollbar-thin"
            >
              {tabs.map((tab) => (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active360Tab === tab.id}
                  onClick={() => setActive360Tab(tab.id)}
                  className={`pb-2.5 px-3 text-xs font-semibold border-b-2 whitespace-nowrap transition-colors shrink-0 inline-flex items-center gap-1.5 cursor-pointer ${
                    active360Tab === tab.id
                      ? 'border-[#D48806] text-[#00205B] font-bold'
                      : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
                >
                  <span>{tab.label}</span>
                  {tab.alert && <span className="w-1.5 h-1.5 rounded-full bg-amber-500" aria-hidden="true" />}
                </button>
              ))}
            </div>

            {/* Tab Contents */}
            <div className="p-6 overflow-y-auto flex-1 min-h-0 space-y-4 text-xs min-w-0 max-w-full">
              {loading360 && !customer360 ? (
                renderLoadingSkeleton()
              ) : (
                <>
                  {active360Tab === 'overview' && (
                    <div className="space-y-4">
                      {/* Attention Needed Strip */}
                      {(expiredPolicyCount > 0 ||
                        underInsuredPolicyCount > 0 ||
                        currentApprovals.length > 0 ||
                        currentExceptions.length > 0) && (
                        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2.5">
                          {expiredPolicyCount > 0 && (
                            <button
                              type="button"
                              onClick={() => setActive360Tab('policies')}
                              className="p-3 rounded-lg border border-rose-200 bg-rose-50 hover:bg-rose-100 text-left transition-colors cursor-pointer"
                            >
                              <div className="text-[11px] font-bold text-rose-800">Expired Policies</div>
                              <div className="text-lg font-extrabold text-rose-700 tabular-nums">{expiredPolicyCount}</div>
                            </button>
                          )}
                          {underInsuredPolicyCount > 0 && (
                            <button
                              type="button"
                              onClick={() => setActive360Tab('policies')}
                              className="p-3 rounded-lg border border-amber-200 bg-amber-50 hover:bg-amber-100 text-left transition-colors cursor-pointer"
                            >
                              <div className="text-[11px] font-bold text-amber-800">Under-Insured Policies</div>
                              <div className="text-lg font-extrabold text-amber-700 tabular-nums">{underInsuredPolicyCount}</div>
                            </button>
                          )}
                          {currentApprovals.length > 0 && (
                            <button
                              type="button"
                              onClick={() => setActive360Tab('approvals')}
                              className="p-3 rounded-lg border border-blue-200 bg-blue-50 hover:bg-blue-100 text-left transition-colors cursor-pointer"
                            >
                              <div className="text-[11px] font-bold text-[#00205B]">Pending Approvals</div>
                              <div className="text-lg font-extrabold text-[#00205B] tabular-nums">{currentApprovals.length}</div>
                            </button>
                          )}
                          {currentExceptions.length > 0 && (
                            <button
                              type="button"
                              onClick={() => setActive360Tab('exceptions')}
                              className="p-3 rounded-lg border border-rose-200 bg-rose-50 hover:bg-rose-100 text-left transition-colors cursor-pointer"
                            >
                              <div className="text-[11px] font-bold text-rose-800">Open Exceptions</div>
                              <div className="text-lg font-extrabold text-rose-700 tabular-nums">{currentExceptions.length}</div>
                            </button>
                          )}
                        </div>
                      )}

                      {/* Exposure / Collateral / Insurance Visual Ratios */}
                      <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                        <div className="cims-card p-3.5 space-y-1.5">
                          <div className="flex justify-between text-[11px]">
                            <span className="font-semibold text-slate-600">Facility Utilization</span>
                            <span className="font-bold text-[#00205B] tabular-nums">{utilizationPct.toFixed(1)}%</span>
                          </div>
                          <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
                            <div
                              className="h-full bg-[#00205B] rounded-full transition-all"
                              style={{ width: `${Math.min(100, utilizationPct)}%` }}
                            />
                          </div>
                        </div>
                        <div className="cims-card p-3.5 space-y-1.5">
                          <div className="flex justify-between text-[11px]">
                            <span className="font-semibold text-slate-600">Collateral vs Exposure</span>
                            <span
                              className={`font-bold tabular-nums ${
                                totalOutstanding === 0
                                  ? 'text-slate-500'
                                  : colCoveragePct >= 100
                                    ? 'text-emerald-700'
                                    : 'text-amber-700'
                              }`}
                            >
                              {totalOutstanding > 0 ? `${colCoveragePct.toFixed(1)}%` : '—'}
                            </span>
                          </div>
                          <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
                            <div
                              className={`h-full rounded-full transition-all ${
                                colCoveragePct >= 100 ? 'bg-emerald-600' : 'bg-amber-500'
                              }`}
                              style={{ width: `${Math.min(100, colCoveragePct)}%` }}
                            />
                          </div>
                        </div>
                        <div className="cims-card p-3.5 space-y-1.5">
                          <div className="flex justify-between text-[11px]">
                            <span className="font-semibold text-slate-600">Insurance vs Collateral</span>
                            <span
                              className={`font-bold tabular-nums ${
                                totalCollateralVal === 0
                                  ? 'text-slate-500'
                                  : insCoveragePct >= 100
                                    ? 'text-emerald-700'
                                    : 'text-amber-700'
                              }`}
                            >
                              {totalCollateralVal > 0 ? `${insCoveragePct.toFixed(1)}%` : '—'}
                            </span>
                          </div>
                          <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
                            <div
                              className={`h-full rounded-full transition-all ${
                                insCoveragePct >= 100 ? 'bg-emerald-600' : 'bg-amber-500'
                              }`}
                              style={{ width: `${Math.min(100, insCoveragePct)}%` }}
                            />
                          </div>
                        </div>
                      </div>

                      {/* Profile & Portfolio Cards */}
                      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                        <div className="cims-card p-4 space-y-2.5">
                          <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1.5 uppercase tracking-wide">
                            Customer Profile &amp; KYC
                          </h4>
                          <dl className="grid grid-cols-2 gap-x-3 gap-y-2">
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Customer Type</dt>
                              <dd className="font-semibold text-slate-900">{selectedCustomer.customerType || '—'}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">National ID / Passport</dt>
                              <dd className="font-semibold text-slate-900 font-mono">{selectedCustomer.nationalId || '—'}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Business Reg No</dt>
                              <dd className="font-semibold text-slate-900 font-mono">{selectedCustomer.businessRegNo || '—'}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">TIN</dt>
                              <dd className="font-semibold text-slate-900 font-mono inline-flex items-center gap-1">
                                <span>{selectedCustomer.taxIdNo || '—'}</span>
                                <CopyButton value={selectedCustomer.taxIdNo} label="TIN" />
                              </dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Phone</dt>
                              <dd className="font-semibold text-slate-900 inline-flex items-center gap-1">
                                <span>{selectedCustomer.phone || '—'}</span>
                                <CopyButton value={selectedCustomer.phone} label="Phone" />
                              </dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Email</dt>
                              <dd className="font-semibold text-slate-900 inline-flex items-center gap-1 break-all">
                                <span>{selectedCustomer.email || '—'}</span>
                                <CopyButton value={selectedCustomer.email} label="Email" />
                              </dd>
                            </div>
                            {selectedCustomer.dobOrIncorp && (
                              <div>
                                <dt className="text-[11px] text-[#5B6472]">
                                  {selectedCustomer.customerType === 'Individual' ? 'Date of Birth' : 'Date of Incorporation'}
                                </dt>
                                <dd className="font-semibold text-slate-900">{formatDateDisplay(selectedCustomer.dobOrIncorp)}</dd>
                              </div>
                            )}
                            {selectedCustomer.gender && (
                              <div>
                                <dt className="text-[11px] text-[#5B6472]">Gender</dt>
                                <dd className="font-semibold text-slate-900">{selectedCustomer.gender}</dd>
                              </div>
                            )}
                            <div className="col-span-2">
                              <dt className="text-[11px] text-[#5B6472]">Address</dt>
                              <dd className="font-semibold text-slate-900">{selectedCustomer.address || '—'}</dd>
                            </div>
                          </dl>
                        </div>

                        <div className="cims-card p-4 space-y-2.5">
                          <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1.5 uppercase tracking-wide">
                            Portfolio &amp; Sync Summary
                          </h4>
                          <dl className="grid grid-cols-2 gap-x-3 gap-y-2">
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Business Segment</dt>
                              <dd className="font-semibold text-slate-900">{selectedCustomer.segment || '—'}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Operating Branch</dt>
                              <dd className="font-semibold text-slate-900">{selectedCustomer.branch || '—'}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Risk Rating</dt>
                              <dd className="mt-0.5"><StatusChip label={selectedCustomer.riskRating || 'Medium'} /></dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Authorization</dt>
                              <dd className="mt-0.5">
                                <StatusChip
                                  label={
                                    selectedCustomer.authStat === 'A'
                                      ? 'Authorized'
                                      : selectedCustomer.authStat === 'R'
                                        ? 'Rejected'
                                        : 'Pending'
                                  }
                                />
                              </dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Credit Facilities</dt>
                              <dd className="font-bold text-[#00205B] tabular-nums">{currentFacilities.length}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Collateral Assets</dt>
                              <dd className="font-bold text-[#00205B] tabular-nums">{currentCollaterals.length}</dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Active Policies</dt>
                              <dd className="font-bold text-emerald-700 tabular-nums">
                                {currentPolicies.filter((p) => p.status === 'Active').length} / {currentPolicies.length}
                              </dd>
                            </div>
                            <div>
                              <dt className="text-[11px] text-[#5B6472]">Source / Sync</dt>
                              <dd className="font-semibold text-slate-900">
                                {getSourceDisplayLabel(selectedCustomer)}
                                {selectedCustomer.cbsSyncedAt && (
                                  <div className="text-[10px] text-slate-500 font-normal">
                                    Synced {formatDateTimeDisplay(selectedCustomer.cbsSyncedAt)}
                                  </div>
                                )}
                              </dd>
                            </div>
                          </dl>
                        </div>
                      </div>
                    </div>
                  )}

                  {active360Tab === 'facilities' && (
                    <div className="cims-card overflow-x-auto w-full max-w-full">
                      <table className="w-full text-left text-xs min-w-[700px]">
                        <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                          <tr>
                            <th className="p-2.5">Line Code / Ref</th>
                            <th className="p-2.5">Facility Type</th>
                            <th className="p-2.5 text-right">Approved Limit</th>
                            <th className="p-2.5 text-right">Outstanding</th>
                            <th className="p-2.5 text-right">Available</th>
                            <th className="p-2.5">Expiry Date</th>
                            <th className="p-2.5">Status</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E8F0]">
                          {currentFacilities.length === 0 ? (
                            <tr>
                              <td colSpan={7} className="p-6 text-center text-[#5B6472]">
                                No credit facilities found for this customer.
                              </td>
                            </tr>
                          ) : (
                            currentFacilities.map((f) => (
                              <tr key={f.id} className="hover:bg-[#EFF5FB] group">
                                <td className="p-2.5 font-semibold">
                                  <button
                                    type="button"
                                    onClick={() => {
                                      if (onNavigate) {
                                        close360Modal();
                                        onNavigate('facilities', { facilityId: f.id, id: f.id });
                                      }
                                    }}
                                    className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer text-left font-mono"
                                    title="Open Facility 360"
                                  >
                                    <span>{f.lineCode || f.loanReference}</span>
                                    <ArrowUpRight className="w-3 h-3 opacity-60 group-hover:opacity-100" />
                                  </button>
                                </td>
                                <td className="p-2.5">{f.facilityType}</td>
                                <td className="p-2.5 text-right tabular-nums font-semibold">
                                  {f.lineCurrency || 'ETB'} {formatEtbNumber(f.approvedLimit)}
                                </td>
                                <td className="p-2.5 text-right tabular-nums">
                                  {f.lineCurrency || 'ETB'} {formatEtbNumber(f.outstandingBalance)}
                                </td>
                                <td className="p-2.5 text-right tabular-nums">
                                  {f.lineCurrency || 'ETB'} {formatEtbNumber(f.availableAmount)}
                                </td>
                                <td className="p-2.5">{formatDateDisplay(f.lineExpiryDate || (f as any).maturityDate)}</td>
                                <td className="p-2.5"><StatusChip label={f.status} /></td>
                              </tr>
                            ))
                          )}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {active360Tab === 'collateral' && (
                    <div className="space-y-4">
                      <div className="cims-card overflow-x-auto w-full max-w-full">
                        <table className="w-full text-left text-xs min-w-[780px]">
                          <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                            <tr>
                              <th className="p-2.5 whitespace-nowrap">Code</th>
                              <th className="p-2.5">Description</th>
                              <th className="p-2.5 whitespace-nowrap">Category</th>
                              <th className="p-2.5 text-right whitespace-nowrap">Market Value</th>
                              <th className="p-2.5 text-center whitespace-nowrap">Haircut</th>
                              <th className="p-2.5 text-right whitespace-nowrap">Net Value</th>
                              <th className="p-2.5 text-right whitespace-nowrap">Allocated</th>
                              <th className="p-2.5 whitespace-nowrap">Insurance</th>
                              <th className="p-2.5 whitespace-nowrap">Status</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-[#E2E8F0]">
                            {currentCollaterals.length === 0 ? (
                              <tr>
                                <td colSpan={9} className="p-6 text-center text-[#5B6472]">
                                  No collateral pledged.
                                </td>
                              </tr>
                            ) : (
                              currentCollaterals.map((c) => {
                                const net = c.valuationAmount * (1.0 - (c.haircut || 0) / 100.0);
                                const linkedFacs = currentLinks.filter(
                                  (l) => l.collateralId === c.id || (c.code && l.collateralCode === c.code)
                                );
                                const colPolicy =
                                  currentPolicies.find(
                                    (p) =>
                                      (p.collateralId && c.id && p.collateralId.trim().toLowerCase() === c.id.trim().toLowerCase()) ||
                                      (p.collateralId && c.code && p.collateralId.trim().toLowerCase() === c.code.trim().toLowerCase())
                                  ) ||
                                  policies.find(
                                    (p) =>
                                      (p.collateralId && c.id && p.collateralId.trim().toLowerCase() === c.id.trim().toLowerCase()) ||
                                      (p.collateralId && c.code && p.collateralId.trim().toLowerCase() === c.code.trim().toLowerCase())
                                  );
                                const colAny = c as any;
                                const specs: string[] = [];
                                if (colAny.vehiclePlateNumber) specs.push(`Plate: ${colAny.vehiclePlateNumber}`);
                                if (colAny.vehicleChassisNumber || c.chassisNumber) specs.push(`Chassis: ${colAny.vehicleChassisNumber || c.chassisNumber}`);
                                if (colAny.vehicleEngineNumber || c.engineNumber) specs.push(`Engine: ${colAny.vehicleEngineNumber || c.engineNumber}`);
                                if (c.machinerySerialNo) specs.push(`Serial: ${c.machinerySerialNo}`);
                                if (colAny.lhcNumber) specs.push(`LHC: ${colAny.lhcNumber}`);
                                if (c.titleDeedNumber) specs.push(`Title Deed: ${c.titleDeedNumber}`);
                                if (c.registrationNumber && !specs.some((s) => s.includes(c.registrationNumber!))) {
                                  specs.push(`Reg: ${c.registrationNumber}`);
                                }
                                if (colAny.livestockTagNumber) specs.push(`Tag: ${colAny.livestockTagNumber}`);
                                if (c.location) specs.push(`Loc: ${c.location}`);
                                const hasExtraDetails = specs.length > 0 || linkedFacs.length > 0;
                                const isExpanded = Boolean(expandedColIds[c.id]);

                                return (
                                  <React.Fragment key={c.id}>
                                    <tr className="hover:bg-[#EFF5FB] group">
                                      <td className="p-2.5 font-semibold whitespace-nowrap">
                                        <div className="flex items-center gap-1">
                                          {hasExtraDetails && (
                                            <button
                                              type="button"
                                              onClick={() =>
                                                setExpandedColIds((prev) => ({ ...prev, [c.id]: !prev[c.id] }))
                                              }
                                              className="p-0.5 text-slate-400 hover:text-[#00205B] rounded cursor-pointer"
                                              aria-label={isExpanded ? 'Collapse asset specs' : 'Expand asset specs'}
                                              title={isExpanded ? 'Hide specifications' : 'Show specifications & secured facilities'}
                                            >
                                              {isExpanded ? <ChevronDown className="w-3.5 h-3.5" /> : <ChevronRight className="w-3.5 h-3.5" />}
                                            </button>
                                          )}
                                          <button
                                            type="button"
                                            onClick={() => {
                                              if (onNavigate) {
                                                close360Modal();
                                                onNavigate('collateral', { collateralId: c.id, id: c.id });
                                              }
                                            }}
                                            className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer text-left font-mono"
                                            title="Open Collateral 360"
                                          >
                                            <span>{c.code}</span>
                                            <ArrowUpRight className="w-3 h-3 opacity-60 group-hover:opacity-100" />
                                          </button>
                                        </div>
                                        <div className="mt-1 flex flex-wrap gap-1">
                                          {c.ownerType === 'Third Party' || (c.ownerCif && selectedCustomer && c.ownerCif !== selectedCustomer.cif) ? (
                                            <span className="text-[10px] bg-purple-100 text-purple-800 px-1.5 py-0.5 rounded font-medium border border-purple-200">
                                              Third-Party
                                            </span>
                                          ) : (
                                            <span className="text-[10px] bg-emerald-100 text-emerald-800 px-1.5 py-0.5 rounded font-medium border border-emerald-200">
                                              Borrower
                                            </span>
                                          )}
                                          {linkedFacs.length > 1 && (
                                            <span className="text-[10px] bg-blue-100 text-blue-800 px-1.5 py-0.5 rounded font-medium border border-blue-200">
                                              Shared ({linkedFacs.length})
                                            </span>
                                          )}
                                        </div>
                                      </td>
                                      <td className="p-2.5 max-w-[230px]">
                                        <div className="truncate font-medium text-slate-800" title={c.description}>
                                          {c.description}
                                        </div>
                                        {hasExtraDetails && !isExpanded && (
                                          <button
                                            type="button"
                                            onClick={() =>
                                              setExpandedColIds((prev) => ({ ...prev, [c.id]: true }))
                                            }
                                            className="text-[10px] text-blue-700 hover:underline mt-0.5 cursor-pointer"
                                          >
                                            {specs.length > 0 ? `${specs.length} spec${specs.length > 1 ? 's' : ''}` : ''}
                                            {specs.length > 0 && linkedFacs.length > 0 ? ' • ' : ''}
                                            {linkedFacs.length > 0 ? `Secures ${linkedFacs.length} facilit${linkedFacs.length > 1 ? 'ies' : 'y'}` : ''}
                                          </button>
                                        )}
                                      </td>
                                      <td className="p-2.5 whitespace-nowrap">{c.category}</td>
                                      <td className="p-2.5 text-right tabular-nums whitespace-nowrap">
                                        {c.currency || 'ETB'} {formatEtbNumber(c.valuationAmount)}
                                      </td>
                                      <td className="p-2.5 text-center font-semibold whitespace-nowrap">{c.haircut || 0}%</td>
                                      <td className="p-2.5 text-right tabular-nums font-semibold text-[#00205B] whitespace-nowrap">
                                        {c.currency || 'ETB'} {formatEtbNumber(net)}
                                      </td>
                                      <td className="p-2.5 text-right tabular-nums whitespace-nowrap">
                                        {c.currency || 'ETB'} {formatEtbNumber(c.currentAllocation || 0)}
                                      </td>
                                      <td className="p-2.5 whitespace-nowrap">
                                        {colPolicy ? (
                                          <button
                                            type="button"
                                            onClick={() => setSelected360Policy(colPolicy)}
                                            className="inline-flex items-center gap-1 group/pol cursor-pointer text-left hover:opacity-85 transition"
                                            title={`Preview policy: ${colPolicy.policyNumber}`}
                                          >
                                            <StatusChip label={c.insuranceStatus || colPolicy.status || 'Insured'} />
                                            <Eye className="w-3.5 h-3.5 text-blue-600 opacity-70 group-hover/pol:opacity-100" />
                                          </button>
                                        ) : (
                                          <StatusChip label={c.insuranceStatus || 'Uninsured'} />
                                        )}
                                      </td>
                                      <td className="p-2.5 whitespace-nowrap">
                                        <StatusChip label={c.status} />
                                      </td>
                                    </tr>
                                    {isExpanded && (
                                      <tr className="bg-slate-50/90">
                                        <td colSpan={9} className="px-4 py-2.5 space-y-1.5 text-[11px]">
                                          {specs.length > 0 && (
                                            <div className="flex flex-wrap gap-1.5 font-mono text-slate-700">
                                              {specs.map((sp, i) => (
                                                <span key={i} className="bg-white border border-slate-200 px-2 py-0.5 rounded">
                                                  {sp}
                                                </span>
                                              ))}
                                            </div>
                                          )}
                                          {linkedFacs.length > 0 && (
                                            <div className="text-slate-600 flex flex-wrap items-center gap-1.5">
                                              <span className="font-semibold text-slate-700">Secures:</span>
                                              {linkedFacs.map((lf, idx) => (
                                                <span key={lf.id || idx} className="bg-blue-50 text-[#00205B] border border-blue-200 px-1.5 py-0.5 rounded font-mono">
                                                  {lf.accountNumber || lf.facilityId || lf.loanAccountId}
                                                </span>
                                              ))}
                                            </div>
                                          )}
                                        </td>
                                      </tr>
                                    )}
                                  </React.Fragment>
                                );
                              })
                            )}
                          </tbody>
                        </table>
                      </div>

                      {currentLinks.length > 0 && (
                        <div className="cims-card p-4 space-y-2 bg-slate-50 border border-[#E2E8F0]">
                          <h4 className="font-bold text-[#101828] text-xs">Facility-Collateral Allocations</h4>
                          <div className="overflow-x-auto w-full max-w-full">
                            <table className="w-full text-left text-xs min-w-[650px]">
                              <thead className="text-[#5B6472] font-semibold border-b border-[#E2E8F0] pb-1">
                                <tr>
                                  <th className="p-1.5 whitespace-nowrap">Facility Ref / Line</th>
                                  <th className="p-1.5 whitespace-nowrap">Collateral</th>
                                  <th className="p-1.5 whitespace-nowrap">Linkage Type</th>
                                  <th className="p-1.5 text-right whitespace-nowrap">Allocated Security Amount</th>
                                  <th className="p-1.5 whitespace-nowrap">Status</th>
                                </tr>
                              </thead>
                              <tbody className="divide-y divide-[#E2E8F0]">
                                {currentLinks.map((lnk) => {
                                  const facKey = (lnk.facilityId || lnk.loanAccountId || '').trim().toLowerCase();
                                  const lnkCurrency =
                                    (lnk as any).linkageCurrency ||
                                    facilityCurrencyByKey.get(facKey) ||
                                    'ETB';
                                  return (
                                    <tr key={lnk.id} className="hover:bg-white/80 group">
                                      <td className="p-1.5 font-semibold whitespace-nowrap">
                                        <button
                                          type="button"
                                          onClick={() => {
                                            if (onNavigate) {
                                              close360Modal();
                                              onNavigate('facilities', {
                                                facilityId: lnk.facilityId || lnk.loanAccountId,
                                                id: lnk.facilityId || lnk.loanAccountId,
                                              });
                                            }
                                          }}
                                          className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer font-mono"
                                          title="Open Facility 360"
                                        >
                                          <span>{lnk.facilityId || lnk.loanAccountId}</span>
                                          <ArrowUpRight className="w-3 h-3 opacity-60" />
                                        </button>
                                      </td>
                                      <td className="p-1.5 whitespace-nowrap">
                                        <button
                                          type="button"
                                          onClick={() => {
                                            if (onNavigate) {
                                              close360Modal();
                                              onNavigate('collateral', { collateralId: lnk.collateralId, id: lnk.collateralId });
                                            }
                                          }}
                                          className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer font-mono"
                                          title="Open Collateral 360"
                                        >
                                          <span>{lnk.collateralId}</span>
                                          <ArrowUpRight className="w-3 h-3 opacity-60" />
                                        </button>
                                      </td>
                                      <td className="p-1.5 whitespace-nowrap">{lnk.linkageType || 'Primary'}</td>
                                      <td className="p-1.5 text-right tabular-nums font-semibold whitespace-nowrap">
                                        {lnkCurrency} {formatEtbNumber(lnk.linkedAmount || lnk.allocatedAmount || 0)}
                                      </td>
                                      <td className="p-1.5 whitespace-nowrap">
                                        <StatusChip label={lnk.status || 'Active'} />
                                      </td>
                                    </tr>
                                  );
                                })}
                              </tbody>
                            </table>
                          </div>
                        </div>
                      )}
                    </div>
                  )}

                  {active360Tab === 'policies' && (
                    <div className="cims-card overflow-x-auto w-full max-w-full">
                      <table className="w-full text-left text-xs min-w-[780px]">
                        <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                          <tr>
                            <th className="p-2.5">Policy Number</th>
                            <th className="p-2.5">Linked Collateral</th>
                            <th className="p-2.5">Insurer</th>
                            <th className="p-2.5">Coverage Type</th>
                            <th className="p-2.5 text-right">Insured Amount</th>
                            <th className="p-2.5 text-right">Annual Premium</th>
                            <th className="p-2.5">Expiry Date</th>
                            <th className="p-2.5 text-center">Adequacy</th>
                            <th className="p-2.5">Status</th>
                            <th className="p-2.5 text-right">Actions</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E8F0]">
                          {currentPolicies.length === 0 ? (
                            <tr>
                              <td colSpan={10} className="p-6 text-center text-[#5B6472]">
                                No insurance policies found for this customer or pledged assets.
                              </td>
                            </tr>
                          ) : (
                            currentPolicies.map((p) => {
                              const colKey = (p.collateralId || '').trim().toLowerCase();
                              const matchedCol = colKey ? customerCollateralByIdOrCode.get(colKey) : undefined;
                              const covPct =
                                matchedCol && matchedCol.valuationAmount > 0
                                  ? ((p.insuredAmount || 0) / matchedCol.valuationAmount) * 100
                                  : null;

                              return (
                                <tr key={p.id} className="hover:bg-[#EFF5FB] group">
                                  <td className="p-2.5 font-semibold">
                                    <button
                                      type="button"
                                      onClick={() => setSelected360Policy(p)}
                                      className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer text-left"
                                      title="Preview policy details"
                                    >
                                      <span>{p.policyNumber}</span>
                                      <Eye className="w-3 h-3 opacity-60 group-hover:opacity-100 text-blue-600" />
                                    </button>
                                  </td>
                                  <td className="p-2.5">
                                    {matchedCol ? (
                                      <button
                                        type="button"
                                        onClick={() => {
                                          if (onNavigate) {
                                            close360Modal();
                                            onNavigate('collateral', { collateralId: matchedCol.id, id: matchedCol.id });
                                          }
                                        }}
                                        className="font-mono text-xs font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-0.5 cursor-pointer"
                                        title={`Open Collateral 360: ${matchedCol.description || matchedCol.code}`}
                                      >
                                        <span>{matchedCol.code}</span>
                                        <ArrowUpRight className="w-3 h-3 opacity-60" />
                                      </button>
                                    ) : (
                                      <span className="text-slate-500 font-mono text-[11px]">{p.collateralId || '—'}</span>
                                    )}
                                  </td>
                                  <td className="p-2.5">{p.insurerName}</td>
                                  <td className="p-2.5">{p.coverageType}</td>
                                  <td className="p-2.5 text-right tabular-nums font-semibold text-emerald-700">
                                    {(matchedCol?.currency || 'ETB')} {formatEtbNumber(p.insuredAmount)}
                                  </td>
                                  <td className="p-2.5 text-right tabular-nums">
                                    {(matchedCol?.currency || 'ETB')} {formatEtbNumber(p.premium)}
                                  </td>
                                  <td className="p-2.5">{formatDateDisplay(p.expiryDate)}</td>
                                  <td className="p-2.5 text-center whitespace-nowrap">
                                    {covPct !== null ? (
                                      <span
                                        className={`px-1.5 py-0.5 rounded text-[10px] font-bold tabular-nums ${
                                          covPct >= 100
                                            ? 'bg-emerald-100 text-emerald-800'
                                            : 'bg-amber-100 text-amber-800'
                                        }`}
                                        title="Computed vs collateral market valuation"
                                      >
                                        {covPct.toFixed(1)}% {covPct >= 100 ? 'Adequate' : 'Under'}
                                      </span>
                                    ) : (
                                      <span className="text-slate-500">—</span>
                                    )}
                                  </td>
                                  <td className="p-2.5"><StatusChip label={p.status} /></td>
                                  <td className="p-2.5 text-right whitespace-nowrap">
                                    {onNavigate && (
                                      <button
                                        type="button"
                                        onClick={() => {
                                          close360Modal();
                                          onNavigate('insurance', { policyId: p.id, id: p.id });
                                        }}
                                        className="py-0.5 px-2 text-[11px] text-slate-700 hover:text-[#00205B] border border-slate-200 hover:border-slate-300 rounded inline-flex items-center gap-1 cursor-pointer"
                                        title="Open policy in full Insurance Manager"
                                      >
                                        <ExternalLink className="w-3 h-3 text-slate-500" /> Manage
                                      </button>
                                    )}
                                  </td>
                                </tr>
                              );
                            })
                          )}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {active360Tab === 'documents' && (
                    <div className="cims-card overflow-x-auto w-full max-w-full">
                      <table className="w-full text-left text-xs min-w-[680px]">
                        <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                          <tr>
                            <th className="p-2.5">Document Title</th>
                            <th className="p-2.5">Type</th>
                            <th className="p-2.5">Linked Entity</th>
                            <th className="p-2.5">Version</th>
                            <th className="p-2.5">Upload Date</th>
                            <th className="p-2.5">Verification</th>
                            <th className="p-2.5">Status</th>
                            <th className="p-2.5 text-right">Action</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E8F0]">
                          {currentDocuments.length === 0 ? (
                            <tr>
                              <td colSpan={8} className="p-6 text-center text-[#5B6472]">
                                No documents uploaded.
                              </td>
                            </tr>
                          ) : (
                            currentDocuments.map((d) => {
                              const linkedColId = (d as any).collateralId || (d.entityType?.toLowerCase().includes('collateral') ? d.entityId : null);
                              const matchedCol = linkedColId
                                ? customerCollateralByIdOrCode.get(String(linkedColId).trim().toLowerCase())
                                : undefined;
                              return (
                                <tr key={d.id} className="hover:bg-[#EFF5FB]">
                                  <td className="p-2.5 font-semibold">{d.name}</td>
                                  <td className="p-2.5">{d.type}</td>
                                  <td className="p-2.5">
                                    {matchedCol && onNavigate ? (
                                      <button
                                        type="button"
                                        onClick={() => {
                                          close360Modal();
                                          onNavigate('collateral', { collateralId: matchedCol.id, id: matchedCol.id });
                                        }}
                                        className="font-mono font-bold text-blue-700 hover:underline inline-flex items-center gap-0.5 cursor-pointer"
                                      >
                                        {matchedCol.code}
                                        <ArrowUpRight className="w-3 h-3" />
                                      </button>
                                    ) : (
                                      <span className="text-slate-600 text-[11px]">
                                        {d.entityType || 'Customer'}{d.entityId ? ` (${d.entityId})` : ''}
                                      </span>
                                    )}
                                  </td>
                                  <td className="p-2.5 font-mono">v{d.version || 1}</td>
                                  <td className="p-2.5">{formatDateDisplay(d.uploadDate)}</td>
                                  <td className="p-2.5"><StatusChip label={d.verificationStatus || 'Pending'} /></td>
                                  <td className="p-2.5"><StatusChip label={d.status} /></td>
                                  <td className="p-2.5 text-right">
                                    {onNavigate && (
                                      <button
                                        type="button"
                                        onClick={() => {
                                          close360Modal();
                                          onNavigate('documents', { documentId: d.id, id: d.id });
                                        }}
                                        className="py-0.5 px-2 text-[11px] font-semibold text-[#00205B] border border-blue-200 bg-blue-50 hover:bg-blue-100 rounded inline-flex items-center gap-1 cursor-pointer"
                                      >
                                        <FolderOpen className="w-3 h-3" /> Open DMS
                                      </button>
                                    )}
                                  </td>
                                </tr>
                              );
                            })
                          )}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {active360Tab === 'approvals' && (
                    <div className="cims-card overflow-x-auto w-full max-w-full">
                      <table className="w-full text-left text-xs min-w-[680px]">
                        <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                          <tr>
                            <th className="p-2.5">Action Type</th>
                            <th className="p-2.5">Entity</th>
                            <th className="p-2.5">Maker</th>
                            <th className="p-2.5">Assigned Checker Role</th>
                            <th className="p-2.5">Submitted At</th>
                            <th className="p-2.5">Status</th>
                            <th className="p-2.5 text-right">Action</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E8F0]">
                          {currentApprovals.length === 0 ? (
                            <tr>
                              <td colSpan={7} className="p-6 text-center text-[#5B6472]">
                                No pending approvals for this customer.
                              </td>
                            </tr>
                          ) : (
                            currentApprovals.map((a) => (
                              <tr key={a.id} className="hover:bg-[#EFF5FB]">
                                <td className="p-2.5 font-semibold">{a.actionType}</td>
                                <td className="p-2.5">
                                  <span className="font-semibold text-slate-800">{a.entityType}</span>{' '}
                                  <span className="font-mono text-[11px] text-slate-500">({a.entityId})</span>
                                </td>
                                <td className="p-2.5">{a.makerId}</td>
                                <td className="p-2.5 font-semibold text-[#00205B]">{a.candidateRole}</td>
                                <td className="p-2.5 font-mono text-[11px]">{formatDateTimeDisplay(a.submittedAt)}</td>
                                <td className="p-2.5"><StatusChip label={a.status} /></td>
                                <td className="p-2.5 text-right">
                                  {onNavigate && (
                                    <button
                                      type="button"
                                      onClick={() => {
                                        close360Modal();
                                        onNavigate('approvals', { tab: 'pending', entityId: a.entityId, id: a.id });
                                      }}
                                      className="py-0.5 px-2 text-[11px] font-semibold text-[#00205B] border border-blue-200 bg-blue-50 hover:bg-blue-100 rounded inline-flex items-center gap-1 cursor-pointer"
                                    >
                                      <ClipboardCheck className="w-3 h-3" /> Open Inbox
                                    </button>
                                  )}
                                </td>
                              </tr>
                            ))
                          )}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {active360Tab === 'exceptions' && (
                    <div className="cims-card overflow-x-auto w-full max-w-full">
                      <table className="w-full text-left text-xs min-w-[650px]">
                        <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                          <tr>
                            <th className="p-2.5">Type</th>
                            <th className="p-2.5">Severity</th>
                            <th className="p-2.5">Description</th>
                            <th className="p-2.5">Assigned Role</th>
                            <th className="p-2.5">Status</th>
                            <th className="p-2.5 text-right">Action</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[#E2E8F0]">
                          {currentExceptions.length === 0 ? (
                            <tr>
                              <td colSpan={6} className="p-6 text-center text-[#5B6472]">
                                No exceptions logged for this customer.
                              </td>
                            </tr>
                          ) : (
                            currentExceptions.map((exc) => (
                              <tr key={exc.id} className="hover:bg-[#EFF5FB]">
                                <td className="p-2.5 font-semibold">{exc.exceptionType}</td>
                                <td className="p-2.5"><StatusChip label={exc.severity} /></td>
                                <td className="p-2.5">{exc.description}</td>
                                <td className="p-2.5">{exc.assignedToRole}</td>
                                <td className="p-2.5"><StatusChip label={exc.status} /></td>
                                <td className="p-2.5 text-right whitespace-nowrap">
                                  {onNavigate && (
                                    <button
                                      type="button"
                                      onClick={() => {
                                        close360Modal();
                                        onNavigate('exceptions', { exceptionId: exc.id, id: exc.id });
                                      }}
                                      className="py-0.5 px-2 text-[11px] font-semibold text-[#00205B] border border-blue-200 bg-blue-50 hover:bg-blue-100 rounded inline-flex items-center gap-1 cursor-pointer"
                                    >
                                      <ExternalLink className="w-3 h-3" /> Open
                                    </button>
                                  )}
                                </td>
                              </tr>
                            ))
                          )}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {active360Tab === 'audit' && (
                    <div className="space-y-3">
                      <div className="relative max-w-sm">
                        <Search className="w-3.5 h-3.5 absolute left-3 top-2.5 text-slate-400" />
                        <input
                          type="text"
                          value={auditSearch}
                          onChange={(e) => setAuditSearch(e.target.value)}
                          placeholder="Filter audit entries by actor, action, or field..."
                          className="w-full pl-8 pr-3 py-1.5 text-xs bg-slate-50 border border-slate-200 rounded-lg focus:outline-none focus:bg-white focus:ring-1 focus:ring-[#D48806]"
                        />
                      </div>
                      <div className="cims-card overflow-x-auto w-full max-w-full">
                        <table className="w-full text-left text-xs min-w-[750px]">
                          <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                            <tr>
                              <th className="p-2.5 whitespace-nowrap">Timestamp</th>
                              <th className="p-2.5">Actor</th>
                              <th className="p-2.5">Action</th>
                              <th className="p-2.5">Field</th>
                              <th className="p-2.5">Old Value</th>
                              <th className="p-2.5">New Value</th>
                              <th className="p-2.5">Comments</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-[#E2E8F0]">
                            {filteredAudits.length === 0 ? (
                              <tr>
                                <td colSpan={7} className="p-6 text-center text-[#5B6472]">
                                  {currentAudits.length === 0 ? 'No audit entries found.' : 'No audit entries match your filter.'}
                                </td>
                              </tr>
                            ) : (
                              filteredAudits.map((aud) => (
                                <tr key={aud.id} className="hover:bg-[#EFF5FB]">
                                  <td className="p-2.5 font-mono text-[11px] whitespace-nowrap">
                                    {formatDateTimeDisplay(aud.timestamp)}
                                  </td>
                                  <td className="p-2.5 whitespace-nowrap">
                                    <span className="font-semibold text-slate-800">{aud.userId}</span>{' '}
                                    <span className="text-[10px] text-slate-500">({aud.roleCode})</span>
                                  </td>
                                  <td className="p-2.5 font-semibold whitespace-nowrap">{aud.actionType}</td>
                                  <td className="p-2.5">{aud.fieldName || '—'}</td>
                                  <td className="p-2.5 max-w-[160px] truncate text-[#5B6472]" title={aud.oldValue || ''}>
                                    {aud.oldValue || '—'}
                                  </td>
                                  <td className="p-2.5 max-w-[160px] truncate font-semibold text-emerald-800" title={aud.newValue || ''}>
                                    {aud.newValue || '—'}
                                  </td>
                                  <td className="p-2.5 max-w-[220px] truncate" title={aud.comments || ''}>
                                    {aud.comments || '—'}
                                  </td>
                                </tr>
                              ))
                            )}
                          </tbody>
                        </table>
                      </div>
                    </div>
                  )}
                </>
              )}
            </div>
          </>
        )}
      </Modal>

      {/* Inline Policy Details Modal within Customer 360 (topmost Escape stack handled by Modal) */}
      <Modal
        isOpen={Boolean(selected360Policy)}
        onClose={() => setSelected360Policy(null)}
        size="lg"
        zIndexClass="z-[70]"
        ariaLabel={selected360Policy ? `Policy preview: ${selected360Policy.policyNumber}` : 'Policy preview'}
        headerClassName="bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white p-4 flex justify-between items-start gap-3 shrink-0"
        title={
          selected360Policy ? (
            <span className="flex flex-wrap items-center gap-2 text-white">
              <Shield className="w-4 h-4 text-[#D48806]" />
              <span className="font-bold text-base">{selected360Policy.policyNumber}</span>
              <StatusChip label={selected360Policy.status} />
            </span>
          ) : null
        }
        subtitle={
          selected360Policy ? (
            <span className="text-slate-300 text-xs">
              {selected360Policy.insurerName} • {selected360Policy.coverageType}
            </span>
          ) : null
        }
        footer={
          selected360Policy ? (
            <div className="w-full flex justify-between items-center gap-2">
              <button type="button" onClick={() => setSelected360Policy(null)} className="btn-secondary py-1.5 px-3 text-xs">
                Close Preview
              </button>
              {onNavigate && (
                <button
                  type="button"
                  onClick={() => {
                    const polId = selected360Policy.id;
                    setSelected360Policy(null);
                    close360Modal();
                    onNavigate('insurance', { policyId: polId, id: polId });
                  }}
                  className="btn-primary py-1.5 px-3 text-xs inline-flex items-center gap-1.5"
                >
                  <span>Open in Full Insurance Manager</span>
                  <ExternalLink className="w-3.5 h-3.5" />
                </button>
              )}
            </div>
          ) : null
        }
      >
        {selected360Policy && (
          <div className="space-y-4 text-xs">
            <div className="grid grid-cols-2 gap-3 bg-slate-50 p-3 rounded-lg border border-slate-200">
              <div>
                <span className="text-slate-500">Sum Insured:</span>
                <div className="font-bold text-sm text-emerald-700 tabular-nums">
                  ETB {formatEtbNumber(selected360Policy.insuredAmount)}
                </div>
              </div>
              <div>
                <span className="text-slate-500">Annual Premium:</span>
                <div className="font-bold text-sm text-[#00205B] tabular-nums">
                  ETB {formatEtbNumber(selected360Policy.premium)}
                </div>
              </div>
              <div>
                <span className="text-slate-500">Effective Date:</span>
                <div className="font-medium text-slate-800">{formatDateDisplay(selected360Policy.effectiveDate)}</div>
              </div>
              <div>
                <span className="text-slate-500">Expiry Date:</span>
                <div className="font-medium text-slate-800 flex items-center gap-1.5">
                  <span>{formatDateDisplay(selected360Policy.expiryDate)}</span>
                  {selected360Policy.expiryDate && new Date(selected360Policy.expiryDate) < new Date() && (
                    <StatusChip label="Expired" />
                  )}
                </div>
              </div>
            </div>

            {(() => {
              const colKey = (selected360Policy.collateralId || '').trim().toLowerCase();
              const matchedCol = colKey ? customerCollateralByIdOrCode.get(colKey) : undefined;
              if (!matchedCol) return null;
              const covPct =
                matchedCol.valuationAmount > 0
                  ? ((selected360Policy.insuredAmount || 0) / matchedCol.valuationAmount) * 100
                  : 0;
              return (
                <div className="bg-slate-50 rounded-xl p-3 border border-slate-200 space-y-2">
                  <div className="font-bold text-xs text-[#00205B] flex items-center justify-between">
                    <span>Pledged Collateral Asset</span>
                    <button
                      type="button"
                      onClick={() => {
                        setSelected360Policy(null);
                        close360Modal();
                        onNavigate?.('collateral', { collateralId: matchedCol.id, id: matchedCol.id });
                      }}
                      className="font-mono text-blue-700 hover:underline font-bold inline-flex items-center gap-0.5 cursor-pointer"
                    >
                      {matchedCol.code}
                      <ArrowUpRight className="w-3 h-3" />
                    </button>
                  </div>
                  <div className="grid grid-cols-2 gap-2 text-xs">
                    <div>
                      <span className="text-slate-500">Category:</span> {matchedCol.category}
                    </div>
                    <div>
                      <span className="text-slate-500">Market Value:</span> {matchedCol.currency || 'ETB'}{' '}
                      {formatEtbNumber(matchedCol.valuationAmount)}
                    </div>
                    <div className="col-span-2">
                      <span className="text-slate-500">Asset Description:</span> {matchedCol.description}
                    </div>
                    <div className="col-span-2 pt-1 border-t border-slate-200 flex items-center justify-between">
                      <span className="text-slate-500">Insurance Coverage Ratio:</span>
                      <span className={`font-bold tabular-nums ${covPct >= 100 ? 'text-emerald-700' : 'text-amber-700'}`}>
                        {covPct.toFixed(1)}% {covPct >= 100 ? '(Adequate)' : '(Under-Insured)'}
                      </span>
                    </div>
                  </div>
                </div>
              );
            })()}

            <div className="grid grid-cols-3 gap-2 text-[11px] bg-slate-50 p-2.5 rounded border border-slate-200">
              <div>
                <span className="text-slate-500">Policy Version:</span> <strong>v{selected360Policy.version || 1}</strong>
              </div>
              <div>
                <span className="text-slate-500">Authorization:</span>{' '}
                <strong>{selected360Policy.authStat === 'A' ? 'Authorized' : 'Pending'}</strong>
              </div>
              <div>
                <span className="text-slate-500">Record Status:</span>{' '}
                <strong>{selected360Policy.recordStat === 'O' ? 'Open' : 'Closed'}</strong>
              </div>
            </div>
          </div>
        )}
      </Modal>

      {/* Maintain / Edit Customer Modal */}
      <Modal
        isOpen={showMaintainModal && Boolean(selectedCustomer)}
        onClose={() => setShowMaintainModal(false)}
        size="md"
        zIndexClass="z-[60]"
        ariaLabel="Maintain Customer Details"
        headerClassName="p-4 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex justify-between items-center shrink-0"
        title={<span className="text-sm font-bold text-white">Maintain Customer Details</span>}
        subtitle={
          selectedCustomer ? (
            <span className="text-[11px] text-slate-300">
              {selectedCustomer.name} ({selectedCustomer.cif}) — changes route to Checker Approval
            </span>
          ) : null
        }
        footer={
          <>
            <button type="button" onClick={() => setShowMaintainModal(false)} className="btn-secondary text-xs">
              Cancel
            </button>
            <button
              type="button"
              onClick={submitMaintain}
              disabled={maintainSubmitting || !hasMaintainChanges}
              className="btn-primary text-xs disabled:opacity-50"
            >
              {maintainSubmitting ? 'Submitting…' : 'Submit to Checker'}
            </button>
          </>
        }
      >
        {selectedCustomer && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              submitMaintain();
            }}
            className="space-y-4 text-xs"
          >
            {maintainError && (
              <div className="bg-red-50 border border-red-200 text-red-700 rounded-md p-2.5 text-[11px] font-medium">
                {maintainError}
              </div>
            )}

            {isCbsOriginated(selectedCustomer) ? (
              <div className="p-2.5 bg-amber-50 border border-amber-200 rounded text-[11px] text-amber-900 flex items-center justify-between gap-2">
                <span>
                  <strong>CBS-Synced Customer:</strong> Core master fields are synced from Core Banking and read-only.
                </span>
                <span className="px-2 py-0.5 bg-amber-200 text-amber-900 rounded font-semibold text-[10px] shrink-0">
                  CBS-SYNCED
                </span>
              </div>
            ) : (
              <div className="p-2.5 bg-blue-50 border border-blue-200 rounded text-[11px] text-blue-900 flex items-center justify-between gap-2">
                <span>
                  <strong>Manual Entry Customer:</strong> Core identity master fields remain read-only post-authorization.
                </span>
                <span className="px-2 py-0.5 bg-blue-200 text-blue-900 rounded font-semibold text-[10px] shrink-0">
                  MANUAL
                </span>
              </div>
            )}

            <div className="p-3 bg-gray-50 border border-[#E2E8F0] rounded space-y-2">
              <div className="text-[11px] font-bold text-gray-700 uppercase tracking-wide flex items-center justify-between">
                <span>Customer Master Identity (Read-Only)</span>
                <span className="text-[10px] text-gray-500 font-normal">Controlled Master Data</span>
              </div>
              <div className="grid grid-cols-2 gap-2 text-[11px]">
                <div>
                  <span className="text-gray-500 block">CIF:</span>
                  <span className="font-semibold text-gray-800 font-mono">{selectedCustomer.cif}</span>
                </div>
                <div>
                  <span className="text-gray-500 block">Customer Type:</span>
                  <span className="font-semibold text-gray-800">{selectedCustomer.customerType}</span>
                </div>
                <div className="col-span-2">
                  <span className="text-gray-500 block">Full / Business Name:</span>
                  <span className="font-semibold text-gray-800">{selectedCustomer.name}</span>
                </div>
                {selectedCustomer.taxIdNo && (
                  <div>
                    <span className="text-gray-500 block">TIN / Tax ID:</span>
                    <span className="font-semibold text-gray-800 font-mono">{selectedCustomer.taxIdNo}</span>
                  </div>
                )}
                {selectedCustomer.nationalId && (
                  <div>
                    <span className="text-gray-500 block">National ID / Passport:</span>
                    <span className="font-semibold text-gray-800 font-mono">{selectedCustomer.nationalId}</span>
                  </div>
                )}
                {selectedCustomer.businessRegNo && (
                  <div>
                    <span className="text-gray-500 block">Business Reg No:</span>
                    <span className="font-semibold text-gray-800 font-mono">{selectedCustomer.businessRegNo}</span>
                  </div>
                )}
                {selectedCustomer.dobOrIncorp && (
                  <div>
                    <span className="text-gray-500 block">
                      {selectedCustomer.customerType === 'Individual' ? 'Date of Birth' : 'Date of Incorporation'}:
                    </span>
                    <span className="font-semibold text-gray-800">{formatDateDisplay(selectedCustomer.dobOrIncorp)}</span>
                  </div>
                )}
                {selectedCustomer.gender && (
                  <div>
                    <span className="text-gray-500 block">Gender:</span>
                    <span className="font-semibold text-gray-800">{selectedCustomer.gender}</span>
                  </div>
                )}
              </div>
            </div>

            <div className="text-[11px] font-bold text-gray-700 uppercase tracking-wide pt-1">
              CIMS-Maintained Relationship &amp; Contact Details
            </div>

            <div>
              <label className="block font-semibold text-[#101828] mb-1">Phone (CIMS Maintained)</label>
              <input
                value={maintainFields.phone || ''}
                onChange={(e) => setMaintainFields({ ...maintainFields, phone: e.target.value })}
                className="w-full p-2 border border-[#E2E8F0] rounded"
              />
            </div>
            <div>
              <label className="block font-semibold text-[#101828] mb-1">Email (CIMS Maintained)</label>
              <input
                value={maintainFields.email || ''}
                onChange={(e) => setMaintainFields({ ...maintainFields, email: e.target.value })}
                className="w-full p-2 border border-[#E2E8F0] rounded"
              />
            </div>
            <div>
              <label className="block font-semibold text-[#101828] mb-1">Address (CIMS Maintained)</label>
              <textarea
                value={maintainFields.address || ''}
                onChange={(e) => setMaintainFields({ ...maintainFields, address: e.target.value })}
                className="w-full p-2 border border-[#E2E8F0] rounded"
                rows={2}
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Risk Rating (CIMS Maintained)</label>
                <select
                  value={maintainFields.riskRating || ''}
                  onChange={(e) => setMaintainFields({ ...maintainFields, riskRating: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                >
                  {['Low', 'Medium', 'High', 'Watch'].map((r) => (
                    <option key={r} value={r}>
                      {r}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Segment (CIMS Maintained)</label>
                <select
                  value={maintainFields.segment || ''}
                  onChange={(e) => setMaintainFields({ ...maintainFields, segment: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                >
                  {availableSegments.map((s) => (
                    <option key={s.id} value={s.name}>
                      {s.name}
                    </option>
                  ))}
                </select>
              </div>
            </div>
            <div>
              <label className="block font-semibold text-[#101828] mb-1">Operating Branch (CIMS Maintained)</label>
              <select
                value={maintainFields.branch || ''}
                onChange={(e) => setMaintainFields({ ...maintainFields, branch: e.target.value })}
                className="w-full p-2 border border-[#E2E8F0] rounded"
              >
                {availableBranches.map((b) => (
                  <option key={b.id} value={b.name}>
                    {b.name}
                  </option>
                ))}
              </select>
            </div>
          </form>
        )}
      </Modal>
    </div>
  );
};
