import { showNotice } from '../../utils/feedback';
import { formatEtbNumber } from '../../utils/format.ts';
import React, { useState, useEffect, useMemo, useRef } from 'react';
import {
  AlertTriangle,
  RotateCw,
  Plus,
  ArrowRight,
  Database,
  Users,
  CreditCard,
  Building2,
  CheckCircle,
  XCircle,
  Clock,
  Eye,
  Search,
  Filter,
  ShieldCheck,
  Activity,
  Info,
  RefreshCw,
  Settings,
  Server,
  EyeOff,
} from 'lucide-react';
import { Branch, BusinessSegment, CbsCustomer, CbsFacility, CbsCollateral, CbsSyncLog, CbsSyncStatus, UserSession } from '../../types';
import { cimsApi } from '../../api/cimsApi';
import { DataGrid, ColumnDef } from '../layout/DataGrid';
import { StatusChip } from '../layout/StatusChip';

interface CbsSimulatorProps {
  customers: CbsCustomer[];
  facilities: CbsFacility[];
  collaterals: CbsCollateral[];
  syncLogs: CbsSyncLog[];
  branches?: Branch[];
  segments?: (string | BusinessSegment)[];
  currentUser?: UserSession;
  onSyncEntity: (type: string, id: string, source?: 'SIMULATOR' | 'REAL') => Promise<any>;
  onSyncAll: (source?: 'SIMULATOR' | 'REAL') => Promise<any>;
  onSaveCustomer: (cust: Partial<CbsCustomer>, autoSync?: boolean) => Promise<void>;
  onSaveFacility: (fac: Partial<CbsFacility>, autoSync?: boolean) => Promise<void>;
  onSaveCollateral: (col: Partial<CbsCollateral>, autoSync?: boolean) => Promise<void>;
}

export const CbsSimulator: React.FC<CbsSimulatorProps> = ({
  customers,
  facilities,
  collaterals,
  syncLogs,
  branches = [],
  segments = [],
  currentUser,
  onSyncEntity,
  onSyncAll,
  onSaveCustomer,
  onSaveFacility,
  onSaveCollateral,
}) => {
  const [activeTab, setActiveTab] = useState<'customers' | 'facilities' | 'collaterals' | 'logs'>('customers');
  const [simulatorBranches, setSimulatorBranches] = useState<Branch[]>([]);
  const autoSyncOnSubmitRef = useRef(false);
  const [showCustModal, setShowCustModal] = useState(false);
  const [showFacModal, setShowFacModal] = useState(false);
  const [showColModal, setShowColModal] = useState(false);
  const [selectedCust, setSelectedCust] = useState<Partial<CbsCustomer> | null>(null);
  const [selectedFac, setSelectedFac] = useState<Partial<CbsFacility> | null>(null);
  const [selectedCol, setSelectedCol] = useState<Partial<CbsCollateral> | null>(null);
  const [syncingId, setSyncingId] = useState<string | null>(null);
  const [batchSyncing, setBatchSyncing] = useState(false);

  // Module 1 Enhancements
  const [liveStatus, setLiveStatus] = useState<CbsSyncStatus | null>(null);
  const [inspectedLog, setInspectedLog] = useState<CbsSyncLog | null>(null);
  const [logSearchTerm, setLogSearchTerm] = useState('');
  const [logResultFilter, setLogResultFilter] = useState<'ALL' | 'SUCCESS' | 'PARTIAL_SUCCESS' | 'FAILED'>('ALL');
  const [logEntityFilter, setLogEntityFilter] = useState<'ALL' | 'Customer' | 'Facility' | 'Collateral' | 'Link'>('ALL');
  const [modalError, setModalError] = useState<string | null>(null);
  const [syncBanner, setSyncBanner] = useState<{
    type: 'success' | 'error' | 'info';
    title: string;
    message: string;
    failingView?: string;
  } | null>(null);

  // Real CBS Configuration & Diagnostics state
  const [showConfigModal, setShowConfigModal] = useState(false);
  const [cbsConfig, setCbsConfig] = useState<any | null>(null);
  const [configForm, setConfigForm] = useState({
    jdbcUrl: 'jdbc:oracle:thin:@//10.41.30.114:1521/FCUBUAT',
    username: 'CBAIMSUSER',
    password: '',
    schema: 'FCUBSLIVE',
    customerView: 'FCUBSLIVE.STVWCBS_CBAIMS_CUSTOMER',
    facilityView: 'FCUBSLIVE.STVWCBS_CBAIMS_FACILITY',
    collateralView: 'FCUBSLIVE.STVWCBS_CBAIMS_COLLATERAL',
  });
  const [showPassword, setShowPassword] = useState(false);
  const [testingConnection, setTestingConnection] = useState(false);
  const [testResult, setTestResult] = useState<{ status: string; message: string } | null>(null);
  const [validatingSchema, setValidatingSchema] = useState(false);
  const [schemaResult, setSchemaResult] = useState<any | null>(null);
  const [switchingMode, setSwitchingMode] = useState(false);
  const [savingConfig, setSavingConfig] = useState(false);

  const loadCbsConfig = async () => {
    try {
      const cfg = await cimsApi.getCbsConfig();
      if (cfg) {
        setCbsConfig(cfg);
        const oracle = cfg.oracle;
        if (oracle) {
          setConfigForm((prev) => ({
            ...prev,
            jdbcUrl: oracle.rawJdbcUrl || prev.jdbcUrl,
            username: oracle.username || prev.username,
            schema: oracle.schema || prev.schema,
            customerView: oracle.customerView || prev.customerView,
            facilityView: oracle.facilityView || prev.facilityView,
            collateralView: oracle.collateralView || prev.collateralView,
          }));
        }
      }
    } catch (err) {
      console.warn('Failed to load CBS config', err);
    }
  };

  const handleToggleMode = async () => {
    const currentMode = liveStatus?.cbsMode || cbsConfig?.mode || 'SIMULATOR';
    const targetMode = currentMode === 'REAL' ? 'SIMULATOR' : 'REAL';
    setSwitchingMode(true);
    try {
      await cimsApi.setCbsMode(targetMode as 'SIMULATOR' | 'REAL');
      await loadStatus();
      await loadCbsConfig();
    } catch (err: any) {
      showNotice(`Failed to switch CBS mode: ${err.message}`);
    } finally {
      setSwitchingMode(false);
    }
  };

  const handleTestConnection = async () => {
    setTestingConnection(true);
    setTestResult(null);
    try {
      const res = await cimsApi.testCbsConnection({
        jdbcUrl: configForm.jdbcUrl,
        username: configForm.username,
        password: configForm.password || undefined,
      });
      setTestResult(res);
      await loadStatus();
    } catch (err: any) {
      setTestResult({ status: 'ERROR', message: err.message });
    } finally {
      setTestingConnection(false);
    }
  };

  const handleValidateSchema = async () => {
    setValidatingSchema(true);
    setSchemaResult(null);
    try {
      const res = await cimsApi.validateCbsSchema();
      setSchemaResult(res);
    } catch (err: any) {
      setSchemaResult({ status: 'ERROR', message: err.message });
    } finally {
      setValidatingSchema(false);
    }
  };

  const handleSaveConfig = async () => {
    setSavingConfig(true);
    try {
      await cimsApi.updateCbsConfig({
        jdbcUrl: configForm.jdbcUrl,
        username: configForm.username,
        password: configForm.password || undefined,
        schema: configForm.schema,
        customerView: configForm.customerView,
        facilityView: configForm.facilityView,
        collateralView: configForm.collateralView,
      });
      await loadStatus();
      await loadCbsConfig();
      setShowConfigModal(false);
      showNotice('CBS Oracle configuration updated successfully!');
    } catch (err: any) {
      showNotice(`Failed to save config: ${err.message}`);
    } finally {
      setSavingConfig(false);
    }
  };

  const loadStatus = async () => {
    try {
      const s = await cimsApi.fetchCbsSyncStatus();
      if (s) setLiveStatus(s);
    } catch (err) {
      console.warn('Failed to load CBS sync status', err);
    }
  };

  useEffect(() => {
    loadStatus();
    loadCbsConfig();
  }, [syncLogs]);

  useEffect(() => {
    cimsApi
      .getSimulatorBranches()
      .then((list) => {
        if (Array.isArray(list) && list.length > 0) {
          setSimulatorBranches(list);
        }
      })
      .catch(() => {});
  }, []);

  const branchOptions = useMemo(() => {
    const merged = [...simulatorBranches, ...branches];
    const byNormalizedName = new Map<string, Branch>();
    for (const branch of merged) {
      if (!branch?.name?.trim()) continue;
      if (branch.active === false) continue;
      if (branch.type && branch.type.trim().toLowerCase() === 'districtoffice') continue;
      const key = branch.name.trim().toLowerCase();
      if (!byNormalizedName.has(key)) {
        byNormalizedName.set(key, { ...branch, name: branch.name.trim() });
      }
    }
    return Array.from(byNormalizedName.values()).sort((a, b) =>
      a.name.localeCompare(b.name, undefined, { sensitivity: 'base' })
    );
  }, [simulatorBranches, branches]);

  const segmentOptions = useMemo(() => {
    const defaults = [
      'Corporate Banking',
      'Retail Banking',
      'MSME Banking',
      'Interest-Free Banking (IFB)',
    ];
    const seen = new Set<string>();
    const combined: string[] = [];
    for (const seg of [...defaults, ...segments]) {
      const clean = (typeof seg === 'string' ? seg : seg?.name)?.trim();
      if (clean && !seen.has(clean.toLowerCase())) {
        seen.add(clean.toLowerCase());
        combined.push(clean);
      }
    }
    return combined;
  }, [segments]);

  const findCustomerByCif = (cif?: string) => {
    if (!cif?.trim()) return undefined;
    const key = cif.trim().toLowerCase();
    return customers.find((c) => c.cif?.trim().toLowerCase() === key);
  };

  const renderBranchSelect = (
    value: string | undefined,
    onChange: (nextBranch: string) => void,
    required = true
  ) => {
    const current = value?.trim() || '';
    const hasCurrent =
      current !== '' &&
      branchOptions.some((b) => b.name.toLowerCase() === current.toLowerCase());
    return (
      <select
        required={required}
        value={current}
        onChange={(e) => onChange(e.target.value)}
        className="w-full p-2 border border-[#E2E8F0] rounded bg-white"
      >
        <option value="">
          -- Select Branch ({branchOptions.length} available) --
        </option>
        {!hasCurrent && current !== '' && (
          <option value={current}>{current}</option>
        )}
        {branchOptions.map((b) => (
          <option key={b.id || b.code || b.name} value={b.name}>
            {b.name}
            {b.code ? ` (${b.code})` : ''}
          </option>
        ))}
      </select>
    );
  };

  const handleSync = async (type: string, id: string) => {
    setSyncingId(id);
    setSyncBanner(null);
    try {
      const res: any = await onSyncEntity(type, id, 'SIMULATOR');
      await loadStatus();
      if (res && res.success === false) {
        setSyncBanner({
          type: 'error',
          title: res.errorCategory === 'CBS_QUERY_TIMEOUT'
            ? 'CBS Oracle Query Timeout'
            : res.errorCategory === 'CBS_UNAVAILABLE'
              ? 'CBS Server Unreachable'
              : 'CBS Entity Sync Failed',
          message: res.message,
          failingView: res.failingView,
        });
      } else {
        setSyncBanner({
          type: 'success',
          title: `${type} Synchronized to CBAIMS`,
          message: `${type} "${id}" is now active in CBAIMS under its assigned branch portfolio.`,
        });
      }
    } catch (err: any) {
      setSyncBanner({
        type: 'error',
        title: 'CBS Entity Sync Failed',
        message: err?.message || 'Failed to synchronize entity from CBS.',
      });
    } finally {
      setSyncingId(null);
    }
  };

  const handleBatchSync = async () => {
    setBatchSyncing(true);
    setSyncBanner(null);
    try {
      const source = (liveStatus?.cbsMode || cbsConfig?.mode) === 'SIMULATOR' ? 'SIMULATOR' : undefined;
      const res: any = await onSyncAll(source);
      await loadStatus();
      if (res && res.success === false) {
        setSyncBanner({
          type: 'error',
          title: res.errorCategory === 'CBS_QUERY_TIMEOUT'
            ? 'CBS Oracle Query Timeout'
            : res.errorCategory === 'CBS_UNAVAILABLE'
              ? 'CBS Database Unreachable'
              : 'CBS Synchronization Failed',
          message: res.message,
          failingView: res.failingView,
        });
      } else if (res && res.status === 'IN_PROGRESS') {
        setSyncBanner({
          type: 'info',
          title: 'CBS Synchronization In Progress',
          message: res.message || 'Synchronization is currently processing in the background.',
        });
      } else if (res && (res.status === 'PARTIAL_SUCCESS' || (res.totalErrors && res.totalErrors > 0))) {
        setSyncBanner({
          type: 'error',
          title: 'CBS Partial Synchronization',
          message: res.errorMessage || 'Some records failed during synchronization. See sync logs below for details.',
        });
      } else {
        setSyncBanner({
          type: 'success',
          title: 'CBS Synchronization Successful',
          message: 'All records successfully synchronized from CBS.',
        });
      }
    } catch (err: any) {
      setSyncBanner({
        type: 'error',
        title: 'CBS Synchronization Failed',
        message: err?.message || 'Network error communicating with the server.',
      });
    } finally {
      setBatchSyncing(false);
    }
  };

  // Customer Columns
  const customerColumns: ColumnDef<CbsCustomer>[] = [
    { header: 'CIF', accessorKey: 'cif', sortable: true },
    { header: 'Customer Name', accessorKey: 'fullName', sortable: true },
    { header: 'Type', accessorKey: 'customerType' },
    { header: 'National ID / Reg No.', accessorKey: 'nationalId', cell: (r) => r.nationalId || r.businessRegNo || '—' },
    { header: 'Segment', accessorKey: 'businessSegment' },
    { header: 'Branch', accessorKey: 'branch' },
    {
      header: 'Status',
      accessorKey: 'customerStatus',
      cell: (r) => <StatusChip label={r.customerStatus} />,
    },
    {
      header: 'Sync Status',
      accessorKey: 'syncStatus',
      cell: (r) => <StatusChip label={r.syncStatus} />,
    },
    {
      header: 'Actions',
      align: 'right',
      cell: (r) => (
        <div className="flex items-center justify-end gap-2">
          <button
            onClick={() => {
              setModalError(null);
              setSelectedCust(r);
              setShowCustModal(true);
            }}
            className="btn-secondary py-1 px-2.5 text-xs"
          >
            Edit
          </button>
          <button
            onClick={() => handleSync('Customer', r.cif || r.id)}
            disabled={syncingId === (r.cif || r.id) || syncingId === r.id}
            className="btn-primary py-1 px-2 text-xs"
          >
            <RotateCw className={`w-3 h-3 ${(syncingId === (r.cif || r.id) || syncingId === r.id) ? 'animate-spin' : ''}`} />
            Sync
          </button>
        </div>
      ),
    },
  ];

  // Facility Columns
  const facilityColumns: ColumnDef<CbsFacility>[] = [
    { header: 'Line Code', accessorKey: 'lineCode', sortable: true },
    { header: 'Loan Ref No.', accessorKey: 'loanRefNo', sortable: true },
    { header: 'Customer CIF', accessorKey: 'customerCif' },
    { header: 'Facility Type', accessorKey: 'facilityType' },
    {
      header: 'Approved Limit',
      accessorKey: 'approvedLimit',
      align: 'right',
      cell: (r) => `${r.lineCurrency}${formatEtbNumber(r.approvedLimit)}`,
    },
    {
      header: 'Outstanding',
      accessorKey: 'outstandingAmount',
      align: 'right',
      cell: (r) => `${r.lineCurrency}${formatEtbNumber(r.outstandingAmount)}`,
    },
    { header: 'Segment', accessorKey: 'businessSegment' },
    { header: 'Branch', accessorKey: 'branch' },
    {
      header: 'Limit Status',
      accessorKey: 'limitStatus',
      cell: (r) => <StatusChip label={r.limitStatus} />,
    },
    {
      header: 'Sync Status',
      accessorKey: 'syncStatus',
      cell: (r) => <StatusChip label={r.syncStatus} />,
    },
    {
      header: 'Actions',
      align: 'right',
      cell: (r) => (
        <div className="flex items-center justify-end gap-2">
          <button
            onClick={() => {
              setModalError(null);
              setSelectedFac(r);
              setShowFacModal(true);
            }}
            className="btn-secondary py-1 px-2.5 text-xs"
          >
            Edit
          </button>
          <button
            onClick={() => handleSync('Facility', r.loanRefNo || r.lineCode || r.id)}
            disabled={syncingId === (r.loanRefNo || r.lineCode || r.id) || syncingId === r.id}
            className="btn-primary py-1 px-2 text-xs"
          >
            <RotateCw className={`w-3 h-3 ${(syncingId === (r.loanRefNo || r.lineCode || r.id) || syncingId === r.id) ? 'animate-spin' : ''}`} />
            Sync
          </button>
        </div>
      ),
    },
  ];

  // Collateral Columns
  const collateralColumns: ColumnDef<CbsCollateral>[] = [
    { header: 'Collateral Code', accessorKey: 'collateralCode', sortable: true },
    { header: 'Description', accessorKey: 'description' },
    { header: 'Category', accessorKey: 'category' },
    { header: 'Customer CIF', accessorKey: 'customerCif' },
    {
      header: 'Collateral Value',
      accessorKey: 'collateralValue',
      align: 'right',
      cell: (r) => `${r.currency}${formatEtbNumber(r.collateralValue)}`,
    },
    {
      header: 'Haircut %',
      accessorKey: 'haircut',
      align: 'right',
      cell: (r) => `${r.haircut}%`,
    },
    { header: 'Collateral Type', accessorKey: 'collateralType' },
    { header: 'Ownership', accessorKey: 'ownershipType' },
    { header: 'Segment', accessorKey: 'businessSegment' },
    {
      header: 'Sync Status',
      accessorKey: 'syncStatus',
      cell: (r) => <StatusChip label={r.syncStatus} />,
    },
    {
      header: 'Actions',
      align: 'right',
      cell: (r) => (
        <div className="flex items-center justify-end gap-2">
          <button
            onClick={() => {
              setModalError(null);
              setSelectedCol(r);
              setShowColModal(true);
            }}
            className="btn-secondary py-1 px-2.5 text-xs"
          >
            Edit
          </button>
          <button
            onClick={() => handleSync('Collateral', r.collateralCode || r.id)}
            disabled={syncingId === (r.collateralCode || r.id) || syncingId === r.id}
            className="btn-primary py-1 px-2 text-xs"
          >
            <RotateCw className={`w-3 h-3 ${(syncingId === (r.collateralCode || r.id) || syncingId === r.id) ? 'animate-spin' : ''}`} />
            Sync
          </button>
        </div>
      ),
    },
  ];

  // Filtered logs
  const filteredLogs = syncLogs.filter((l) => {
    if (logResultFilter !== 'ALL' && l.result?.toUpperCase() !== logResultFilter) return false;
    if (logEntityFilter !== 'ALL' && l.entityType?.toUpperCase() !== logEntityFilter.toUpperCase()) return false;
    if (logSearchTerm.trim()) {
      const term = logSearchTerm.trim().toLowerCase();
      const matchId = l.entityId?.toLowerCase().includes(term);
      const matchType = l.entityType?.toLowerCase().includes(term);
      const matchErr = l.errorMessage?.toLowerCase().includes(term);
      const matchLogId = l.id?.toLowerCase().includes(term);
      if (!matchId && !matchType && !matchErr && !matchLogId) return false;
    }
    return true;
  });

  // Enriched Sync Log Columns
  const logColumns: ColumnDef<CbsSyncLog>[] = [
    {
      header: 'Timestamp',
      accessorKey: 'timestamp',
      cell: (r) => r.timestamp?.replace('T', ' ').substring(0, 19),
    },
    { header: 'Entity Type', accessorKey: 'entityType' },
    { header: 'Entity Code / ID', accessorKey: 'entityId' },
    {
      header: 'Source',
      accessorKey: 'sourceSystem',
      cell: (r) => (
        <span className="font-mono text-[11px] text-[#5B6472]">
          {r.sourceSystem || 'CBS_SIM'}
        </span>
      ),
    },
    { header: 'Direction', accessorKey: 'direction' },
    {
      header: 'Result',
      accessorKey: 'result',
      cell: (r) => <StatusChip label={r.result} />,
    },
    {
      header: 'Records Succeeded / Processed',
      accessorKey: 'recordsProcessed',
      cell: (r) => (
        <span className="text-xs">
          {r.recordsProcessed ? `${r.recordsSucceeded || 0} / ${r.recordsProcessed}` : '—'}
        </span>
      ),
    },
    {
      header: 'Actions',
      align: 'right',
      cell: (r) => (
        <button
          onClick={() => setInspectedLog(r)}
          className="btn-ghost py-1 px-2 text-xs flex items-center gap-1 text-[#00205B] hover:bg-slate-100"
        >
          <Eye className="w-3.5 h-3.5 text-[#00205B]" />
          Inspect
        </button>
      ),
    },
  ];

  return (
    <div className="p-6 space-y-6">
      {/* Dynamic CBS Environment Banner (Simulator vs Real Oracle CBS) */}
      {(liveStatus?.cbsMode || cbsConfig?.mode) === 'REAL' ? (
        <div className="bg-white border border-slate-200/90 rounded-xl px-5 py-4 flex flex-wrap items-center justify-between gap-4 shadow-xs">
          <div className="flex items-start gap-3.5 min-w-0">
            <div className="w-10 h-10 rounded-xl bg-[#0B1220] text-emerald-400 flex items-center justify-center shrink-0 shadow-xs">
              <Server className="w-5 h-5" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
                <span>Integration</span>
                <span className="text-slate-300">/</span>
                <span className="text-emerald-700">Live CBS</span>
              </div>
              <div className="flex items-center gap-2 mt-0.5 flex-wrap">
                <h1 className="text-lg font-extrabold text-slate-900 tracking-tight">CBS Integration &amp; Sync</h1>
                <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-50 text-emerald-800 border border-emerald-200">
                  Read-Only Live
                </span>
              </div>
              <p className="text-xs text-slate-500 mt-0.5">
                Oracle Flexcube synchronization active.
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <button
              onClick={() => { setShowConfigModal(true); loadCbsConfig(); }}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
            >
              <Settings className="w-3.5 h-3.5" />
              CBS Config
            </button>
            {(!currentUser || currentUser.role === 'SYSADMIN') && (
              <button
                onClick={handleToggleMode}
                disabled={switchingMode}
                className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
              >
                <Database className="w-3.5 h-3.5 text-amber-600" />
                {switchingMode ? 'Switching...' : 'Switch to Simulator'}
              </button>
            )}
            <button
              onClick={handleBatchSync}
              disabled={batchSyncing}
              className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
              style={{ backgroundColor: '#15803D', borderColor: '#15803D' }}
            >
              <RotateCw className={`w-3.5 h-3.5 ${batchSyncing ? 'animate-spin' : ''}`} />
              {batchSyncing ? 'Syncing...' : 'Sync Live CBS'}
            </button>
          </div>
        </div>
      ) : (
        <div className="bg-white border border-slate-200/90 rounded-xl px-5 py-4 flex flex-wrap items-center justify-between gap-4 shadow-xs">
          <div className="flex items-start gap-3.5 min-w-0">
            <div className="w-10 h-10 rounded-xl bg-[#0B1220] text-[#D48806] flex items-center justify-center shrink-0 shadow-xs">
              <Database className="w-5 h-5" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
                <span>Integration</span>
                <span className="text-slate-300">/</span>
                <span className="text-amber-700">Simulator</span>
              </div>
              <div className="flex items-center gap-2 mt-0.5 flex-wrap">
                <h1 className="text-lg font-extrabold text-slate-900 tracking-tight">CBS Integration &amp; Sync</h1>
                <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-amber-50 text-amber-800 border border-amber-200">
                  Simulator Mode
                </span>
              </div>
              <p className="text-xs text-slate-500 mt-0.5">
                Test core banking records and sync actions.
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <button
              onClick={() => { setShowConfigModal(true); loadCbsConfig(); }}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
            >
              <Settings className="w-3.5 h-3.5" />
              CBS Config
            </button>
            {(!currentUser || currentUser.role === 'SYSADMIN') && (
              <button
                onClick={handleToggleMode}
                disabled={switchingMode}
                className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 font-semibold text-emerald-700 border-emerald-300 hover:bg-emerald-50 cursor-pointer"
              >
                <Server className="w-3.5 h-3.5 text-emerald-600" />
                {switchingMode ? 'Switching...' : 'Switch to Real CBS'}
              </button>
            )}
            <button
              onClick={handleBatchSync}
              disabled={batchSyncing}
              className="btn-primary py-1.5 px-3 text-xs"
              style={{ backgroundColor: '#B8860B', borderColor: '#B8860B' }}
            >
              <RotateCw className={`w-3.5 h-3.5 ${batchSyncing ? 'animate-spin' : ''}`} />
              {batchSyncing ? 'Syncing...' : 'Sync All Pending'}
            </button>
          </div>
        </div>
      )}

      {/* Sync Banner Notification */}
      {syncBanner && (
        <div
          className={`p-4 rounded-lg border flex items-start gap-3 transition-all ${syncBanner.type === 'error'
              ? 'bg-rose-50 border-rose-300 text-rose-900'
              : syncBanner.type === 'info'
                ? 'bg-blue-50 border-blue-300 text-blue-900'
                : 'bg-emerald-50 border-emerald-300 text-emerald-900'
            }`}
        >
          {syncBanner.type === 'error' ? (
            <AlertTriangle className="w-5 h-5 text-rose-600 flex-shrink-0 mt-0.5" />
          ) : syncBanner.type === 'info' ? (
            <Info className="w-5 h-5 text-blue-600 flex-shrink-0 mt-0.5" />
          ) : (
            <CheckCircle className="w-5 h-5 text-emerald-600 flex-shrink-0 mt-0.5" />
          )}
          <div className="flex-1">
            <div className="flex items-center justify-between">
              <h4 className="text-xs font-bold uppercase tracking-wide">
                {syncBanner.title}
              </h4>
              <button
                type="button"
                onClick={() => setSyncBanner(null)}
                className="text-xs text-slate-500 hover:text-slate-800 cursor-pointer font-medium"
              >
                Dismiss
              </button>
            </div>
            <p className="text-xs mt-1 text-slate-700 leading-relaxed font-medium">
              {syncBanner.message}
            </p>
            {syncBanner.failingView && (
              <p className="text-[11px] mt-1.5 font-mono text-rose-800 bg-rose-100/70 p-1 rounded inline-block">
                View: {syncBanner.failingView}
              </p>
            )}
          </div>
        </div>
      )}

      {/* Module 1: CBS Integration Status Area */}
      <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
        {/* Card 1: Adapter Mode & Connection Status */}
        <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] shadow-sm flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between mb-2">
              <span className="text-xs font-semibold text-[#5B6472]">CBS Adapter Mode</span>
              <button
                type="button"
                onClick={(!currentUser || currentUser.role === 'SYSADMIN') ? handleToggleMode : undefined}
                disabled={switchingMode || (!!currentUser && currentUser.role !== 'SYSADMIN')}
                className={`inline-flex items-center gap-1.5 px-2 py-0.5 rounded text-xs font-bold transition-all ${(!currentUser || currentUser.role === 'SYSADMIN') ? 'cursor-pointer' : 'cursor-not-allowed opacity-85'} ${(liveStatus?.cbsMode || cbsConfig?.mode) === 'REAL'
                    ? 'bg-emerald-50 text-emerald-700 border border-emerald-300 hover:bg-emerald-100'
                    : 'bg-[#EFF6FF] text-[#1D4ED8] border border-[#BFDBFE] hover:bg-blue-100'
                  }`}
                title={(!currentUser || currentUser.role === 'SYSADMIN') ? 'Click to toggle between SIMULATOR and REAL CBS mode' : 'Only SYSADMIN may switch CBS mode'}
              >
                <span
                  className={`w-2 h-2 rounded-full ${(liveStatus?.cbsMode || cbsConfig?.mode) === 'REAL' ? 'bg-emerald-500' : 'bg-[#2563EB]'
                    }`}
                />
                {switchingMode ? '...' : (liveStatus?.cbsMode || cbsConfig?.mode || 'SIMULATOR')}
              </button>
            </div>
            <div className="mt-2">
              <div className="flex items-center gap-2">
                <span
                  className={`w-2.5 h-2.5 rounded-full ${liveStatus?.connectionStatus === 'AVAILABLE'
                      ? 'bg-emerald-500'
                      : liveStatus?.connectionStatus === 'NOT_CONFIGURED'
                        ? 'bg-amber-500'
                        : 'bg-rose-500'
                    }`}
                />
                <span className="text-xs font-bold text-[#101828]">
                  {liveStatus?.connectionStatus || 'AVAILABLE'}
                </span>
              </div>
              <p className="text-[11px] text-[#5B6472] mt-1 line-clamp-2" title={liveStatus?.connectionMessage}>
                {liveStatus?.connectionMessage || 'CBS Simulator active and connected to cbs_sim schema.'}
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2 mt-3 pt-2 border-t border-slate-100 text-[11px]">
            <button
              type="button"
              onClick={() => { setShowConfigModal(true); loadCbsConfig(); }}
              className="text-[#00205B] font-semibold hover:underline flex items-center gap-1 cursor-pointer"
            >
              <Settings className="w-3.5 h-3.5" />
              Configure
            </button>
            <span className="text-slate-300">|</span>
            <button
              type="button"
              onClick={handleTestConnection}
              disabled={testingConnection}
              className="text-slate-600 font-semibold hover:text-slate-900 flex items-center gap-1 cursor-pointer"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${testingConnection ? 'animate-spin' : ''}`} />
              Test
            </button>
          </div>
        </div>

        {/* Card 2: Last Sync History & Results */}
        <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] shadow-sm">
          <span className="text-xs font-semibold text-[#5B6472]">Sync Execution Status</span>
          <div className="mt-2 space-y-1">
            <div className="flex items-center justify-between text-xs">
              <span className="text-[#5B6472]">Last Result:</span>
              <StatusChip label={liveStatus?.lastResult || 'NONE'} />
            </div>
            <div className="flex items-center justify-between text-xs">
              <span className="text-[#5B6472]">Last Success:</span>
              <span className="font-mono text-[11px] text-[#101828]">
                {liveStatus?.lastSuccessfulSync
                  ? liveStatus.lastSuccessfulSync.replace('T', ' ').substring(0, 19)
                  : 'None'}
              </span>
            </div>
            {liveStatus?.lastFailedSync && (
              <div className="flex items-center justify-between text-xs">
                <span className="text-rose-600">Last Failure:</span>
                <span className="font-mono text-[11px] text-rose-700">
                  {liveStatus.lastFailedSync.replace('T', ' ').substring(0, 19)}
                </span>
              </div>
            )}
          </div>
        </div>

        {/* Card 3: CIMS Master Records Synchronized */}
        <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] shadow-sm">
          <span className="text-xs font-semibold text-[#5B6472]">CIMS Master Records</span>
          <div className="mt-2 grid grid-cols-2 gap-2 text-xs">
            <div className="bg-[#F8FAFC] p-1.5 rounded border border-[#E2E8F0]">
              <span className="text-[10px] text-[#5B6472] block">Customers</span>
              <span className="font-bold text-sm text-[#101828]">{liveStatus?.syncedCustomersCount ?? customers.length}</span>
            </div>
            <div className="bg-[#F8FAFC] p-1.5 rounded border border-[#E2E8F0]">
              <span className="text-[10px] text-[#5B6472] block">Facilities</span>
              <span className="font-bold text-sm text-[#101828]">{liveStatus?.syncedLoansCount ?? facilities.length}</span>
            </div>
            <div className="bg-[#F8FAFC] p-1.5 rounded border border-[#E2E8F0]">
              <span className="text-[10px] text-[#5B6472] block">Collaterals</span>
              <span className="font-bold text-sm text-[#101828]">{liveStatus?.syncedCollateralsCount ?? collaterals.length}</span>
            </div>
            <div className="bg-[#F8FAFC] p-1.5 rounded border border-[#E2E8F0]">
              <span className="text-[10px] text-[#5B6472] block">Relationships</span>
              <span className="font-bold text-sm text-[#101828]">{liveStatus?.syncedLinksCount ?? 0}</span>
            </div>
          </div>
        </div>

        {/* Card 4: Sync Strategy & Operations */}
        <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] shadow-sm flex flex-col justify-between">
          <div>
            <span className="text-xs font-semibold text-[#5B6472]">Integration Trigger</span>
            <div className="text-[11px] text-[#5B6472] mt-1">
              Sync Mode: <span className="font-bold text-[#101828]">{liveStatus?.syncMode || 'MANUAL'}</span>
            </div>
          </div>
          <div className="flex gap-2 mt-3">
            <button
              onClick={handleBatchSync}
              disabled={batchSyncing}
              className="btn-primary py-1.5 px-3 text-xs flex-1 flex items-center justify-center gap-1.5"
            >
              <RotateCw className={`w-3.5 h-3.5 ${batchSyncing ? 'animate-spin' : ''}`} />
              {batchSyncing ? 'Syncing...' : 'Sync All Pending'}
            </button>
            <button
              onClick={loadStatus}
              title="Refresh Status"
              className="btn-ghost p-1.5 text-xs border border-[#E2E8F0] rounded"
            >
              <RefreshCw className="w-3.5 h-3.5 text-[#5B6472]" />
            </button>
          </div>
        </div>
      </div>

      {/* Tabs */}
      <div className="flex border-b border-slate-200 gap-2 bg-white px-4 pt-3 rounded-t-xl shadow-2xs">
        <button
          onClick={() => setActiveTab('customers')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 transition-colors flex items-center gap-2 ${activeTab === 'customers' ? 'border-[#00205B] text-[#00205B]' : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <Users className="w-4 h-4 text-[#EAA023]" />
          Customer Master ({customers.length})
        </button>
        <button
          onClick={() => setActiveTab('facilities')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 transition-colors flex items-center gap-2 ${activeTab === 'facilities' ? 'border-[#00205B] text-[#00205B]' : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <CreditCard className="w-4 h-4 text-[#00205B]" />
          Facility Master ({facilities.length})
        </button>
        <button
          onClick={() => setActiveTab('collaterals')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 transition-colors flex items-center gap-2 ${activeTab === 'collaterals' ? 'border-[#00205B] text-[#00205B]' : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <Building2 className="w-4 h-4 text-[#00205B]" />
          Collateral Master ({collaterals.length})
        </button>
        <button
          onClick={() => setActiveTab('logs')}
          className={`pb-3 px-4 text-xs font-bold border-b-2 transition-colors flex items-center gap-2 ${activeTab === 'logs' ? 'border-[#00205B] text-[#00205B]' : 'border-transparent text-slate-500 hover:text-slate-800'
            }`}
        >
          <Clock className="w-4 h-4 text-slate-500" />
          Sync Log ({syncLogs.length})
        </button>
      </div>

      {/* Tab Contents */}
      {activeTab === 'customers' && (
        <DataGrid
          title="Simulated Customer Master"
          subtitle="Core Banking Customer Records"
          data={customers}
          columns={customerColumns}
          keyExtractor={(c) => c.id}
          actions={
            <button
              onClick={() => {
                setModalError(null);
                setSelectedCust({
                  cif: `CIF-${Math.floor(100000 + Math.random() * 900000)}`,
                  customerType: 'Individual',
                  fullName: '',
                  nationalId: '',
                  businessRegNo: '',
                  taxIdNo: '',
                  dobOrIncorp: '1988-06-15',
                  gender: 'Male',
                  phone: '+251 91 123 4567',
                  email: '',
                  address: 'Addis Ababa, Kirkos Subcity, Woreda 03',
                  customerStatus: 'Active',
                  riskRating: 'Low',
                  businessSegment: 'Corporate Banking',
                  branch: branchOptions.length === 1 ? branchOptions[0].name : '',
                });
                setShowCustModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Create CBS Customer
            </button>
          }
        />
      )}

      {activeTab === 'facilities' && (
        <DataGrid
          title="Simulated Credit Facilities"
          subtitle="Core Banking Line & Credit Facilities"
          data={facilities}
          columns={facilityColumns}
          keyExtractor={(f) => f.id}
          actions={
            <button
              onClick={() => {
                setModalError(null);
                const approved = 10000000;
                const outstanding = 7500000;
                const defaultCustomer = customers[0];
                setSelectedFac({
                  lineCode: `FAC-${Math.floor(1000 + Math.random() * 9000)}`,
                  loanRefNo: `LN-CORP-2026-${Math.floor(100 + Math.random() * 900)}`,
                  facilityType: 'Term Loan',
                  lineCurrency: 'ETB',
                  revolvingLine: false,
                  approvedLimit: approved,
                  outstandingAmount: outstanding,
                  availableAmount: approved - outstanding,
                  collateralContribution: approved,
                  collateralPct: 100,
                  businessSegment: defaultCustomer?.businessSegment || 'Corporate Banking',
                  branch: defaultCustomer?.branch || '',
                  relationshipManager: 'Abebe Kebede',
                  limitStatus: 'Active',
                  lineStartDate: '2026-01-01',
                  lineExpiryDate: '2029-01-01',
                  nextReviewDate: '2026-12-31',
                  customerCif: defaultCustomer?.cif || 'CIF-000101',
                });
                setShowFacModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Create CBS Facility
            </button>
          }
        />
      )}

      {activeTab === 'collaterals' && (
        <DataGrid
          title="Simulated Collaterals & Linkages"
          subtitle="Core Banking Pledged Collateral Records"
          data={collaterals}
          columns={collateralColumns}
          keyExtractor={(c) => c.id}
          actions={
            <button
              onClick={() => {
                setModalError(null);
                const val = 15000000;
                const hc = 20;
                const defaultCustomer = customers[0];
                setSelectedCol({
                  collateralCode: `COL-2026-${Math.floor(100000 + Math.random() * 900000)}`,
                  collateralType: 'Property',
                  category: 'Building',
                  ownershipType: 'Borrower-owned',
                  currency: 'ETB',
                  collateralValue: val,
                  haircut: hc,
                  limitContribution: Math.round(val * (1 - hc / 100)),
                  businessSegment: defaultCustomer?.businessSegment || 'Corporate Banking',
                  branch: defaultCustomer?.branch || '',
                  startDate: '2026-01-15',
                  reviewDate: '2027-01-15',
                  tangible: true,
                  linkedLoanRefs: 'LN-CORP-2026-101',
                  linkedAccountNo: '0132089456200',
                  linkageType: 'Primary',
                  customerCif: defaultCustomer?.cif || 'CIF-000101',
                });
                setShowColModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Create CBS Collateral
            </button>
          }
        />
      )}

      {activeTab === 'logs' && (
        <div className="space-y-4">
          <div className="bg-white p-3 rounded-lg border border-[#E2E8F0] shadow-sm flex flex-wrap items-center justify-between gap-3 text-xs">
            <div className="flex items-center gap-2 flex-1 min-w-[240px]">
              <Search className="w-4 h-4 text-[#5B6472]" />
              <input
                type="text"
                value={logSearchTerm}
                onChange={(e) => setLogSearchTerm(e.target.value)}
                placeholder="Search logs by Entity ID, Sync ID, or Error message..."
                className="w-full p-1.5 border border-[#E2E8F0] rounded text-xs"
              />
            </div>
            <div className="flex items-center gap-2">
              <label className="text-[#5B6472] font-semibold">Result:</label>
              <select
                value={logResultFilter}
                onChange={(e) => setLogResultFilter(e.target.value as any)}
                className="p-1.5 border border-[#E2E8F0] rounded text-xs"
              >
                <option value="ALL">All Results</option>
                <option value="SUCCESS">SUCCESS</option>
                <option value="PARTIAL_SUCCESS">PARTIAL_SUCCESS</option>
                <option value="FAILED">FAILED</option>
              </select>
            </div>
            <div className="flex items-center gap-2">
              <label className="text-[#5B6472] font-semibold">Entity:</label>
              <select
                value={logEntityFilter}
                onChange={(e) => setLogEntityFilter(e.target.value as any)}
                className="p-1.5 border border-[#E2E8F0] rounded text-xs"
              >
                <option value="ALL">All Entities</option>
                <option value="Customer">Customer</option>
                <option value="Facility">Facility</option>
                <option value="Collateral">Collateral</option>
                <option value="ALL">Batch / All</option>
              </select>
            </div>
            {(logSearchTerm || logResultFilter !== 'ALL' || logEntityFilter !== 'ALL') && (
              <button
                onClick={() => {
                  setLogSearchTerm('');
                  setLogResultFilter('ALL');
                  setLogEntityFilter('ALL');
                }}
                className="text-xs text-blue-600 hover:underline font-medium"
              >
                Reset Filters
              </button>
            )}
          </div>

          <DataGrid
            title="CBS to CIMS Synchronization History"
            subtitle={`Showing ${filteredLogs.length} audit records with operational metrics`}
            data={filteredLogs}
            columns={logColumns}
            keyExtractor={(l) => l.id}
          />
        </div>
      )}

      <datalist id="cbs-sim-customer-cifs">
        {customers.map((c) => (
          <option key={c.id || c.cif} value={c.cif}>
            {c.fullName} — {c.branch} ({c.businessSegment})
          </option>
        ))}
      </datalist>

      {/* Customer Create/Edit Modal */}
      {showCustModal && selectedCust && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-xl w-full overflow-hidden">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Create/Edit Simulated CBS Customer Master</h3>
                <p className="text-[11px] text-blue-200">CBS Source-System Customer Records</p>
              </div>
              <button onClick={() => setShowCustModal(false)} className="text-white/80 hover:text-white cursor-pointer">✕</button>
            </div>
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                setModalError(null);
                if (!selectedCust.cif?.trim()) {
                  setModalError('Customer CIF is required.');
                  return;
                }
                if (!selectedCust.fullName?.trim()) {
                  setModalError('Customer Full Name is required.');
                  return;
                }
                try {
                  const shouldSync = autoSyncOnSubmitRef.current;
                  await onSaveCustomer(selectedCust, shouldSync);
                  setShowCustModal(false);
                  if (shouldSync) {
                    setSyncBanner({
                      type: 'success',
                      title: 'Customer Registered & Synced',
                      message: `${selectedCust.fullName} (${selectedCust.cif}) is now visible in CBAIMS under ${selectedCust.branch || 'assigned branch'}.`,
                    });
                  }
                } catch (err: any) {
                  setModalError(err?.message || 'Failed to save customer in CBS simulator.');
                } finally {
                  autoSyncOnSubmitRef.current = false;
                }
              }}
              className="p-5 space-y-4 max-h-[80vh] overflow-y-auto text-xs"
            >
              {modalError && (
                <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded flex items-center gap-2">
                  <AlertTriangle className="w-4 h-4 text-rose-600 flex-shrink-0" />
                  <span className="text-xs font-semibold">{modalError}</span>
                </div>
              )}
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">CIF (Customer ID) (M)</label>
                  <input
                    type="text"
                    required
                    value={selectedCust.cif || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, cif: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Customer Type (M)</label>
                  <select
                    value={selectedCust.customerType || 'Individual'}
                    onChange={(e) => setSelectedCust({ ...selectedCust, customerType: e.target.value as any })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Individual">Individual</option>
                    <option value="Business Organization">Business Organization</option>
                    <option value="Government Entity">Government Entity</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Full Name / Business Name (M)</label>
                <input
                  type="text"
                  required
                  value={selectedCust.fullName || ''}
                  onChange={(e) => setSelectedCust({ ...selectedCust, fullName: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">National ID / Passport (O)</label>
                  <input
                    type="text"
                    value={selectedCust.nationalId || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, nationalId: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Business Reg No. (O)</label>
                  <input
                    type="text"
                    value={selectedCust.businessRegNo || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, businessRegNo: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Tax ID / TIN (O)</label>
                  <input
                    type="text"
                    value={selectedCust.taxIdNo || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, taxIdNo: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Date of Birth / Incorporation</label>
                  <input
                    type="date"
                    value={selectedCust.dobOrIncorp || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, dobOrIncorp: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Gender</label>
                  <select
                    value={selectedCust.gender || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, gender: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="">Select Gender</option>
                    <option value="Male">Male</option>
                    <option value="Female">Female</option>
                    <option value="Other">Other</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Customer Status (CBS Master)</label>
                  <select
                    value={selectedCust.customerStatus || 'Active'}
                    onChange={(e) => setSelectedCust({ ...selectedCust, customerStatus: e.target.value as any })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-semibold"
                  >
                    <option value="Active">Active</option>
                    <option value="Dormant">Dormant</option>
                    <option value="Closed">Closed</option>
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Phone Number (M)</label>
                  <input
                    type="text"
                    required
                    value={selectedCust.phone || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, phone: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Email</label>
                  <input
                    type="email"
                    value={selectedCust.email || ''}
                    onChange={(e) => setSelectedCust({ ...selectedCust, email: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Address / Registered Location</label>
                <textarea
                  rows={2}
                  value={selectedCust.address || ''}
                  onChange={(e) => setSelectedCust({ ...selectedCust, address: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Business Segment (M)</label>
                  <select
                    value={selectedCust.businessSegment || 'Corporate Banking'}
                    onChange={(e) => setSelectedCust({ ...selectedCust, businessSegment: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Corporate Banking">Corporate Banking</option>
                    <option value="Retail Banking">Retail Banking</option>
                    <option value="MSME Banking">MSME Banking</option>
                    <option value="Interest-Free Banking (IFB)">Interest-Free Banking (IFB)</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Branch (M)</label>
                  {renderBranchSelect(selectedCust.branch, (nextBranch) =>
                    setSelectedCust({ ...selectedCust, branch: nextBranch })
                  )}
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Risk Rating (CBS Master)</label>
                  <select
                    value={selectedCust.riskRating || 'Low'}
                    onChange={(e) => setSelectedCust({ ...selectedCust, riskRating: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-semibold"
                  >
                    <option value="Low">Low</option>
                    <option value="Medium">Medium</option>
                    <option value="High">High</option>
                    <option value="Watch">Watch</option>
                  </select>
                </div>
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button type="button" onClick={() => setShowCustModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = false; }}
                  className="btn-secondary"
                >
                  Save Draft
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = true; }}
                  className="btn-primary"
                >
                  Save &amp; Sync to CBAIMS
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Facility Create/Edit Modal */}
      {showFacModal && selectedFac && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-xl w-full overflow-hidden">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Create/Edit Simulated Facility</h3>
                <p className="text-[11px] text-blue-200">Core Banking Facility Master Data</p>
              </div>
              <button onClick={() => setShowFacModal(false)} className="text-white/80 hover:text-white cursor-pointer">✕</button>
            </div>
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                setModalError(null);
                if (!selectedFac.lineCode?.trim()) {
                  setModalError('Facility Line Code is required.');
                  return;
                }
                if (!selectedFac.loanRefNo?.trim()) {
                  setModalError('Loan Reference Number is required.');
                  return;
                }
                if (!selectedFac.customerCif?.trim()) {
                  setModalError('Customer CIF is required.');
                  return;
                }
                const cifExists = customers.some(
                  (c) => c.cif?.trim().toLowerCase() === selectedFac.customerCif?.trim().toLowerCase()
                );
                if (!cifExists) {
                  setModalError(`Customer with CIF "${selectedFac.customerCif}" does not exist in CBS customer master. Please create the customer first.`);
                  return;
                }
                if ((selectedFac.approvedLimit || 0) < 0) {
                  setModalError('Approved Limit cannot be negative.');
                  return;
                }
                if ((selectedFac.outstandingAmount || 0) < 0) {
                  setModalError('Outstanding Amount cannot be negative.');
                  return;
                }
                try {
                  const shouldSync = autoSyncOnSubmitRef.current;
                  await onSaveFacility(selectedFac, shouldSync);
                  setShowFacModal(false);
                  if (shouldSync) {
                    setSyncBanner({
                      type: 'success',
                      title: 'Facility Registered & Synced',
                      message: `Facility "${selectedFac.loanRefNo}" (${selectedFac.customerCif}) is now visible in CBAIMS under ${selectedFac.branch || 'assigned branch'}.`,
                    });
                  }
                } catch (err: any) {
                  setModalError(err?.message || 'Failed to save facility in CBS simulator.');
                } finally {
                  autoSyncOnSubmitRef.current = false;
                }
              }}
              className="p-5 space-y-4 max-h-[80vh] overflow-y-auto text-xs"
            >
              {modalError && (
                <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded flex items-center gap-2">
                  <AlertTriangle className="w-4 h-4 text-rose-600 flex-shrink-0" />
                  <span className="text-xs font-semibold">{modalError}</span>
                </div>
              )}
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Line Code (M)</label>
                  <input
                    type="text"
                    required
                    value={selectedFac.lineCode || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, lineCode: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Customer CIF (M)</label>
                  <input
                    type="text"
                    required
                    list="cbs-sim-customer-cifs"
                    value={selectedFac.customerCif || ''}
                    onChange={(e) => {
                      const nextCif = e.target.value;
                      const matched = findCustomerByCif(nextCif);
                      setSelectedFac({
                        ...selectedFac,
                        customerCif: nextCif,
                        ...(matched?.branch ? { branch: matched.branch } : {}),
                        ...(matched?.businessSegment ? { businessSegment: matched.businessSegment } : {}),
                      });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                  {(() => {
                    const matched = findCustomerByCif(selectedFac.customerCif);
                    return matched ? (
                      <p className="text-[10px] text-emerald-700 mt-0.5">
                        {matched.fullName} · {matched.branch} ({matched.businessSegment})
                      </p>
                    ) : null;
                  })()}
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Loan Ref No. (M)</label>
                  <input
                    type="text"
                    required
                    value={selectedFac.loanRefNo || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, loanRefNo: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Facility Type (M)</label>
                  <select
                    value={selectedFac.facilityType || 'Term Loan'}
                    onChange={(e) => setSelectedFac({ ...selectedFac, facilityType: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Term Loan">Term Loan</option>
                    <option value="Overdraft">Overdraft</option>
                    <option value="Revolving Credit">Revolving Credit</option>
                    <option value="Trade Finance">Trade Finance</option>
                    <option value="Mortgage">Mortgage</option>
                    <option value="Working Capital">Working Capital</option>
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Line Currency</label>
                  <select
                    value={selectedFac.lineCurrency || 'ETB'}
                    onChange={(e) => setSelectedFac({ ...selectedFac, lineCurrency: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="ETB">ETB</option>
                    <option value="USD">USD</option>
                    <option value="EUR">EUR</option>
                    <option value="GBP">GBP</option>
                  </select>
                </div>
                <div className="flex items-center gap-2 pt-6">
                  <input
                    type="checkbox"
                    id="revolvingLineCheckbox"
                    checked={!!selectedFac.revolvingLine}
                    onChange={(e) => setSelectedFac({ ...selectedFac, revolvingLine: e.target.checked })}
                    className="rounded text-blue-600 focus:ring-blue-500 w-4 h-4"
                  />
                  <label htmlFor="revolvingLineCheckbox" className="font-semibold text-[#101828]">Revolving Credit Line</label>
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Approved Limit (M)</label>
                  <input
                    type="number"
                    required
                    value={selectedFac.approvedLimit ?? ''}
                    onChange={(e) => {
                      const app = e.target.value === '' ? ('' as any) : Number(e.target.value);
                      const out = selectedFac.outstandingAmount || 0;
                      setSelectedFac({ ...selectedFac, approvedLimit: app, availableAmount: app === '' ? 0 : Math.max(0, app - out) });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Outstanding Amount (M)</label>
                  <input
                    type="number"
                    required
                    value={selectedFac.outstandingAmount ?? ''}
                    onChange={(e) => {
                      const out = e.target.value === '' ? ('' as any) : Number(e.target.value);
                      const app = selectedFac.approvedLimit || 0;
                      setSelectedFac({ ...selectedFac, outstandingAmount: out, availableAmount: out === '' ? app : Math.max(0, app - out) });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Available Amount (Derived)</label>
                  <input
                    type="number"
                    readOnly
                    value={selectedFac.availableAmount !== undefined ? selectedFac.availableAmount : Math.max(0, (selectedFac.approvedLimit || 0) - (selectedFac.outstandingAmount || 0))}
                    className="w-full p-2 border border-[#E2E8F0] bg-gray-50 rounded tabular-nums font-semibold text-gray-700"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Collateral Contribution</label>
                  <input
                    type="number"
                    value={selectedFac.collateralContribution ?? ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, collateralContribution: e.target.value === '' ? ('' as any) : Number(e.target.value) })}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Collateral % Required</label>
                  <input
                    type="number"
                    value={selectedFac.collateralPct ?? ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, collateralPct: e.target.value === '' ? ('' as any) : Number(e.target.value) })}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Business Segment (M)</label>
                  <select
                    value={selectedFac.businessSegment || 'Corporate Banking'}
                    onChange={(e) => setSelectedFac({ ...selectedFac, businessSegment: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Corporate Banking">Corporate Banking</option>
                    <option value="Retail Banking">Retail Banking</option>
                    <option value="MSME Banking">MSME Banking</option>
                    <option value="Interest-Free Banking (IFB)">Interest-Free Banking (IFB)</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Branch (M)</label>
                  {renderBranchSelect(selectedFac.branch, (nextBranch) =>
                    setSelectedFac({ ...selectedFac, branch: nextBranch })
                  )}
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Relationship Manager</label>
                  <input
                    type="text"
                    value={selectedFac.relationshipManager || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, relationshipManager: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Start Date (M)</label>
                  <input
                    type="date"
                    required
                    value={selectedFac.lineStartDate || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, lineStartDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Expiry Date (M)</label>
                  <input
                    type="date"
                    required
                    value={selectedFac.lineExpiryDate || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, lineExpiryDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Next Review Date</label>
                  <input
                    type="date"
                    value={selectedFac.nextReviewDate || ''}
                    onChange={(e) => setSelectedFac({ ...selectedFac, nextReviewDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Limit Status (CBS Master)</label>
                <select
                  value={selectedFac.limitStatus || 'Active'}
                  onChange={(e) => setSelectedFac({ ...selectedFac, limitStatus: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded font-semibold"
                >
                  <option value="Active">Active</option>
                  <option value="Frozen">Frozen</option>
                  <option value="Closed">Closed</option>
                  <option value="Matured">Matured</option>
                  <option value="Default">Default</option>
                </select>
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button type="button" onClick={() => setShowFacModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = false; }}
                  className="btn-secondary"
                >
                  Save Draft
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = true; }}
                  className="btn-primary"
                >
                  Save &amp; Sync to CBAIMS
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Collateral Create/Edit Modal */}
      {showColModal && selectedCol && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-xl w-full overflow-hidden">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Create/Edit Simulated Collateral</h3>
                <p className="text-[11px] text-blue-200">Core Banking Collateral Master Data</p>
              </div>
              <button onClick={() => setShowColModal(false)} className="text-white/80 hover:text-white cursor-pointer">✕</button>
            </div>
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                setModalError(null);
                if (!selectedCol.collateralCode?.trim()) {
                  setModalError('Collateral Code is required.');
                  return;
                }
                if (!selectedCol.customerCif?.trim()) {
                  setModalError('Customer CIF is required.');
                  return;
                }
                const cifExists = customers.some(
                  (c) => c.cif?.trim().toLowerCase() === selectedCol.customerCif?.trim().toLowerCase()
                );
                if (!cifExists) {
                  setModalError(`Customer with CIF "${selectedCol.customerCif}" does not exist in CBS customer master. Please create the customer first.`);
                  return;
                }
                const val = selectedCol.collateralValue || 0;
                if (val <= 0) {
                  setModalError('Collateral Value must be greater than zero.');
                  return;
                }
                const hc = selectedCol.haircut || 0;
                if (hc < 0 || hc > 100) {
                  setModalError('Haircut percentage must be between 0% and 100%.');
                  return;
                }
                const derivedLimit = Math.round(val * (1 - hc / 100));
                try {
                  const shouldSync = autoSyncOnSubmitRef.current;
                  await onSaveCollateral({
                    ...selectedCol,
                    limitContribution: derivedLimit,
                    currency: selectedCol.currency || 'ETB',
                    collateralType: selectedCol.collateralType || 'Building',
                    ownershipType: selectedCol.ownershipType || 'Borrower-owned',
                  }, shouldSync);
                  setShowColModal(false);
                  if (shouldSync) {
                    setSyncBanner({
                      type: 'success',
                      title: 'Collateral Registered & Synced',
                      message: `Collateral "${selectedCol.collateralCode}" (${selectedCol.customerCif}) is now visible in CBAIMS under ${selectedCol.branch || 'assigned branch'}.`,
                    });
                  }
                } catch (err: any) {
                  setModalError(err?.message || 'Failed to save collateral in CBS simulator.');
                } finally {
                  autoSyncOnSubmitRef.current = false;
                }
              }}
              className="p-5 space-y-4 max-h-[80vh] overflow-y-auto text-xs"
            >
              {modalError && (
                <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded flex items-center gap-2">
                  <AlertTriangle className="w-4 h-4 text-rose-600 flex-shrink-0" />
                  <span className="text-xs font-semibold">{modalError}</span>
                </div>
              )}
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Collateral Code (M)</label>
                  <input
                    type="text"
                    required
                    value={selectedCol.collateralCode || ''}
                    onChange={(e) => setSelectedCol({ ...selectedCol, collateralCode: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Customer CIF (M)</label>
                  <input
                    type="text"
                    required
                    list="cbs-sim-customer-cifs"
                    value={selectedCol.customerCif || ''}
                    onChange={(e) => {
                      const nextCif = e.target.value;
                      const matched = findCustomerByCif(nextCif);
                      setSelectedCol({
                        ...selectedCol,
                        customerCif: nextCif,
                        ...(matched?.branch ? { branch: matched.branch } : {}),
                        ...(matched?.businessSegment ? { businessSegment: matched.businessSegment } : {}),
                      });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                  {(() => {
                    const matched = findCustomerByCif(selectedCol.customerCif);
                    return matched ? (
                      <p className="text-[10px] text-emerald-700 mt-0.5">
                        {matched.fullName} · {matched.branch} ({matched.businessSegment})
                      </p>
                    ) : null;
                  })()}
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Description (M)</label>
                <textarea
                  required
                  rows={2}
                  value={selectedCol.description || ''}
                  onChange={(e) => setSelectedCol({ ...selectedCol, description: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Category (M)</label>
                  <select
                    value={selectedCol.category || 'Property'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, category: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Property">Property</option>
                    <option value="Vehicle">Vehicle</option>
                    <option value="Plant and Machinery">Plant and Machinery</option>
                    <option value="Precious Metal">Precious Metal</option>
                    <option value="Marketable Share">Marketable Share</option>
                    <option value="Guarantee">Guarantee</option>
                    <option value="Cash and Cash Equivalent">Cash and Cash Equivalent</option>
                    <option value="Inventory">Inventory</option>
                    <option value="Clean">Clean</option>
                    <option value="Building">Building (1001 - Property)</option>
                    <option value="Business Mortgage">Business Mortgage (1007 - Property)</option>
                    <option value="Vehicle">Vehicle (1002 - Vehicle)</option>
                    <option value="Machinery, Plant & Equipment (MPE)">Machinery, Plant &amp; Equipment (Y - Plant and Machinery)</option>
                    <option value="Bullion, Precious Metals & Valuable Assets">Bullion, Precious Metals &amp; Valuable Assets (L - Precious Metal)</option>
                    <option value="Share Certificate">Share Certificate (1004 - Marketable Share)</option>
                    <option value="Security Issued by Government">Security Issued by Government (1012 - Marketable Share)</option>
                    <option value="Guarantee">Guarantee (4 - Guarantee)</option>
                    <option value="Personal Guarantee">Personal Guarantee (1006 - Guarantee)</option>
                    <option value="Merchant (Merchandise and Inventory)">Merchant (Merchandise and Inventory) (1005 - Inventory)</option>
                    <option value="CASA Account">CASA Account (2 - Cash and Cash Equivalent)</option>
                    <option value="Term Deposit">Term Deposit (5 - Cash and Cash Equivalent)</option>
                    <option value="Cash">Cash (1003 - Cash and Cash Equivalent)</option>
                    <option value="Clean (Clean Loan/Unsecured)">Clean (Clean Loan/Unsecured) (1008 - Clean)</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Collateral Type (Asset Type)</label>
                  <select
                    value={selectedCol.collateralType || 'Building'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, collateralType: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Building">Building</option>
                    <option value="Business Mortgage">Business Mortgage</option>
                    <option value="Vehicle">Vehicle</option>
                    <option value="Machinery, Plant & Equipment (MPE)">Machinery, Plant &amp; Equipment (MPE)</option>
                    <option value="Bullion, Precious Metals & Valuable Assets">Bullion, Precious Metals &amp; Valuable Assets</option>
                    <option value="Share Certificate">Share Certificate</option>
                    <option value="Security Issued by Government">Security Issued by Government</option>
                    <option value="Guarantee">Guarantee</option>
                    <option value="Personal Guarantee">Personal Guarantee</option>
                    <option value="Foreign Bank Guarantee">Foreign Bank Guarantee</option>
                    <option value="Export Credit Guarantee(ECG)">Export Credit Guarantee(ECG)</option>
                    <option value="Export LC">Export LC</option>
                    <option value="CASA Account">CASA Account</option>
                    <option value="Term Deposit">Term Deposit</option>
                    <option value="Cash">Cash</option>
                    <option value="Negotiable bill of Payment">Negotiable bill of Payment</option>
                    <option value="Merchant (Merchandise and Inventory)">Merchant (Merchandise and Inventory)</option>
                    <option value="Clean (Clean Loan/Unsecured)">Clean (Clean Loan/Unsecured)</option>
                    <option value="Construction Machinery">Construction Machinery</option>
                    <option value="Industrial Machinery">Industrial Machinery</option>
                    <option value="Livestock">Livestock</option>
                    <option value="Warehouse Receipt">Warehouse Receipt</option>
                    <option value="IP Rights">IP Rights</option>
                    <option value="Other">Other</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Ownership Type (M)</label>
                  <select
                    value={selectedCol.ownershipType || 'Borrower-owned'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, ownershipType: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Borrower-owned">Borrower-owned</option>
                    <option value="Third-party-owned">Third-party-owned</option>
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Currency</label>
                  <select
                    value={selectedCol.currency || 'ETB'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, currency: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="ETB">ETB</option>
                    <option value="USD">USD</option>
                    <option value="EUR">EUR</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Collateral Value (M)</label>
                  <input
                    type="number"
                    required
                    value={selectedCol.collateralValue ?? ''}
                    onChange={(e) => {
                      const v = e.target.value === '' ? ('' as any) : Number(e.target.value);
                      const hc = selectedCol.haircut || 0;
                      setSelectedCol({ ...selectedCol, collateralValue: v, limitContribution: v === '' ? 0 : Math.round(v * (1 - hc / 100)) });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Haircut %</label>
                  <input
                    type="number"
                    value={selectedCol.haircut ?? ''}
                    onChange={(e) => {
                      const hc = e.target.value === '' ? ('' as any) : Number(e.target.value);
                      const v = selectedCol.collateralValue || 0;
                      setSelectedCol({ ...selectedCol, haircut: hc, limitContribution: hc === '' ? v : Math.round(v * (1 - hc / 100)) });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded tabular-nums"
                  />
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Limit Contribution (Derived from Value & Haircut)</label>
                <input
                  type="number"
                  readOnly
                  value={Math.round((selectedCol.collateralValue || 0) * (1 - (selectedCol.haircut || 0) / 100))}
                  className="w-full p-2 border border-[#E2E8F0] bg-gray-50 rounded tabular-nums font-semibold text-gray-700"
                />
                <span className="text-[10px] text-gray-500">Calculated as Collateral Value × (1 - Haircut%)</span>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Start Date (M)</label>
                  <input
                    type="date"
                    required
                    value={selectedCol.startDate || ''}
                    onChange={(e) => setSelectedCol({ ...selectedCol, startDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Review Date</label>
                  <input
                    type="date"
                    value={selectedCol.reviewDate || ''}
                    onChange={(e) => setSelectedCol({ ...selectedCol, reviewDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  />
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3 items-center">
                <div className="flex items-center gap-2 pt-4">
                  <input
                    type="checkbox"
                    id="tangibleCheckbox"
                    checked={selectedCol.tangible !== false}
                    onChange={(e) => setSelectedCol({ ...selectedCol, tangible: e.target.checked })}
                    className="rounded text-blue-600 focus:ring-blue-500 w-4 h-4"
                  />
                  <label htmlFor="tangibleCheckbox" className="font-semibold text-[#101828]">Tangible Asset</label>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Business Segment</label>
                  <select
                    value={selectedCol.businessSegment || 'Corporate Banking'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, businessSegment: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Corporate Banking">Corporate Banking</option>
                    <option value="Retail Banking">Retail Banking</option>
                    <option value="MSME Banking">MSME Banking</option>
                    <option value="Interest-Free Banking (IFB)">Interest-Free Banking (IFB)</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Branch (M)</label>
                  {renderBranchSelect(selectedCol.branch, (nextBranch) =>
                    setSelectedCol({ ...selectedCol, branch: nextBranch })
                  )}
                </div>
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Linked Loan Reference(s)</label>
                  <input
                    type="text"
                    value={selectedCol.linkedLoanRefs || ''}
                    onChange={(e) => setSelectedCol({ ...selectedCol, linkedLoanRefs: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Linked Account Number</label>
                  <input
                    type="text"
                    value={selectedCol.linkedAccountNo || ''}
                    onChange={(e) => setSelectedCol({ ...selectedCol, linkedAccountNo: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-mono"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">Linkage Type</label>
                  <select
                    value={selectedCol.linkageType || 'Primary'}
                    onChange={(e) => setSelectedCol({ ...selectedCol, linkageType: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded"
                  >
                    <option value="Primary">Primary</option>
                    <option value="Secondary">Secondary</option>
                    <option value="Cross-Collateral">Cross-Collateral</option>
                  </select>
                </div>
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button type="button" onClick={() => setShowColModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = false; }}
                  className="btn-secondary"
                >
                  Save Draft
                </button>
                <button
                  type="submit"
                  onClick={() => { autoSyncOnSubmitRef.current = true; }}
                  className="btn-primary"
                >
                  Save &amp; Sync to CBAIMS
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Log Inspection & Payload Modal */}
      {inspectedLog && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-2xl w-full overflow-hidden">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div className="flex items-center gap-2">
                <Info className="w-4 h-4 text-[#EAA023]" />
                <div>
                  <h3 className="text-sm font-bold">Sync Operation Diagnostic Details</h3>
                  <p className="text-[11px] text-blue-200">Sync ID: {inspectedLog.id}</p>
                </div>
              </div>
              <button onClick={() => setInspectedLog(null)} className="text-white/80 hover:text-white cursor-pointer">✕</button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto text-xs">
              <div className="grid grid-cols-2 gap-3">
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Entity Domain</span>
                  <span className="font-bold text-[#101828] text-sm">{inspectedLog.entityType}</span>
                </div>
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Entity ID / Target</span>
                  <span className="font-bold font-mono text-[#101828] text-sm">{inspectedLog.entityId}</span>
                </div>
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Source System</span>
                  <span className="font-semibold text-[#101828]">{inspectedLog.sourceSystem || 'CBS_SIM'}</span>
                </div>
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Result Status</span>
                  <StatusChip label={inspectedLog.result} />
                </div>
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Start Time</span>
                  <span className="font-mono text-[#101828]">{inspectedLog.startTime ? inspectedLog.startTime.replace('T', ' ').substring(0, 19) : inspectedLog.timestamp?.replace('T', ' ').substring(0, 19)}</span>
                </div>
                <div className="bg-[#F8FAFC] p-2.5 rounded border border-[#E2E8F0]">
                  <span className="text-[#5B6472] block text-[11px]">Completion Time</span>
                  <span className="font-mono text-[#101828]">{inspectedLog.completionTime ? inspectedLog.completionTime.replace('T', ' ').substring(0, 19) : inspectedLog.timestamp?.replace('T', ' ').substring(0, 19)}</span>
                </div>
              </div>

              {/* Counts Breakdown if available */}
              {(inspectedLog.customerCount !== undefined || inspectedLog.recordsProcessed !== undefined) && (
                <div className="bg-[#F8FAFC] p-3 rounded border border-[#E2E8F0]">
                  <span className="font-bold text-[#101828] text-xs block mb-2">Batch Statistics</span>
                  <div className="grid grid-cols-4 gap-2 text-center text-xs">
                    <div className="bg-white p-2 rounded border border-[#E2E8F0]">
                      <span className="text-[10px] text-[#5B6472] block">Customers</span>
                      <span className="font-bold text-[#101828]">{inspectedLog.customerCount ?? '—'}</span>
                    </div>
                    <div className="bg-white p-2 rounded border border-[#E2E8F0]">
                      <span className="text-[10px] text-[#5B6472] block">Facilities</span>
                      <span className="font-bold text-[#101828]">{inspectedLog.facilityCount ?? '—'}</span>
                    </div>
                    <div className="bg-white p-2 rounded border border-[#E2E8F0]">
                      <span className="text-[10px] text-[#5B6472] block">Collaterals</span>
                      <span className="font-bold text-[#101828]">{inspectedLog.collateralCount ?? '—'}</span>
                    </div>
                    <div className="bg-white p-2 rounded border border-[#E2E8F0]">
                      <span className="text-[10px] text-[#5B6472] block">Relationships</span>
                      <span className="font-bold text-[#101828]">{inspectedLog.relationshipCount ?? '—'}</span>
                    </div>
                  </div>
                </div>
              )}

              {/* Error Information */}
              {inspectedLog.errorMessage && (
                <div className="bg-rose-50 border border-rose-200 text-rose-800 p-3 rounded">
                  <div className="flex items-center gap-1.5 font-bold mb-1">
                    <XCircle className="w-4 h-4 text-rose-600" />
                    <span>Error Diagnostic Log</span>
                  </div>
                  <pre className="text-[11px] whitespace-pre-wrap font-mono mt-1 overflow-x-auto">
                    {inspectedLog.errorMessage}
                  </pre>
                </div>
              )}

              {/* Payload Snapshot */}
              {inspectedLog.payloadJson && (
                <div>
                  <span className="font-bold text-[#101828] block mb-1">Payload / Execution Snapshot</span>
                  <pre className="bg-[#0F172A] text-slate-100 p-3 rounded font-mono text-[11px] overflow-x-auto max-h-48">
                    {inspectedLog.payloadJson}
                  </pre>
                </div>
              )}

              <div className="flex justify-end pt-3 border-t border-[#E2E8F0]">
                <button
                  type="button"
                  onClick={() => setInspectedLog(null)}
                  className="btn-primary py-1.5 px-4"
                >
                  Close
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Real CBS Oracle Connection Modal */}
      {showConfigModal && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-2xs flex items-center justify-center z-50 p-4 animate-fadeIn">
          <div className="bg-white rounded-2xl border border-slate-300 shadow-2xl max-w-2xl w-full overflow-hidden">
            <div className="bg-[#00205B] text-white px-6 py-4 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Server className="w-5 h-5 text-emerald-400" />
                <h3 className="font-bold text-base">Core Banking System (CBS) Oracle Configuration</h3>
              </div>
              <button
                onClick={() => setShowConfigModal(false)}
                className="text-white/80 hover:text-white cursor-pointer font-bold"
              >
                ✕
              </button>
            </div>

            <div className="p-6 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="bg-slate-50 border border-slate-200 rounded-lg p-3 text-xs text-slate-700 flex gap-2.5">
                <Info className="w-4 h-4 text-blue-600 shrink-0 mt-0.5" />
                <div>
                  <p className="font-semibold text-slate-800">Bank Security &amp; Architectural Safeguards</p>
                  <p className="mt-0.5 leading-relaxed text-slate-600">
                    CBAIMS connects with strict <strong>read-only</strong> access to Core Banking. Zero write-back is executed on CBS.
                    Permitted deployment server egress: <code>172.22.10.55</code>.
                  </p>
                </div>
              </div>

              {/* Adapter Mode Selector */}
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">Active Integration Target</label>
                <div className="grid grid-cols-2 gap-3">
                  <button
                    type="button"
                    onClick={async () => {
                      if ((liveStatus?.cbsMode || cbsConfig?.mode) !== 'REAL') {
                        await handleToggleMode();
                      }
                    }}
                    className={`p-3 rounded-lg border text-left flex items-start gap-2.5 transition-all cursor-pointer ${(liveStatus?.cbsMode || cbsConfig?.mode) === 'REAL'
                        ? 'border-emerald-500 bg-emerald-50/50 text-emerald-950 font-semibold'
                        : 'border-slate-200 hover:border-slate-300 text-slate-600'
                      }`}
                  >
                    <Server className="w-4 h-4 mt-0.5 text-emerald-600 shrink-0" />
                    <div>
                      <div className="text-xs font-bold flex items-center gap-1">
                        REAL CBS (Oracle Flexcube)
                        {(liveStatus?.cbsMode || cbsConfig?.mode) === 'REAL' && (
                          <span className="text-[10px] bg-emerald-100 text-emerald-800 px-1 rounded">Active</span>
                        )}
                      </div>
                      <div className="text-[11px] font-normal text-slate-500">Live Core Banking connection</div>
                    </div>
                  </button>

                  <button
                    type="button"
                    onClick={async () => {
                      if ((liveStatus?.cbsMode || cbsConfig?.mode) !== 'SIMULATOR') {
                        await handleToggleMode();
                      }
                    }}
                    className={`p-3 rounded-lg border text-left flex items-start gap-2.5 transition-all cursor-pointer ${(liveStatus?.cbsMode || cbsConfig?.mode) === 'SIMULATOR'
                        ? 'border-amber-500 bg-amber-50/50 text-amber-950 font-semibold'
                        : 'border-slate-200 hover:border-slate-300 text-slate-600'
                      }`}
                  >
                    <Database className="w-4 h-4 mt-0.5 text-amber-600 shrink-0" />
                    <div>
                      <div className="text-xs font-bold flex items-center gap-1">
                        CBS SIMULATOR
                        {(liveStatus?.cbsMode || cbsConfig?.mode) === 'SIMULATOR' && (
                          <span className="text-[10px] bg-amber-100 text-amber-800 px-1 rounded">Active</span>
                        )}
                      </div>
                      <div className="text-[11px] font-normal text-slate-500">Isolated development &amp; test stand-in</div>
                    </div>
                  </button>
                </div>
              </div>

              {/* JDBC URL */}
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  Oracle JDBC URL <span className="text-rose-500">*</span>
                </label>
                <input
                  type="text"
                  value={configForm.jdbcUrl}
                  onChange={(e) => setConfigForm({ ...configForm, jdbcUrl: e.target.value })}
                  placeholder="jdbc:oracle:thin:@//10.41.30.114:1521/FCUBUAT"
                  className="w-full text-xs font-mono p-2.5 border border-slate-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-[#00205B]"
                />
                <span className="text-[11px] text-slate-500 mt-0.5 block">
                  Target host format: <code>jdbc:oracle:thin:@//&lt;host&gt;:&lt;port&gt;/&lt;service_name&gt;</code>
                </span>
              </div>

              {/* Username & Password */}
              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">
                    Oracle Database User <span className="text-rose-500">*</span>
                  </label>
                  <input
                    type="text"
                    value={configForm.username}
                    onChange={(e) => setConfigForm({ ...configForm, username: e.target.value })}
                    placeholder="CBAIMSUSER"
                    className="w-full text-xs font-mono p-2.5 border border-slate-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-[#00205B]"
                  />
                </div>

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">
                    Oracle Password {cbsConfig?.oracle?.hasPassword && <span className="text-emerald-600 font-normal">(Configured)</span>}
                  </label>
                  <div className="relative">
                    <input
                      type={showPassword ? 'text' : 'password'}
                      value={configForm.password}
                      onChange={(e) => setConfigForm({ ...configForm, password: e.target.value })}
                      placeholder={cbsConfig?.oracle?.hasPassword ? '••••••••  (Leave empty to keep current)' : 'Enter Oracle password'}
                      className="w-full text-xs font-mono p-2.5 pr-10 border border-slate-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-[#00205B]"
                    />
                    <button
                      type="button"
                      onClick={() => setShowPassword(!showPassword)}
                      className="absolute right-2.5 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-600 cursor-pointer"
                    >
                      {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                    </button>
                  </div>
                </div>
              </div>

              {/* Schema & Views */}
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">Oracle Schema Name</label>
                <input
                  type="text"
                  value={configForm.schema}
                  onChange={(e) => setConfigForm({ ...configForm, schema: e.target.value })}
                  placeholder="FCUBSLIVE"
                  className="w-full text-xs font-mono p-2.5 border border-slate-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-[#00205B]"
                />
              </div>

              <div className="space-y-2 pt-2 border-t border-slate-200">
                <span className="text-xs font-bold text-slate-700 block">Core Banking Source Mapping</span>
                <div className="grid grid-cols-1 md:grid-cols-3 gap-2">
                  <div>
                    <label className="text-[10px] text-slate-500 font-semibold block">Customer View (16 cols)</label>
                    <input
                      type="text"
                      value={configForm.customerView}
                      onChange={(e) => setConfigForm({ ...configForm, customerView: e.target.value })}
                      className="w-full text-[11px] font-mono p-2 border border-slate-300 rounded focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="text-[10px] text-slate-500 font-semibold block">Facility View (15 cols)</label>
                    <input
                      type="text"
                      value={configForm.facilityView}
                      onChange={(e) => setConfigForm({ ...configForm, facilityView: e.target.value })}
                      className="w-full text-[11px] font-mono p-2 border border-slate-300 rounded focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="text-[10px] text-slate-500 font-semibold block">Collateral View (31 cols)</label>
                    <input
                      type="text"
                      value={configForm.collateralView}
                      onChange={(e) => setConfigForm({ ...configForm, collateralView: e.target.value })}
                      className="w-full text-[11px] font-mono p-2 border border-slate-300 rounded focus:outline-none"
                    />
                  </div>
                </div>
              </div>

              {/* Diagnostic Test Feedback */}
              {testResult && (
                <div
                  className={`p-3 rounded-lg border text-xs ${testResult.status === 'AVAILABLE'
                      ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
                      : testResult.status === 'NOT_CONFIGURED'
                        ? 'bg-amber-50 border-amber-200 text-amber-800'
                        : 'bg-rose-50 border-rose-200 text-rose-800'
                    }`}
                >
                  <div className="flex items-center gap-1.5 font-bold mb-0.5">
                    {testResult.status === 'AVAILABLE' ? (
                      <CheckCircle className="w-4 h-4 text-emerald-600" />
                    ) : (
                      <XCircle className="w-4 h-4 text-rose-600" />
                    )}
                    <span>Diagnostic Result: {testResult.status}</span>
                  </div>
                  <p className="text-[11px] leading-relaxed">{testResult.message}</p>
                  {testResult.status === 'NETWORK_UNAVAILABLE' && (
                    <p className="text-[10px] mt-1.5 text-slate-600 bg-white/70 p-2 rounded border border-rose-100">
                      💡 <strong>Bank DMZ Requirement:</strong> The Oracle host (<code>10.41.30.114:1521</code>) is protected behind the bank core banking firewall.
                      Egress is authorized from server <code>172.22.10.55</code>. Connect via the bank VPN or deploy this service onto the authorized server.
                    </p>
                  )}
                </div>
              )}

              {/* Schema Validation Feedback */}
              {schemaResult && (
                <div
                  className={`p-3 rounded-lg border text-xs ${schemaResult.status === 'AVAILABLE'
                      ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
                      : 'bg-amber-50 border-amber-200 text-amber-800'
                    }`}
                >
                  <div className="flex items-center gap-1.5 font-bold mb-0.5">
                    {schemaResult.status === 'AVAILABLE' ? (
                      <CheckCircle className="w-4 h-4 text-emerald-600" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 text-amber-600" />
                    )}
                    <span>Schema Status: {schemaResult.status}</span>
                  </div>
                  <p className="text-[11px] leading-relaxed">{schemaResult.message}</p>
                </div>
              )}
            </div>

            <div className="p-4 bg-slate-50 border-t border-slate-200 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={handleTestConnection}
                  disabled={testingConnection}
                  className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
                >
                  <RefreshCw className={`w-3.5 h-3.5 ${testingConnection ? 'animate-spin' : ''}`} />
                  {testingConnection ? 'Testing...' : 'Test Connection'}
                </button>
                <button
                  type="button"
                  onClick={handleValidateSchema}
                  disabled={validatingSchema}
                  className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1 cursor-pointer"
                >
                  <ShieldCheck className={`w-3.5 h-3.5 ${validatingSchema ? 'animate-spin' : ''}`} />
                  {validatingSchema ? 'Checking...' : 'Validate Schema'}
                </button>
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setShowConfigModal(false)}
                  className="btn-secondary py-1.5 px-3 text-xs cursor-pointer"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={handleSaveConfig}
                  disabled={savingConfig}
                  className="btn-primary py-1.5 px-4 text-xs cursor-pointer"
                >
                  {savingConfig ? 'Saving...' : 'Save & Apply'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
