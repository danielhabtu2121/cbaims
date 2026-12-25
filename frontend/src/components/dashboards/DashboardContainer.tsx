import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  RefreshCw,
  Shield,
  Lock,
  WifiOff,
  LayoutGrid,
  Table2,
} from 'lucide-react';
import {
  UserSession,
  DashboardSummary,
  DashboardChartData,
  DashboardPortfolioRow,
  DashboardWorkQueueItem,
  BusinessSegment,
  Branch,
  SystemParameter,
  CollateralTaxonomy,
  LoanAccount,
  Collateral,
  InsurancePolicy,
  CimsException,
  WorkflowTask,
  OwnershipDocument,
  LoanCollateralLink,
} from '../../types';
import { cimsApi } from '../../api/cimsApi';
import { HierarchicalDashboard } from './HierarchicalDashboard';
import { PaginatedPortfolioGrid } from './components/PaginatedPortfolioGrid';

interface DashboardContainerProps {
  currentUser: UserSession;
  selectedSegment?: string;
  onSelectSegment?: (segment: string) => void;
  customers?: any[];
  facilities?: LoanAccount[];
  collaterals?: Collateral[];
  policies?: InsurancePolicy[];
  exceptions?: CimsException[];
  workflowTasks?: WorkflowTask[];
  documents?: OwnershipDocument[];
  links?: LoanCollateralLink[];
  segments?: BusinessSegment[];
  branches?: Branch[];
  taxonomies?: CollateralTaxonomy[];
  systemParameters?: SystemParameter[];
  onNavigate: (pageId: any, params?: any) => void;
  onApproveTask?: (taskId: string, comments: string) => Promise<void>;
  onRejectTask?: (taskId: string, comments: string) => Promise<void>;
  refreshVersion?: number;
}

export const DashboardContainer: React.FC<DashboardContainerProps> = ({
  currentUser,
  selectedSegment,
  onSelectSegment = () => {},
  segments = [],
  branches = [],
  taxonomies = [],
  onNavigate,
  refreshVersion = 0,
}) => {
  // Only lock initial segment for HODEPT users; District, Branch, and Processing Center users
  // must default to ALL so records across segments inside their authorized scope are never hidden.
  const roleTokens = useMemo(
    () => (currentUser.role || '').split(',').map((r) => r.trim().toUpperCase()).filter(Boolean),
    [currentUser.role]
  );
  const isHoDeptOnly = roleTokens.includes('HODEPT') && !currentUser.processingCenter;
  const activeSegment =
    selectedSegment || (isHoDeptOnly ? currentUser.segment || segments[0]?.name || 'ALL' : 'ALL');

  const [activeTab, setActiveTab] = useState<'hierarchy' | 'portfolio'>('hierarchy');
  // Filter States (§4)
  const [filterDistrict] = useState('ALL');
  const [filterBranch] = useState('ALL');
  const [filterCategory] = useState('ALL');
  const [filterStatus] = useState('ALL');
  const [filterExpiry] = useState('ALL');

  // Async Telemetry States
  const [, setSummary] = useState<DashboardSummary | null>(null);
  const [, setCharts] = useState<DashboardChartData | null>(null);
  const [, setPortfolioRows] = useState<DashboardPortfolioRow[]>([]);
  const [, setWorkQueue] = useState<DashboardWorkQueueItem[]>([]);

  // Request State (§27 Empty vs Error Handling)
  const [, setIsLoading] = useState(false);
  const [errorStatus, setErrorStatus] = useState<string | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const fetchDashboardData = useCallback(async (force = false) => {
    if (force) {
      cimsApi.invalidateState();
    }
    if (activeTab === 'hierarchy' && !force) {
      setIsLoading(false);
      return;
    }

    setIsLoading(true);
    setErrorStatus(null);
    setErrorMessage(null);

    const queryParams = {
      userId: currentUser.userId || currentUser.username,
      segment: activeSegment,
      district: filterDistrict,
      branch: filterBranch,
      category: filterCategory,
      status: filterStatus,
      expiry: filterExpiry,
    };

    try {
      const [sumRes, chartRes, portRes, wqRes] = await Promise.all([
        cimsApi.getDashboardSummary(queryParams),
        cimsApi.getDashboardCharts(queryParams),
        cimsApi.getDashboardPortfolio(queryParams),
        cimsApi.getDashboardWorkQueue({
          userId: queryParams.userId,
          segment: queryParams.segment,
          district: queryParams.district,
          branch: queryParams.branch,
        }),
      ]);

      setSummary(sumRes);
      setCharts(chartRes);
      setPortfolioRows(portRes || []);
      setWorkQueue(wqRes || []);
    } catch (err: any) {
      console.error('Failed to load dashboard data:', err);
      const msg = err?.message || 'Unable to load dashboard data.';
      if (msg.includes('403') || msg.toLowerCase().includes('authorized') || msg.toLowerCase().includes('permission')) {
        setErrorStatus('UNAUTHORIZED');
        setErrorMessage('You are not authorized to view the requested dashboard scope.');
      } else if (msg.includes('Failed to fetch') || msg.includes('NetworkError')) {
        setErrorStatus('BACKEND_UNAVAILABLE');
        setErrorMessage('The service is temporarily unreachable. Please try again in a moment.');
      } else {
        setErrorStatus('API_ERROR');
        setErrorMessage(msg);
      }
    } finally {
      setIsLoading(false);
    }
  }, [
    activeTab,
    currentUser.userId,
    currentUser.username,
    activeSegment,
    filterDistrict,
    filterBranch,
    filterCategory,
    filterStatus,
    filterExpiry,
  ]);

  useEffect(() => {
    if (activeTab !== 'hierarchy') {
      fetchDashboardData(refreshVersion > 0);
    }
  }, [fetchDashboardData, activeTab, refreshVersion]);

  // Render Error State (§27)
  if (errorStatus) {
    return (
      <div className="p-6 max-w-[1480px] mx-auto">
        <div className="bg-rose-50 border border-rose-200 rounded-2xl p-6 flex items-start gap-4 text-rose-900 shadow-xs">
          <div className="p-2.5 bg-rose-100 rounded-xl shrink-0">
            {errorStatus === 'UNAUTHORIZED' ? (
              <Lock className="w-6 h-6 text-rose-600" />
            ) : (
              <WifiOff className="w-6 h-6 text-rose-600" />
            )}
          </div>
          <div className="flex-1 min-w-0">
            <h3 className="text-base font-extrabold">
              {errorStatus === 'UNAUTHORIZED'
                ? 'Access Denied by Security Policy'
                : errorStatus === 'BACKEND_UNAVAILABLE'
                ? 'Service Temporarily Unavailable'
                : 'Dashboard Data Load Error'}
            </h3>
            <p className="text-xs sm:text-sm mt-1 mb-4 text-rose-800/90">{errorMessage}</p>
            <button
              onClick={() => fetchDashboardData(true)}
              className="inline-flex items-center gap-2 bg-rose-600 hover:bg-rose-700 text-white text-xs font-bold px-4 py-2 rounded-lg transition-colors shadow-xs"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Retry Request</span>
            </button>
          </div>
        </div>
      </div>
    );
  }

  const userInitials = (currentUser.name || currentUser.username || 'U')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() || '')
    .join('');

  return (
    <div className="px-4 sm:px-6 py-5 max-w-[1480px] mx-auto space-y-5">
      {/* Modern Top Navigation Bar */}
      <div className="flex items-center justify-between flex-wrap gap-3 bg-white border border-slate-200/80 rounded-2xl px-4 py-2.5 shadow-[0_1px_3px_rgba(15,23,42,0.04)]">
        <div className="flex items-center gap-1.5 bg-slate-100/90 p-1 rounded-xl border border-slate-200/70">
          <button
            onClick={() => setActiveTab('hierarchy')}
            className={`inline-flex items-center gap-2 px-4 py-2 text-xs font-bold rounded-lg transition-all select-none cursor-pointer ${
              activeTab === 'hierarchy'
                ? 'bg-[#00205B] text-white shadow-sm'
                : 'text-slate-600 hover:text-[#00205B] hover:bg-white/80'
            }`}
          >
            <LayoutGrid className="w-3.5 h-3.5" />
            <span>Management Dashboard</span>
          </button>
          <button
            onClick={() => setActiveTab('portfolio')}
            className={`inline-flex items-center gap-2 px-4 py-2 text-xs font-bold rounded-lg transition-all select-none cursor-pointer ${
              activeTab === 'portfolio'
                ? 'bg-[#00205B] text-white shadow-sm'
                : 'text-slate-600 hover:text-[#00205B] hover:bg-white/80'
            }`}
          >
            <Table2 className="w-3.5 h-3.5" />
            <span>Universal Portfolio Table</span>
          </button>
        </div>

        <div className="flex items-center gap-2.5 text-xs">
          <div className="w-7 h-7 rounded-full bg-[#00205B]/10 text-[#00205B] font-extrabold flex items-center justify-center text-[11px] shrink-0">
            {userInitials || 'U'}
          </div>
          <div className="leading-tight">
            <div className="flex items-center gap-1.5">
              <span className="font-bold text-slate-900">{currentUser.name}</span>
              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-bold bg-amber-50 text-[#B4690E] border border-amber-200/80">
                <Shield className="w-2.5 h-2.5" />
                {currentUser.roleName || currentUser.role}
              </span>
            </div>
            <div className="text-[11px] text-slate-500">
              {currentUser.processingCenter
                ? `Unit: ${currentUser.processingCenter.replace(/_/g, ' ')}`
                : currentUser.district && currentUser.district !== 'Head Office'
                ? `District: ${currentUser.district}`
                : currentUser.branch || 'Head Office'}
            </div>
          </div>
        </div>
      </div>

      {activeTab === 'hierarchy' && (
        <HierarchicalDashboard
          currentUser={currentUser}
          selectedSegment={activeSegment}
          onSelectSegment={onSelectSegment}
          segments={segments}
          branches={branches}
          taxonomies={taxonomies}
          onNavigate={onNavigate}
          onRefreshTelemetry={fetchDashboardData}
          refreshVersion={refreshVersion}
        />
      )}

      {activeTab === 'portfolio' && (
        <div className="space-y-4">
          <PaginatedPortfolioGrid
            userId={currentUser.userId || currentUser.username}
            segment={activeSegment && activeSegment !== 'ALL' ? activeSegment : undefined}
            district={filterDistrict && filterDistrict !== 'ALL' ? filterDistrict : undefined}
            branch={filterBranch && filterBranch !== 'ALL' ? filterBranch : undefined}
            initialStatus={filterStatus}
            taxonomies={taxonomies}
            refreshVersion={refreshVersion}
            onDrillToCollateral={(id) => onNavigate('collateral-detail', { id })}
            onDrillToCustomer={(cif) => onNavigate('customer-360', { cif })}
          />
        </div>
      )}
    </div>
  );
};
