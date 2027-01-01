import { showNotice } from '../../utils/feedback';
import { formatEtbNumber } from '../../utils/format.ts';
import { fetchAllPagedRecords } from '../../utils/gridExport';
import React, { useState, useEffect } from 'react';
import { CreditCard, Building2, Eye, ShieldCheck, AlertCircle, FileCheck, Layers, ArrowUpRight, Plus, X, AlertTriangle } from 'lucide-react';
import {
  LoanAccount,
  Customer,
  Collateral,
  LoanCollateralLink,
  InsurancePolicy,
  FacilityCollateralSummaryDto,
  CollateralFacilityLinkDto,
  UserSession,
} from '../../types';
import { DataGrid, ColumnDef } from '../layout/DataGrid';
import { StatusChip } from '../layout/StatusChip';
import { CircularProgress } from '../layout/CircularProgress';
import { cimsApi } from '../../api/cimsApi';
import { CollateralFacilityLinkModal } from '../relationships/CollateralFacilityLinkModal';
import { RelationshipHistoryModal } from '../relationships/RelationshipHistoryModal';
import { CbsRelationshipReconcileModal } from '../relationships/CbsRelationshipReconcileModal';

interface FacilityManagerProps {
  facilities: LoanAccount[];
  customers: Customer[];
  collaterals: Collateral[];
  links: LoanCollateralLink[];
  policies: InsurancePolicy[];
  initialFacilityId?: string | null;
  currentUser?: UserSession;
  selectedSegment?: string;
  onNavigate?: (page: string, params?: Record<string, any>) => void;
  onRefreshData?: () => void | Promise<void>;
}

export const FacilityManager: React.FC<FacilityManagerProps> = ({
  facilities,
  customers,
  collaterals,
  links,
  policies,
  initialFacilityId,
  currentUser,
  selectedSegment,
  onNavigate,
  onRefreshData,
}) => {
  const [selectedFacility, setSelectedFacility] = useState<LoanAccount | null>(null);
  const [showDetailModal, setShowDetailModal] = useState(false);
  const [activeTab, setActiveTab] = useState<'details' | 'collateral' | 'policies'>('details');

  const [securingSummary, setSecuringSummary] = useState<FacilityCollateralSummaryDto | null>(null);
  const [loadingSecuring, setLoadingSecuring] = useState<boolean>(false);
  const [showLinkModal, setShowLinkModal] = useState<boolean>(false);
  const [linkModalMode, setLinkModalMode] = useState<'create' | 'edit'>('create');
  const [linkToEdit, setLinkToEdit] = useState<CollateralFacilityLinkDto | null>(null);
  const [showHistoryModal, setShowHistoryModal] = useState<boolean>(false);
  const [historyLinkId, setHistoryLinkId] = useState<string>('');
  const [historyRef, setHistoryRef] = useState<string>('');
  const [showReconcileModal, setShowReconcileModal] = useState<boolean>(false);
  const [endingLinkTarget, setEndingLinkTarget] = useState<CollateralFacilityLinkDto | null>(null);
  const [endingLinkReason, setEndingLinkReason] = useState<string>('Obligation settled or facility closed');
  const [endingLinkSubmitting, setEndingLinkSubmitting] = useState<boolean>(false);

  const [pagedFacilities, setPagedFacilities] = useState<LoanAccount[]>(facilities);
  const [totalFacilities, setTotalFacilities] = useState<number>(facilities.length);
  const [facPage, setFacPage] = useState<number>(1);
  const [facPageSize, setFacPageSize] = useState<number>(25);
  const [facSearch, setFacSearch] = useState<string>('');
  const [facLoading, setFacLoading] = useState<boolean>(false);

  useEffect(() => {
    if (!showDetailModal) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !showLinkModal) {
        setShowDetailModal(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [showDetailModal, showLinkModal]);

  useEffect(() => {
    setFacPage(1);
  }, [selectedSegment]);

  useEffect(() => {
    let active = true;
    const trimmedSearch = facSearch.trim();
    const timer = setTimeout(async () => {
      setFacLoading(true);
      try {
        const segParam = selectedSegment && selectedSegment !== 'ALL' ? selectedSegment : '';
        const res = await cimsApi.getPagedFacilities(facPage - 1, facPageSize, trimmedSearch, segParam);
        if (active && res && Array.isArray(res.content)) {
          setPagedFacilities(res.content);
          setTotalFacilities(res.totalElements ?? res.content.length);
        }
      } catch (e) {
        if (active) {
          const q = trimmedSearch.toLowerCase();
          const filtered = facilities.filter((f) => {
            if (selectedSegment && selectedSegment !== 'ALL' && f.segment?.toLowerCase() !== selectedSegment.toLowerCase()) {
              return false;
            }
            if (!q) return true;
            const cust = customers.find((c) => c.id === f.customerId || c.cif === f.customerId);
            return [
              f.lineCode,
              f.loanReference,
              f.customerId,
              (f as any).customerName,
              cust?.name,
              cust?.cif,
              f.facilityType,
              f.branch,
              f.segment,
            ].some((v) => String(v || '').toLowerCase().includes(q));
          });
          setPagedFacilities(filtered);
          setTotalFacilities(filtered.length);
        }
      } finally {
        if (active) setFacLoading(false);
      }
    }, trimmedSearch ? 250 : 0);
    return () => { active = false; clearTimeout(timer); };
  }, [facPage, facPageSize, facSearch, selectedSegment, facilities, customers]);

  const loadSecuringCollaterals = async (facId: string) => {
    setLoadingSecuring(true);
    try {
      const data = await cimsApi.getFacilitySecuringCollaterals(facId);
      setSecuringSummary(data);
    } catch (e) {
      console.warn('Failed to load securing collaterals:', e);
    } finally {
      setLoadingSecuring(false);
    }
  };

  useEffect(() => {
    if (selectedFacility && showDetailModal) {
      loadSecuringCollaterals(selectedFacility.id);
    } else if (!selectedFacility) {
      setSecuringSummary(null);
    }
  }, [selectedFacility, showDetailModal]);

  useEffect(() => {
    if (!initialFacilityId) return;
    const target = initialFacilityId.trim().toLowerCase();
    const pool = [...pagedFacilities, ...facilities];
    const found = pool.find(
      (f) =>
        f.id?.toLowerCase() === target ||
        f.lineCode?.toLowerCase() === target ||
        f.loanReference?.toLowerCase() === target
    );
    if (found) {
      setSelectedFacility(found);
      setShowDetailModal(true);
      return;
    }
    let active = true;
    cimsApi.getPagedFacilities(0, 10, initialFacilityId, '').then((res) => {
      if (!active || !res?.content?.length) return;
      const remoteMatch = res.content.find(
        (f: LoanAccount) =>
          f.id?.toLowerCase() === target ||
          f.lineCode?.toLowerCase() === target ||
          f.loanReference?.toLowerCase() === target
      ) || res.content[0];
      if (remoteMatch) {
        setSelectedFacility(remoteMatch);
        setShowDetailModal(true);
      }
    }).catch(() => {});
    return () => { active = false; };
  }, [initialFacilityId, facilities]);

  const isRevolvingFacilityType = (facType?: string): boolean => {
    const ft = (facType || '').trim().toLowerCase();
    return (
      ft.includes('revolving') ||
      ft.includes('overdraft') ||
      ft.includes('line of credit') ||
      ft.includes('credit line') ||
      ft.endsWith(' od') ||
      ft === 'od'
    );
  };

  const facilityColumns: ColumnDef<LoanAccount>[] = [
    {
      header: 'Loan Ref No.',
      accessorKey: 'loanReference',
      getValue: (r) => r.loanReference || r.lineCode || r.accountNumber || '',
      cell: (r) => <span className="font-mono font-semibold text-[#00205B]">{r.loanReference || r.lineCode || r.accountNumber || '—'}</span>,
      sortable: true,
    },
    {
      header: 'Customer',
      getValue: (r) => {
        const cust = customers.find((c) => c.id === r.customerId || c.cif === r.customerId);
        return cust ? cust.name : ((r as any).customerName || r.customerId || '');
      },
      cell: (r) => {
        const cust = customers.find((c) => c.id === r.customerId || c.cif === r.customerId);
        const displayName = cust ? cust.name : ((r as any).customerName || r.customerId);
        return (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              if (onNavigate) onNavigate('customers', { customerId: cust?.id || r.customerId, cif: cust?.cif || r.customerId });
            }}
            className="text-left font-medium text-blue-700 hover:text-blue-900 hover:underline flex items-center gap-1 cursor-pointer"
            title="Open Customer 360"
          >
            <span>{displayName}</span>
            <ArrowUpRight className="w-3 h-3 opacity-60 inline" />
          </button>
        );
      },
      sortable: true,
    },
    { header: 'Facility Type', accessorKey: 'facilityType' },
    {
      header: 'Outstanding',
      accessorKey: 'outstandingBalance',
      align: 'right',
      cell: (r) => {
        const unsynced =
          (!r.cbsSyncStatus || /not.?synced|unavailable/i.test(r.cbsSyncStatus)) &&
          !r.cbsSyncedAt &&
          (r.outstandingBalance ?? 0) === 0 &&
          (r.approvedLimit ?? 0) === 0;
        if (unsynced) return <span className="text-slate-400 italic">Not synced</span>;
        return `${r.lineCurrency || 'ETB'} ${formatEtbNumber(r.outstandingBalance)}`;
      },
    },
    {
      header: 'Pledged Collateral',
      align: 'center',
      getValue: (r) => {
        if (typeof (r as any).linkedAssetCount === 'number') return (r as any).linkedAssetCount;
        return links.filter((l) =>
          l.loanAccountId === r.id || l.facilityId === r.id ||
          l.loanAccountId === r.lineCode || l.facilityId === r.lineCode ||
          l.loanAccountId === r.loanReference || l.facilityId === r.loanReference
        ).length;
      },
      cell: (r) => {
        const facLinks = links.filter((l) =>
          l.loanAccountId === r.id || l.facilityId === r.id ||
          l.loanAccountId === r.lineCode || l.facilityId === r.lineCode ||
          l.loanAccountId === r.loanReference || l.facilityId === r.loanReference
        );
        const colCount = typeof (r as any).linkedAssetCount === 'number'
          ? (r as any).linkedAssetCount
          : facLinks.length;
        return (
          <button
            onClick={(e) => {
              e.stopPropagation();
              setSelectedFacility(r);
              setActiveTab('collateral');
              setShowDetailModal(true);
            }}
            className="flex items-center gap-1 text-[11px] font-semibold text-blue-700 hover:text-blue-900 hover:underline"
            title="View linked collateral"
          >
            <Building2 className="w-3.5 h-3.5 text-blue-600" />
            <span>{colCount} {colCount === 1 ? 'Asset' : 'Assets'}</span>
          </button>
        );
      },
    },
    {
      header: 'Insurance Coverage',
      align: 'center',
      getValue: (r) => {
        const facLinks = links.filter((l) =>
          l.loanAccountId === r.id || l.facilityId === r.id ||
          l.loanAccountId === r.lineCode || l.facilityId === r.lineCode ||
          l.loanAccountId === r.loanReference || l.facilityId === r.loanReference
        );
        const colIds = facLinks.map((l) => l.collateralId);
        const facCols = collaterals.filter((c) => colIds.includes(c.id) || colIds.includes(c.code));
        const facColIds = facCols.map((c) => c.id);
        const facColCodes = facCols.map((c) => c.code);
        return policies.filter((p) =>
          p.collateralId && (facColIds.includes(p.collateralId) || facColCodes.includes(p.collateralId) || colIds.includes(p.collateralId))
        ).length;
      },
      cell: (r) => {
        const facLinks = links.filter((l) =>
          l.loanAccountId === r.id || l.facilityId === r.id ||
          l.loanAccountId === r.lineCode || l.facilityId === r.lineCode ||
          l.loanAccountId === r.loanReference || l.facilityId === r.loanReference
        );
        const colIds = facLinks.map((l) => l.collateralId);
        const facCols = collaterals.filter((c) => colIds.includes(c.id) || colIds.includes(c.code));
        const facColIds = facCols.map((c) => c.id);
        const facColCodes = facCols.map((c) => c.code);
        const facPolicies = policies.filter((p) =>
          p.collateralId && (facColIds.includes(p.collateralId) || facColCodes.includes(p.collateralId) || colIds.includes(p.collateralId))
        );
        const totalCover = facPolicies.reduce((sum, p) => sum + (p.insuredAmount || 0), 0);
        const isCovered = (r.outstandingBalance || 0) > 0 && totalCover >= (r.outstandingBalance || 0);
        return (
          <button
            onClick={(e) => {
              e.stopPropagation();
              setSelectedFacility(r);
              setActiveTab('policies');
              setShowDetailModal(true);
            }}
            className="flex items-center gap-1 text-[11px] font-semibold hover:underline"
            title="View securing insurance policies"
          >
            <ShieldCheck className={`w-3.5 h-3.5 ${facPolicies.length > 0 ? 'text-emerald-600' : 'text-slate-400'}`} />
            <span>{facPolicies.length} {facPolicies.length === 1 ? 'Policy' : 'Policies'}</span>
          </button>
        );
      },
    },
    { header: 'Segment', accessorKey: 'segment' },
    { header: 'Branch', accessorKey: 'branch' },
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
        <div className="flex items-center justify-end gap-1.5">
          <button
            onClick={(e) => {
              e.stopPropagation();
              setSelectedFacility(r);
              setShowDetailModal(true);
            }}
            className="btn-secondary py-1 px-2.5 text-xs flex items-center gap-1.5"
          >
            <Eye className="w-3.5 h-3.5" />
            View
          </button>
          <button
            onClick={(e) => {
              e.stopPropagation();
              setSelectedFacility(r);
              setLinkToEdit(null);
              setLinkModalMode('create');
              setShowLinkModal(true);
            }}
            className="btn-primary py-1 px-2.5 text-xs flex items-center gap-1 bg-emerald-700 hover:bg-emerald-800 text-white font-medium rounded"
            title="Allocate collateral security to this loan"
          >
            <Plus className="w-3.5 h-3.5" />
            Allocate Collateral
          </button>
        </div>
      ),
    },
  ];

  // Linked collateral items for the selected facility (matching by id, lineCode, and loanReference)
  const facilityLinks = selectedFacility
    ? links.filter((l) =>
      l.loanAccountId === selectedFacility.id ||
      l.facilityId === selectedFacility.id ||
      l.loanAccountId === selectedFacility.lineCode ||
      l.facilityId === selectedFacility.lineCode ||
      l.loanAccountId === selectedFacility.loanReference ||
      l.facilityId === selectedFacility.loanReference
    )
    : [];

  const linkedColIds = facilityLinks.map((l) => l.collateralId);
  const linkedCollaterals = collaterals.filter((c) =>
    linkedColIds.includes(c.id) || linkedColIds.includes(c.code)
  );

  // Linked policies for all collaterals securing this facility (merging authoritative backend policies + props)
  const linkedColIdList = linkedCollaterals.map(c => c.id);
  const linkedColCodeList = linkedCollaterals.map(c => c.code);
  const summaryColIds = (securingSummary?.securingCollaterals || []).map((c) => c.collateralId).filter(Boolean);
  const summaryColCodes = (securingSummary?.securingCollaterals || []).map((c) => c.collateralCode).filter(Boolean) as string[];
  const mergedPolicyMap = new Map<string, InsurancePolicy>();
  (securingSummary?.securingPolicies || []).forEach((p) => {
    if (p?.id) mergedPolicyMap.set(p.id, p);
  });
  policies.forEach((p) => {
    if (
      p?.id &&
      !mergedPolicyMap.has(p.id) &&
      p.collateralId &&
      (
        linkedColIdList.includes(p.collateralId) ||
        linkedColCodeList.includes(p.collateralId) ||
        linkedColIds.includes(p.collateralId) ||
        summaryColIds.includes(p.collateralId) ||
        summaryColCodes.includes(p.collateralId)
      )
    ) {
      mergedPolicyMap.set(p.id, p);
    }
  });
  const linkedPolicies = Array.from(mergedPolicyMap.values());

  // Authoritative summary values: prefer live backend securingSummary over potentially truncated /api/state props
  const effectiveCurrency = securingSummary?.currency || selectedFacility?.lineCurrency || 'ETB';
  const effectiveLinkedCollateralCount =
    securingSummary !== null
      ? (securingSummary.linkedCollateralCount ?? securingSummary.securingCollaterals?.length ?? 0)
      : linkedCollaterals.length;
  const totalPledgedValue =
    securingSummary !== null
      ? Number(securingSummary.totalMarketValuation ?? 0)
      : linkedCollaterals.reduce((sum, c) => sum + (c.valuationAmount || 0), 0);
  const totalNetSecurityValue =
    securingSummary !== null
      ? Number(securingSummary.totalNetCollateralValue ?? 0)
      : linkedCollaterals.reduce((sum, c) => sum + ((c.valuationAmount || 0) * (1 - (c.haircut || 0) / 100)), 0);
  const totalAllocatedSecurity =
    securingSummary !== null
      ? Number(securingSummary.totalAllocatedCollateral ?? 0)
      : facilityLinks.reduce((sum, l) => sum + (l.allocatedAmount || l.linkedAmount || 0), 0);
  const totalInsuredAmount =
    securingSummary !== null && securingSummary.totalRecognizedInsurance !== undefined
      ? Number(securingSummary.totalRecognizedInsurance)
      : linkedPolicies.reduce((sum, p) => sum + (p.insuredAmount || 0), 0);
  const effectiveApprovedLimit =
    securingSummary !== null && securingSummary.approvedLimit !== undefined
      ? Number(securingSummary.approvedLimit)
      : Number(selectedFacility?.approvedLimit ?? 0);
  const outstandingExposure =
    securingSummary !== null && securingSummary.outstandingBalance !== undefined
      ? Number(securingSummary.outstandingBalance)
      : Number(selectedFacility?.outstandingBalance ?? 0);
  const effectiveRevolvingLine =
    securingSummary !== null && securingSummary.revolvingLine !== undefined
      ? Boolean(securingSummary.revolvingLine)
      : (Boolean(selectedFacility?.revolvingLine) || isRevolvingFacilityType(selectedFacility?.facilityType));
  const effectiveAvailableAmount = (() => {
    if (securingSummary !== null && securingSummary.availableAmount !== undefined) {
      return Number(securingSummary.availableAmount);
    }
    const storedAvail = Number(selectedFacility?.availableAmount ?? 0);
    if (storedAvail > 0) return storedAvail;
    if (effectiveRevolvingLine) {
      return Math.max(0, effectiveApprovedLimit - Math.max(0, outstandingExposure));
    }
    if (outstandingExposure <= 0 && effectiveApprovedLimit > 0) {
      return effectiveApprovedLimit;
    }
    return 0;
  })();
  const effectiveSyncStatus = securingSummary?.cbsSyncStatus ?? selectedFacility?.cbsSyncStatus;
  const effectiveSyncedAt = securingSummary?.cbsSyncedAt ?? selectedFacility?.cbsSyncedAt;
  const isCbsBalanceUnavailable =
    (!effectiveSyncStatus || /not.?synced|unavailable/i.test(effectiveSyncStatus)) &&
    !effectiveSyncedAt &&
    effectiveApprovedLimit === 0 &&
    outstandingExposure === 0;
  const effectiveCollateralCoveragePct =
    securingSummary !== null
      ? Number(securingSummary.collateralCoveragePct ?? 0)
      : (outstandingExposure > 0 ? (totalAllocatedSecurity / outstandingExposure) * 100 : (totalAllocatedSecurity > 0 ? 100 : 0));
  const coveragePct = outstandingExposure > 0 ? (totalInsuredAmount / outstandingExposure) * 100 : totalInsuredAmount > 0 ? 100 : 0;

  return (
    <div className="p-6 space-y-6">
      <DataGrid
        title="Credit Facilities & Loans"
        subtitle="Core Banking Credit Lines, Pledged Securities, and Insurance Adequacy"
        data={pagedFacilities}
        columns={facilityColumns}
        keyExtractor={(f) => f.id}
        searchPlaceholder="Search by Loan Ref, Line Code, CIF, or Customer Name..."
        exportConfig={{
          fileNamePrefix: 'dashen_cbaims_facilities',
          sheetName: 'Facilities',
          subtitle: selectedSegment && selectedSegment !== 'ALL' ? `Segment: ${selectedSegment}` : 'Segment: All',
          fetchAllRows: async (q) => {
            const segParam = selectedSegment && selectedSegment !== 'ALL' ? selectedSegment : '';
            try {
              return await fetchAllPagedRecords((page, size) => cimsApi.getPagedFacilities(page, size, q.trim(), segParam));
            } catch {
              return pagedFacilities;
            }
          },
        }}
        serverSide={{
          totalItems: totalFacilities,
          currentPage: facPage,
          pageSize: facPageSize,
          searchQuery: facSearch,
          loading: facLoading,
          onPageChange: setFacPage,
          onPageSizeChange: (sz) => { setFacPageSize(sz); setFacPage(1); },
          onSearchChange: (q) => { setFacSearch(q); setFacPage(1); },
        }}
        onRowClick={(f) => {
          setSelectedFacility(f);
          setShowDetailModal(true);
        }}
      />

      {/* Facility Detail Modal */}
      {showDetailModal && selectedFacility && (
        <div
          className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4"
          onClick={(e) => {
            if (e.target === e.currentTarget) setShowDetailModal(false);
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-label={`Facility 360: ${selectedFacility.lineCode || selectedFacility.loanReference}`}
            className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-6xl w-full max-h-[92vh] flex flex-col overflow-hidden text-xs"
          >
            <div className="px-5 py-3.5 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex justify-end items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={() => {
                  setLinkToEdit(null);
                  setLinkModalMode('create');
                  setShowLinkModal(true);
                }}
                className="btn-primary py-1.5 px-3.5 text-xs bg-[#D48806] hover:bg-[#b87405] text-white rounded-lg inline-flex items-center gap-1.5 font-semibold shadow-xs transition-colors cursor-pointer"
                title="Allocate collateral security to this loan"
              >
                <Plus className="w-3.5 h-3.5" />
                Allocate Collateral
              </button>
              <button
                type="button"
                onClick={() => setShowDetailModal(false)}
                aria-label="Close Facility Details"
                title="Close Facility Details"
                className="text-slate-300 hover:text-white hover:bg-white/10 p-1.5 rounded-lg transition-colors cursor-pointer"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {/* Tabs */}
            <div className="flex border-b border-slate-200 bg-slate-50 px-6 gap-2 pt-2 overflow-x-auto shrink-0 scrollbar-thin">
              <button
                onClick={() => setActiveTab('details')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeTab === 'details' ? 'border-[#D48806] text-[#00205B] font-bold' : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Facility Details
              </button>
              <button
                onClick={() => setActiveTab('collateral')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeTab === 'collateral' ? 'border-[#D48806] text-[#00205B] font-bold' : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Linked Collateral Securities ({effectiveLinkedCollateralCount})
              </button>
              <button
                onClick={() => setActiveTab('policies')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeTab === 'policies' ? 'border-[#D48806] text-[#00205B] font-bold' : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Securing Insurance Policies ({linkedPolicies.length})
              </button>
            </div>

            {/* Tab Contents */}
            <div className="p-6 overflow-y-auto flex-1 space-y-4 text-xs min-w-0 max-w-full">
              {activeTab === 'details' && (() => {
                const linkedCust = customers.find(c => c.id === selectedFacility.customerId || c.cif === selectedFacility.customerId);
                return (
                  <div className="space-y-4">
                    <div className="p-3 bg-blue-50 border border-blue-200 rounded text-[11px] text-blue-900 flex items-center justify-between">
                      <span><strong>CBS-Sourced Facility Master:</strong> Facility limits and parameters are ingested directly from Core Banking System. Derived values are system-calculated.</span>
                      <span className="px-2 py-0.5 bg-blue-200 text-blue-900 rounded font-semibold text-[10px]">CBS SOURCE</span>
                    </div>

                    <div className="grid grid-cols-2 gap-4">
                      {/* Relationship & Customer Identity */}
                      <div className="cims-card p-4 space-y-2.5">
                        <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1 uppercase tracking-wide">
                          Relationship & Customer
                        </h4>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Customer:</span>
                          <button
                            type="button"
                            onClick={() => onNavigate && onNavigate('customers', { customerId: linkedCust?.id || selectedFacility.customerId, cif: linkedCust?.cif || selectedFacility.customerId })}
                            className="text-left font-bold text-sm text-blue-700 hover:text-blue-900 hover:underline inline-flex items-center gap-1 cursor-pointer"
                            title="Open Customer 360"
                          >
                            <span>{linkedCust ? `${linkedCust.name} (${linkedCust.cif})` : selectedFacility.customerId}</span>
                            <ArrowUpRight className="w-3.5 h-3.5" />
                          </button>
                        </div>
                        <div className="grid grid-cols-2 gap-2 pt-1">
                          <div>
                            <span className="text-slate-500 block text-[11px]">Loan Reference:</span>
                            <strong className="font-mono text-[#00205B]">{selectedFacility.loanReference || selectedFacility.lineCode || '—'}</strong>
                          </div>
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Facility Currency:</span>
                            <strong className="font-semibold text-blue-800">{effectiveCurrency}</strong>
                          </div>
                        </div>
                        <div className="grid grid-cols-2 gap-2 pt-1">
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Facility Type:</span>
                            <strong>{selectedFacility.facilityType || '—'}</strong>
                          </div>
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Relationship Manager:</span>
                            <strong>{selectedFacility.rmUserId || 'Assigned via Portfolio'}</strong>
                          </div>
                        </div>
                        <div className="grid grid-cols-2 gap-2 pt-1">
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Business Segment:</span>
                            <strong>{selectedFacility.segment || '—'}</strong>
                          </div>
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Operating Branch:</span>
                            <strong>{selectedFacility.branch || '—'}</strong>
                          </div>
                        </div>
                      </div>

                      {/* Limits & Balances */}
                      <div className="cims-card p-4 space-y-2.5">
                        <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1 uppercase tracking-wide">
                          Limits & Balances (Derived Exposure)
                        </h4>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Outstanding Balance (Current Exposure):</span>
                          {loadingSecuring && !securingSummary ? (
                            <span className="text-slate-400">Loading balance...</span>
                          ) : isCbsBalanceUnavailable ? (
                            <span className="text-amber-700 font-semibold">Not synchronized from Core Banking</span>
                          ) : (
                            <strong className="text-sm tabular-nums text-[#00205B] font-bold">
                              {effectiveCurrency} {formatEtbNumber(outstandingExposure)}
                            </strong>
                          )}
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[11px]">Available Amount (Derived):</span>
                          {loadingSecuring && !securingSummary ? (
                            <span className="text-slate-400">Calculating...</span>
                          ) : isCbsBalanceUnavailable ? (
                            <span className="text-amber-700 font-semibold">Not synchronized from Core Banking</span>
                          ) : (
                            <strong className="text-sm tabular-nums text-emerald-700 font-bold">
                              {effectiveCurrency} {formatEtbNumber(effectiveAvailableAmount)}
                            </strong>
                          )}
                        </div>
                        <div className="grid grid-cols-2 gap-2 pt-1">
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Revolving Line:</span>
                            <strong>{effectiveRevolvingLine ? 'Yes (Revolving)' : 'No (Non-Revolving)'}</strong>
                          </div>
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Limit Status:</span>
                            <StatusChip label={selectedFacility.status} />
                          </div>
                        </div>
                      </div>

                      {/* Collateral Requirements & Contributions */}
                      <div className="cims-card p-4 space-y-2.5">
                        <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1 uppercase tracking-wide">
                          Collateral Requirements & Security
                        </h4>
                        {loadingSecuring && !securingSummary ? (
                          <div className="text-slate-400 py-2">Loading linked collateral summary...</div>
                        ) : (
                          <>
                            <div className="grid grid-cols-2 gap-2">
                              <div>
                                <span className="text-[#5B6472] block text-[11px]">Linked Collaterals:</span>
                                <strong className="tabular-nums text-[#00205B] font-bold">
                                  {effectiveLinkedCollateralCount} {effectiveLinkedCollateralCount === 1 ? 'Asset' : 'Assets'}
                                </strong>
                              </div>
                              <div>
                                <span className="text-[#5B6472] block text-[11px]">Collateral Coverage %:</span>
                                <strong className="tabular-nums font-semibold text-blue-700">
                                  {effectiveLinkedCollateralCount > 0 ? `${effectiveCollateralCoveragePct.toFixed(1)}%` : '0.0%'}
                                </strong>
                              </div>
                            </div>
                            <div className="grid grid-cols-2 gap-2">
                              <div>
                                <span className="text-[#5B6472] block text-[11px]">Total Pledged Valuation:</span>
                                <strong className="tabular-nums text-[#101828]">
                                  {effectiveCurrency} {formatEtbNumber(totalPledgedValue)}
                                </strong>
                              </div>
                              <div>
                                <span className="text-[#5B6472] block text-[11px]">Net Security Value (NSV):</span>
                                <strong className="tabular-nums text-[#00205B]">
                                  {effectiveCurrency} {formatEtbNumber(totalNetSecurityValue)}
                                </strong>
                              </div>
                            </div>
                            <div>
                              <span className="text-[#5B6472] block text-[11px]">Allocated Security Amount:</span>
                              <strong className="tabular-nums text-emerald-700 font-bold">
                                {effectiveCurrency} {formatEtbNumber(totalAllocatedSecurity)}
                              </strong>
                            </div>
                          </>
                        )}
                      </div>

                      {/* Lifecycle & Review Schedule */}
                      <div className="cims-card p-4 space-y-2.5">
                        <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-1 uppercase tracking-wide">
                          Lifecycle & Review Schedule
                        </h4>
                        <div className="grid grid-cols-2 gap-2">
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Start Date:</span>
                            <strong className="font-medium text-gray-800">{selectedFacility.lineStartDate || '—'}</strong>
                          </div>
                          <div>
                            <span className="text-[#5B6472] block text-[11px]">Expiry / Maturity Date:</span>
                            <strong className="font-medium text-gray-800">{selectedFacility.lineExpiryDate || '—'}</strong>
                          </div>
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[11px]">Next Review Date:</span>
                          <strong className="text-amber-800 font-semibold">{selectedFacility.nextReviewDueDate || '—'}</strong>
                        </div>
                        <div className="pt-2 text-[11px] text-gray-500">
                          Synchronized from Core Banking. Maintenance and changes are initiated in Core Banking.
                        </div>
                      </div>
                    </div>
                  </div>
                );
              })()}

              {activeTab === 'collateral' && (
                <div className="space-y-4">
                  {/* Facility Collateral Summary Cards (Section 17 & 19) */}
                  <div className="p-4 bg-slate-50 border border-slate-200 rounded-xl space-y-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        <Layers className="w-4 h-4 text-blue-700" />
                        <span className="font-bold text-xs uppercase tracking-wider text-slate-800">
                          Securing Collateral &amp; Relationship Security Allocation
                        </span>
                        <span className="text-[10px] px-2 py-0.5 rounded-full font-semibold bg-blue-100 text-blue-800">
                          {effectiveLinkedCollateralCount} Collaterals Pledged
                        </span>
                      </div>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => setShowReconcileModal(true)}
                          className="px-2.5 py-1 text-[11px] font-semibold rounded-lg bg-purple-50 hover:bg-purple-100 text-purple-700 border border-purple-200 flex items-center gap-1 transition-colors"
                        >
                          🔄 CBS Reconciliation
                        </button>
                      </div>
                    </div>

                    <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
                      <div className="p-3 bg-white rounded-lg border border-slate-200 shadow-sm">
                        <span className="text-slate-500 block text-[10px] uppercase font-semibold">Facility Outstanding Exposure</span>
                        {isCbsBalanceUnavailable ? (
                          <span className="text-amber-700 font-semibold text-xs block mt-0.5">Not synchronized from Core Banking</span>
                        ) : (
                          <strong className="text-slate-900 font-bold tabular-nums text-sm">
                            {effectiveCurrency} {formatEtbNumber(outstandingExposure)}
                          </strong>
                        )}
                      </div>

                      <div className="p-3 bg-white rounded-lg border border-slate-200 shadow-sm">
                        <span className="text-blue-700 block text-[10px] uppercase font-semibold">Total Collateral Allocation</span>
                        <strong className="text-blue-800 font-bold tabular-nums text-sm">
                          {selectedFacility.lineCurrency} {formatEtbNumber((securingSummary?.totalAllocatedCollateral ?? totalAllocatedSecurity))}
                        </strong>
                        <span className="text-[10px] text-blue-600 block mt-0.5">Pledged Security Support</span>
                      </div>

                      <div className="p-3 bg-white rounded-lg border border-slate-200 shadow-sm">
                        <span className="text-emerald-700 block text-[10px] uppercase font-semibold">Total Net Collateral (NSV)</span>
                        <strong className="text-emerald-800 font-bold tabular-nums text-sm">
                          {selectedFacility.lineCurrency} {formatEtbNumber((securingSummary?.totalNetCollateralValue ?? (totalPledgedValue * 0.8)))}
                        </strong>
                        <span className="text-[10px] text-emerald-600 block mt-0.5">Valuation less haircut</span>
                      </div>

                      <div className="p-3 bg-white rounded-lg border border-slate-200 shadow-sm">
                        <span className="text-slate-500 block text-[10px] uppercase font-semibold">Collateral Coverage %</span>
                        <strong className="text-indigo-900 font-bold tabular-nums text-sm">
                          {(securingSummary?.collateralCoveragePct ?? (outstandingExposure > 0 ? (totalAllocatedSecurity / outstandingExposure) * 100 : 0)).toFixed(1)}%
                        </strong>
                        <span className="text-[10px] text-slate-400 block mt-0.5">Allocated / Outstanding</span>
                      </div>
                    </div>

                    {/* Facility Insurance Adequacy Bar */}
                    <div className="p-3 bg-white rounded-lg border border-slate-200 flex flex-wrap items-center justify-between gap-3 text-xs">
                      <div className="flex items-center gap-3">
                        <ShieldCheck className="w-5 h-5 text-emerald-600" />
                        <div>
                          <div className="font-semibold text-slate-800">
                            Insurance Adequacy for Facility Exposure
                          </div>
                          <div className="text-[11px] text-slate-500">
                            Recognized Insurance:{' '}
                            <strong className="text-emerald-700">
                              ETB {formatEtbNumber((securingSummary?.totalRecognizedInsurance ?? totalInsuredAmount))}
                            </strong>
                            {' • '}
                            Requirement:{' '}
                            <strong>
                              ETB {formatEtbNumber((securingSummary?.insuranceRequirement ?? outstandingExposure))}
                            </strong>
                            {' • '}
                            Insurance Gap:{' '}
                            <strong className={(securingSummary?.insuranceGap ?? 0) > 0 ? 'text-red-600' : 'text-emerald-600'}>
                              ETB {formatEtbNumber((securingSummary?.insuranceGap ?? Math.max(0, outstandingExposure - totalInsuredAmount)))}
                            </strong>
                          </div>
                        </div>
                      </div>
                      <div className="flex items-center gap-2">
                        <span
                          className={`px-2.5 py-1 rounded-full text-xs font-bold ${(securingSummary?.adequacyStatus === 'ADEQUATE' || securingSummary?.adequacyStatus === 'EXCESS' || (!securingSummary && coveragePct >= 100))
                            ? 'bg-emerald-50 text-emerald-700 border border-emerald-200'
                            : 'bg-amber-50 text-amber-700 border border-amber-200'
                            }`}
                        >
                          {securingSummary?.adequacyStatus === 'ADEQUATE'
                            ? 'Adequately Insured'
                            : securingSummary?.adequacyStatus === 'EXCESS'
                              ? 'Adequately Insured'
                              : securingSummary?.adequacyStatus === 'UNDERINSURED'
                                ? 'Underinsured'
                                : securingSummary?.adequacyStatus === 'UNINSURED'
                                  ? 'Uninsured'
                                  : (coveragePct >= 100 ? 'Adequately Insured' : 'Underinsured')}
                        </span>
                      </div>
                    </div>
                  </div>

                  {/* Table Header and Action */}
                  <div className="flex justify-between items-center">
                    <div>
                      <h4 className="font-bold text-[#101828]">Securing Collateral Assets</h4>
                      <p className="text-[11px] text-[#5B6472]">
                        Collateral assets pledged to secure this credit line with allocation breakdowns
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        setLinkToEdit(null);
                        setLinkModalMode('create');
                        setShowLinkModal(true);
                      }}
                      className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1.5"
                    >
                      <Plus className="w-3.5 h-3.5" />
                      Link Collateral
                    </button>
                  </div>

                  {/* Securing Collateral Grid */}
                  <div className="cims-card overflow-x-auto w-full max-w-full">
                    <table className="w-full text-left text-xs min-w-[950px]">
                      <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                        <tr>
                          <th className="p-2.5">Collateral ID &amp; Code</th>
                          <th className="p-2.5">Category &amp; Type</th>
                          <th className="p-2.5">Ownership</th>
                          <th className="p-2.5 text-right">Market Valuation</th>
                          <th className="p-2.5 text-right">Haircut &amp; NSV</th>
                          <th className="p-2.5 text-right">Allocated Security</th>
                          <th className="p-2.5 text-right">% of Collateral</th>
                          <th className="p-2.5">Insurance Status</th>
                          <th className="p-2.5">Linkage Type</th>
                          <th className="p-2.5 text-right">Actions</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[#E2E8F0]">
                        {loadingSecuring ? (
                          <tr>
                            <td colSpan={10} className="p-6 text-center text-slate-500">
                              <div className="w-5 h-5 border-2 border-blue-600 border-t-transparent rounded-full animate-spin mx-auto mb-2" />
                              Loading securing collateral relationships...
                            </td>
                          </tr>
                        ) : (!securingSummary?.securingCollaterals || securingSummary.securingCollaterals.length === 0) ? (
                          <tr>
                            <td colSpan={10} className="p-6 text-center text-slate-500">
                              No collateral currently pledged for this facility.
                            </td>
                          </tr>
                        ) : (
                          securingSummary.securingCollaterals.map((c) => (
                            <tr key={c.id} className="hover:bg-[#EFF5FB]/60 group">
                              <td className="p-2.5 font-bold text-[#00205B]">
                                <button
                                  type="button"
                                  onClick={() => {
                                    if (onNavigate) {
                                      setShowDetailModal(false);
                                      onNavigate('collateral', { collateralId: c.collateralId, id: c.collateralId });
                                    }
                                  }}
                                  className="font-bold text-blue-700 hover:text-blue-900 underline flex items-center gap-1 font-mono text-left cursor-pointer"
                                  title="Click to view this collateral asset"
                                >
                                  <Building2 className="w-3.5 h-3.5 text-blue-600" />
                                  <span>{c.collateralCode || 'View Collateral'}</span>
                                  <ArrowUpRight className="w-3 h-3 opacity-60 group-hover:opacity-100" />
                                </button>
                              </td>
                              <td className="p-2.5">
                                <div className="font-medium text-slate-900">{c.collateralType || c.collateralCategory}</div>
                                <div className="text-[10px] text-slate-500">{c.collateralCategory}</div>
                              </td>
                              <td className="p-2.5">
                                <div className="flex flex-col gap-1 items-start">
                                  <div className="font-semibold text-slate-900 text-xs">
                                    {c.legalOwnerNames || (c.thirdParty ? 'Third-Party Pledgor' : 'Borrower')}
                                  </div>
                                  <div className="flex items-center gap-1.5 flex-wrap">
                                    <span className={`px-2 py-0.5 rounded text-[10px] font-semibold ${(c.relationshipContext === 'Third-party' || c.thirdParty)
                                      ? 'bg-amber-100 text-amber-800 border border-amber-200'
                                      : 'bg-emerald-100 text-emerald-800 border border-emerald-200'
                                      }`}>
                                      {(c.relationshipContext === 'Third-party' || c.thirdParty)
                                        ? `Third-Party${c.relationshipToBorrower ? `: ${c.relationshipToBorrower}` : ''}`
                                        : 'Borrower-owned'}
                                    </span>
                                    {c.ownershipVerificationStatus && (
                                      <span className={`px-1.5 py-0.5 rounded text-[9px] font-medium ${c.ownershipVerificationStatus === 'Verified'
                                        ? 'bg-emerald-50 text-emerald-700 border border-emerald-200'
                                        : c.ownershipVerificationStatus === 'Rejected'
                                          ? 'bg-rose-50 text-rose-700 border border-rose-200'
                                          : 'bg-amber-50 text-amber-700 border border-amber-200'
                                        }`}>
                                        {c.ownershipVerificationStatus}
                                      </span>
                                    )}
                                  </div>
                                  {c.pledgeAgreementRef && (
                                    <div className="text-[10px] text-slate-500 font-mono">
                                      Ref: {c.pledgeAgreementRef}
                                    </div>
                                  )}
                                </div>
                              </td>
                              <td className="p-2.5 text-right tabular-nums">
                                ETB {formatEtbNumber(Number(c.collateralValuation || 0))}
                              </td>
                              <td className="p-2.5 text-right tabular-nums">
                                <div className="font-semibold text-slate-900">
                                  ETB {formatEtbNumber(Number(c.netCollateralValue || 0))}
                                </div>
                                <div className="text-[10px] text-slate-400">Haircut: {c.collateralHaircut || 0}%</div>
                              </td>
                              <td className="p-2.5 text-right tabular-nums font-bold text-blue-700">
                                ETB {formatEtbNumber(Number(c.allocatedAmount || 0))}
                              </td>
                              <td className="p-2.5 text-right tabular-nums font-semibold text-slate-700">
                                {Number(c.collateralAllocationPct || 0).toFixed(1)}%
                              </td>
                              <td className="p-2.5">
                                <StatusChip label={c.insuranceStatus || 'Adequately Insured'} />
                              </td>
                              <td className="p-2.5">
                                <span className="inline-block px-1.5 py-0.5 rounded text-[10px] font-semibold bg-blue-50 text-blue-800 border border-blue-200">
                                  {c.linkageType || 'Primary'}
                                </span>
                              </td>
                              <td className="p-2.5 text-right">
                                <div className="flex items-center justify-end gap-1.5">
                                  <button
                                    type="button"
                                    onClick={() => {
                                      if (onNavigate) {
                                        setShowDetailModal(false);
                                        onNavigate('collateral', { collateralId: c.collateralId, id: c.collateralId });
                                      }
                                    }}
                                    className="py-1 px-2 text-[10px] font-semibold text-blue-700 hover:text-blue-900 border border-blue-200 rounded"
                                  >
                                    View
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => {
                                      setHistoryLinkId(c.id);
                                      setHistoryRef(`${c.collateralCode || c.collateralId} ↔ ${selectedFacility.loanReference}`);
                                      setShowHistoryModal(true);
                                    }}
                                    className="py-1 px-2 text-[10px] font-semibold text-slate-600 hover:text-slate-900 border border-slate-200 rounded"
                                  >
                                    📜 History
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => {
                                      setLinkToEdit(c);
                                      setLinkModalMode('edit');
                                      setShowLinkModal(true);
                                    }}
                                    className="py-1 px-2 text-[10px] font-semibold text-indigo-700 hover:text-indigo-900 border border-indigo-200 rounded"
                                  >
                                    Edit
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => {
                                      setEndingLinkTarget(c);
                                      setEndingLinkReason('Obligation settled or facility closed');
                                    }}
                                    className="py-1 px-2 text-[10px] font-semibold text-red-600 hover:text-red-800 border border-red-200 rounded"
                                  >
                                    End
                                  </button>
                                </div>
                              </td>
                            </tr>
                          ))
                        )}
                      </tbody>
                    </table>
                  </div>

                  {/* Bottom Relationship Summary (Section 19) */}
                  {securingSummary && (
                    <div className="p-3 bg-slate-100 rounded-lg border border-slate-200 grid grid-cols-2 md:grid-cols-6 gap-2 text-xs">
                      <div>
                        <span className="text-slate-500 block text-[10px]">Linked Collaterals</span>
                        <strong className="text-slate-900 font-bold">{securingSummary.linkedCollateralCount}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[10px]">Total Allocated Support</span>
                        <strong className="text-blue-800 font-bold">ETB {formatEtbNumber(securingSummary.totalAllocatedCollateral)}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[10px]">Total Net Collateral (NSV)</span>
                        <strong className="text-emerald-800 font-bold">ETB {formatEtbNumber(securingSummary.totalNetCollateralValue)}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[10px]">Aggregate Insurance</span>
                        <strong className="text-slate-900 font-bold">ETB {formatEtbNumber(securingSummary.totalRecognizedInsurance)}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[10px]">Insurance Requirement</span>
                        <strong className="text-slate-900 font-bold">ETB {formatEtbNumber(securingSummary.insuranceRequirement)}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[10px]">Insurance Gap</span>
                        <strong className={securingSummary.insuranceGap > 0 ? 'text-red-600 font-bold' : 'text-emerald-600 font-bold'}>
                          ETB {formatEtbNumber(securingSummary.insuranceGap)}
                        </strong>
                      </div>
                    </div>
                  )}
                </div>
              )}

              {activeTab === 'policies' && (
                <div className="space-y-4">
                  <div className="flex justify-between items-center">
                    <h4 className="font-bold text-[#101828]">Active Insurance Policies Securing Pledged Collateral</h4>
                    <span className="text-[11px] text-[#5B6472]">
                      Total Insured Amount: <strong className="text-emerald-700">ETB {formatEtbNumber(totalInsuredAmount)}</strong>
                    </span>
                  </div>
                  <div className="cims-card overflow-hidden">
                    <table className="w-full text-left text-xs">
                      <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                        <tr>
                          <th className="p-2.5">Policy Number</th>
                          <th className="p-2.5">Insurer Name</th>
                          <th className="p-2.5">Coverage Type</th>
                          <th className="p-2.5 text-right">Insured Amount</th>
                          <th className="p-2.5">Collateral Code</th>
                          <th className="p-2.5">Expiry Date</th>
                          <th className="p-2.5">Status</th>
                          <th className="p-2.5 text-right">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[#E2E8F0]">
                        {linkedPolicies.length === 0 ? (
                          <tr>
                            <td colSpan={8} className="text-center py-6 text-[#5B6472]">
                              No insurance policies linked to the pledged collateral securing this facility.
                            </td>
                          </tr>
                        ) : (
                          linkedPolicies.map((p) => {
                            const col = collaterals.find(c => c.id === p.collateralId || c.code === p.collateralId);
                            return (
                              <tr key={p.id} className="hover:bg-[#EFF5FB] group">
                                <td className="p-2.5 font-bold text-[#00205B]">
                                  <button
                                    onClick={() => {
                                      if (onNavigate) {
                                        setShowDetailModal(false);
                                        onNavigate('insurance', { policyId: p.id, id: p.id });
                                      }
                                    }}
                                    className="font-bold text-blue-700 hover:text-blue-900 underline flex items-center gap-1.5 text-left cursor-pointer"
                                    title="Click to view policy details"
                                  >
                                    <FileCheck className="w-3.5 h-3.5 text-[#2C6295]" />
                                    <span>{p.policyNumber}</span>
                                    <ArrowUpRight className="w-3 h-3 opacity-60 group-hover:opacity-100" />
                                  </button>
                                </td>
                                <td className="p-2.5">{p.insurerName}</td>
                                <td className="p-2.5">{p.coverageType}</td>
                                <td className="p-2.5 text-right tabular-nums font-bold text-emerald-700">
                                  ETB {formatEtbNumber(p.insuredAmount)}
                                </td>
                                <td className="p-2.5 font-mono">
                                  {col ? (
                                    <button
                                      onClick={() => {
                                        if (onNavigate) {
                                          setShowDetailModal(false);
                                          onNavigate('collateral', { collateralId: col.id, id: col.id });
                                        }
                                      }}
                                      className="font-bold text-blue-700 hover:text-blue-900 underline inline-flex items-center gap-1 cursor-pointer"
                                      title="Click to view this collateral asset"
                                    >
                                      <span>{col.code}</span>
                                      <ArrowUpRight className="w-3 h-3 opacity-60" />
                                    </button>
                                  ) : (
                                    <span className="text-slate-500">Matched Collateral</span>
                                  )}
                                </td>
                                <td className="p-2.5">{p.expiryDate}</td>
                                <td className="p-2.5"><StatusChip label={p.status} /></td>
                                <td className="p-2.5 text-right">
                                  <button
                                    onClick={() => {
                                      if (onNavigate) {
                                        setShowDetailModal(false);
                                        onNavigate('insurance', { policyId: p.id, id: p.id });
                                      }
                                    }}
                                    className="btn-ghost py-0.5 px-2 text-[11px] text-blue-700 hover:text-blue-900 border border-blue-200 hover:border-blue-300 rounded inline-flex items-center gap-1"
                                  >
                                    View Policy <ArrowUpRight className="w-3 h-3" />
                                  </button>
                                </td>
                              </tr>
                            );
                          })
                        )}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Module 3: Relationship Modals */}
      {showLinkModal && selectedFacility && (
        <CollateralFacilityLinkModal
          isOpen={showLinkModal}
          onClose={() => {
            setShowLinkModal(false);
            setLinkToEdit(null);
          }}
          onSuccess={() => {
            loadSecuringCollaterals(selectedFacility.id);
            onRefreshData?.();
          }}
          currentUser={currentUser}
          mode={linkModalMode}
          existingLink={linkToEdit}
          preselectedFacilityId={selectedFacility.id}
          preselectedLoanAccountId={selectedFacility.id}
          preselectedFacility={selectedFacility}
        />
      )}

      {showHistoryModal && selectedFacility && (
        <RelationshipHistoryModal
          isOpen={showHistoryModal}
          onClose={() => setShowHistoryModal(false)}
          linkId={historyLinkId}
          loanReference={historyRef}
        />
      )}

      {showReconcileModal && (
        <CbsRelationshipReconcileModal
          isOpen={showReconcileModal}
          onClose={() => setShowReconcileModal(false)}
        />
      )}

      {endingLinkTarget && selectedFacility && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-md w-full p-5 space-y-4 text-xs">
            <div className="flex items-start justify-between border-b border-slate-200 pb-3">
              <div className="flex items-center gap-2.5">
                <div className="p-2 rounded-lg bg-amber-50 text-amber-600">
                  <AlertTriangle className="w-4 h-4" />
                </div>
                <div>
                  <h3 className="text-sm font-bold text-[#00205B]">End Collateral-Facility Link</h3>
                  <p className="text-[11px] text-slate-500">
                    Collateral {endingLinkTarget.collateralCode || 'Asset'} ↔ {selectedFacility.loanReference || selectedFacility.lineCode}
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setEndingLinkTarget(null)}
                className="text-slate-400 hover:text-slate-700"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <div>
              <label className="block font-semibold text-slate-700 mb-1">
                Reason for ending relationship <span className="text-rose-600">*</span>
              </label>
              <textarea
                rows={3}
                value={endingLinkReason}
                onChange={(e) => setEndingLinkReason(e.target.value)}
                className="w-full p-2.5 border border-slate-300 rounded-lg focus:outline-hidden focus:border-[#00205B]"
                placeholder="Provide business reason (e.g., Obligation settled or facility closed)"
              />
            </div>
            <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
              <button
                type="button"
                onClick={() => setEndingLinkTarget(null)}
                disabled={endingLinkSubmitting}
                className="btn-secondary py-1.5 px-3 text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={endingLinkSubmitting || !endingLinkReason.trim()}
                onClick={async () => {
                  setEndingLinkSubmitting(true);
                  try {
                    await cimsApi.endCollateralFacilityLink(endingLinkTarget.id, endingLinkReason.trim());
                    setEndingLinkTarget(null);
                    loadSecuringCollaterals(selectedFacility.id);
                    onRefreshData?.();
                  } catch (err: any) {
                    showNotice(`Unable to end this collateral link. ${err?.message || 'Please check permissions and try again.'}`);
                  } finally {
                    setEndingLinkSubmitting(false);
                  }
                }}
                className="btn-primary py-1.5 px-3.5 text-xs bg-rose-600 hover:bg-rose-700 text-white rounded-lg font-semibold disabled:opacity-50"
              >
                {endingLinkSubmitting ? 'Submitting...' : 'Confirm End Link'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
