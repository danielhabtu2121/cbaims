import { showNotice, confirmAction } from '../../utils/feedback';
import { formatEtbNumber } from '../../utils/format.ts';
import { toUserFriendlyError } from '../../utils/errorUtils';
import { formatRoleLabel, formatEntityTypeLabel } from '../../utils/formatters';
import { inferFieldProfile, supportsTitleDeedOrLhcProfile, supportsUnderConstructionProfile, supportsPhysicalLocationProfile } from '../../utils/collateralFieldProfiles';
import React, { useState, useEffect, useMemo } from 'react';
import {
  CheckSquare,
  Clock,
  CheckCircle,
  XCircle,
  RotateCcw,
  UserCheck,
  Eye,
  AlertCircle,
  FileText,
  AlertTriangle,
  ShieldAlert,
  Paperclip,
  Search,
  Filter,
  RefreshCw,
  Shield,
  ShieldCheck,
  FileCheck,
  Calendar,
  Building,
  DollarSign,
  Layers,
  CheckCircle2,
  History,
  ChevronDown,
  Info,
  ArrowRight,
  ExternalLink,
  X,
  FileSpreadsheet,
  Edit,
  Download,
  Trash2,
} from 'lucide-react';
import {
  WorkflowTask,
  ApprovalHistory,
  Delegation,
  UserSession,
  Customer,
  LoanAccount,
  Collateral,
  InsurancePolicy,
  OwnershipDocument,
  LoanCollateralLink,
  CollateralFacilityLinkDto,
  CimsException,
  Branch,
  ApprovedInsurer,
} from '../../types';
import { StatusChip } from '../layout/StatusChip';
import { DocumentPreviewModal } from '../documents/DocumentPreviewModal';
import { authenticatedFetch, cimsApi } from '../../api/cimsApi';
import { isReadOnlyUser } from '../../auth/session';

export type WorkflowApprovalTab =
  | 'pending'
  | 'my-submissions'
  | 'delegations'
  | 'drafts'
  | 'assigned'
  | 'approved'
  | 'returned'
  | 'rejected'
  | 'exceptions';

interface MakerCheckerInboxProps {
  tasks: WorkflowTask[];
  mySubmissionTasks?: WorkflowTask[];
  draftCollaterals?: Collateral[];
  draftPolicies?: InsurancePolicy[];
  draftLinks?: CollateralFacilityLinkDto[];
  delegations: Delegation[];
  allUsers: UserSession[];
  currentUser: UserSession;
  customers?: Customer[];
  facilities?: LoanAccount[];
  collaterals?: Collateral[];
  policies?: InsurancePolicy[];
  documents?: OwnershipDocument[];
  links?: LoanCollateralLink[];
  exceptions?: CimsException[];
  branches?: Branch[];
  insurers?: ApprovedInsurer[];
  initialTab?: WorkflowApprovalTab;
  navigationTrigger?: number;
  onApproveTask: (taskId: string, comments: string) => Promise<void>;
  onRejectTask: (taskId: string, comments: string) => Promise<void>;
  onReturnTask: (taskId: string, correctionNote: string) => Promise<void>;
  onResubmitTask: (taskId: string) => Promise<void>;
  onBulkApprove: (taskIds: string[], comments: string) => Promise<void>;
  onCreateDelegation: (delegation: Partial<Delegation>) => Promise<void>;
  onRevokeDelegation: (id: string) => Promise<void>;
  onEditCollateralDraft?: (collateral: Collateral) => void;
  onEditPolicyDraft?: (policy: InsurancePolicy) => void;
  onEditLinkDraft?: (link: CollateralFacilityLinkDto) => void;
  onReload?: () => Promise<void>;
}

// 4-Part Validation Result Model (§Requirement 5)
interface UnderstandableValidation {
  title: string;
  category: 'Coverage' | 'Tenor' | 'Governance' | 'Documentation' | 'Exposure' | 'Allocation' | 'Third-Party';
  checked: string;
  found: string;
  result: 'PASSED' | 'WARNING' | 'FAILED' | 'NOT_EVALUATED';
  nextStep: string;
}

export const MakerCheckerInbox: React.FC<MakerCheckerInboxProps> = ({
  tasks,
  mySubmissionTasks = [],
  draftCollaterals = [],
  draftPolicies = [],
  draftLinks = [],
  delegations,
  allUsers,
  currentUser,
  customers = [],
  facilities = [],
  collaterals = [],
  policies = [],
  documents = [],
  links = [],
  exceptions = [],
  branches = [],
  insurers = [],
  initialTab,
  navigationTrigger,
  onApproveTask,
  onRejectTask,
  onReturnTask,
  onResubmitTask,
  onBulkApprove,
  onCreateDelegation,
  onRevokeDelegation,
  onEditCollateralDraft,
  onEditPolicyDraft,
  onEditLinkDraft,
  onReload,
}) => {
  // Navigation Tabs
  const [activeTab, setActiveTab] = useState<WorkflowApprovalTab>(initialTab || 'pending');

  // Selected Task & Detail View
  const [selectedTask, setSelectedTask] = useState<WorkflowTask | null>(null);
  const [showDetailScreen, setShowDetailScreen] = useState(false);

  useEffect(() => {
    if (initialTab) setActiveTab(initialTab);
    if (navigationTrigger) {
      setShowDetailScreen(false);
    }
  }, [initialTab, navigationTrigger]);

  // Search & Filter State
  const [searchQuery, setSearchQuery] = useState('');
  const [typeFilter, setTypeFilter] = useState('ALL');
  const [statusFilter, setStatusFilter] = useState('Pending');
  const [priorityFilter, setPriorityFilter] = useState('ALL');
  const [branchFilter, setBranchFilter] = useState('ALL');
  const [slaFilter, setSlaFilter] = useState('ALL');

  // Multi-selection for bulk action
  const [selectedTaskIds, setSelectedTaskIds] = useState<string[]>([]);
  const [showBulkModal, setShowBulkModal] = useState(false);
  const [bulkRemarks, setBulkRemarks] = useState('');
  const [bulkError, setBulkError] = useState<string | null>(null);

  // Checker Decision & Comments
  const [checkerRemarks, setCheckerRemarks] = useState('');
  const [decisionError, setDecisionError] = useState<string | null>(null);
  const [actionLoading, setActionLoading] = useState(false);
  const [confirmationAction, setConfirmationAction] = useState<'Approve' | 'Reject' | 'Return' | null>(null);
  const [persistedOutcome, setPersistedOutcome] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  // Approval History for Selected Task
  const [taskHistory, setTaskHistory] = useState<ApprovalHistory[]>([]);
  const [historyLoading, setHistoryLoading] = useState(false);

  // Document Preview Modal State
  const [previewDoc, setPreviewDoc] = useState<OwnershipDocument | null>(null);

  // Returned Collateral Release Edit & Resubmit Modal State (#6C)
  const [editingReleaseTask, setEditingReleaseTask] = useState<WorkflowTask | null>(null);
  const [editingReleaseId, setEditingReleaseId] = useState<string>('');
  const [editingReleaseReason, setEditingReleaseReason] = useState<string>('');
  const [editingReleaseDmsRef, setEditingReleaseDmsRef] = useState<string>('');
  const [submittingReleaseResubmit, setSubmittingReleaseResubmit] = useState<boolean>(false);

  // Delegation Modal
  const [showDelegateModal, setShowDelegateModal] = useState(false);
  const [eligibleDelegates, setEligibleDelegates] = useState<Array<{
    id?: string;
    userId: string;
    username: string;
    name: string;
    role: string;
    branch?: string;
    district?: string;
  }>>([]);
  const [eligibleDelegatesLoading, setEligibleDelegatesLoading] = useState(false);
  const [delegateUserId, setDelegateUserId] = useState(allUsers[0]?.userId || '');
  const [delegationStart, setDelegationStart] = useState(new Date().toISOString().substring(0, 10));
  const [delegationEnd, setDelegationEnd] = useState(
    new Date(Date.now() + 7 * 86400000).toISOString().substring(0, 10)
  );
  const [delegationReason, setDelegationReason] = useState('Annual leave delegation');
  const [delegationError, setDelegationError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setEligibleDelegatesLoading(true);
    cimsApi
      .getEligibleDelegates()
      .then((list) => {
        if (cancelled) return;
        setEligibleDelegates(list || []);
        if (list && list.length > 0) {
          setDelegateUserId((prev) =>
            prev && list.some((u) => u.userId === prev) ? prev : list[0].userId
          );
        } else {
          setDelegateUserId('');
        }
      })
      .catch(() => {
        if (!cancelled) setEligibleDelegates([]);
      })
      .finally(() => {
        if (!cancelled) setEligibleDelegatesLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [currentUser?.userId, showDelegateModal]);

  // Load Task History when selected task changes
  useEffect(() => {
    if (selectedTask?.id) {
      setHistoryLoading(true);
      cimsApi
        .getTaskHistory(selectedTask.id)
        .then((hist) => setTaskHistory(hist || []))
        .catch(() => setTaskHistory([]))
        .finally(() => setHistoryLoading(false));
    } else {
      setTaskHistory([]);
    }
  }, [selectedTask?.id]);

  const isDelegationDateActive = (d: Delegation) => {
    if (!d || d.status !== 'Active') return false;
    const todayIso = new Date().toISOString().substring(0, 10);
    if (d.startDate && d.startDate.substring(0, 10) > todayIso) return false;
    if (d.endDate && d.endDate.substring(0, 10) < todayIso) return false;
    return true;
  };

  // Active delegation banner
  const activeDelegation = delegations.find(
    (d) =>
      isDelegationDateActive(d) &&
      (isCurrentUserActor(d.delegatorId) || isCurrentUserActor(d.delegateId))
  );

  // Helper: Calculate Waiting Time and SLA Status
  const getWaitingTimeInfo = (submittedAt?: string) => {
    if (!submittedAt) return { text: 'N/A', hours: 0, isOverdue: false, badgeClass: 'bg-slate-100 text-slate-700 border-slate-300' };
    const date = new Date(submittedAt);
    if (isNaN(date.getTime())) return { text: 'N/A', hours: 0, isOverdue: false, badgeClass: 'bg-slate-100 text-slate-700 border-slate-300' };
    const now = Date.now();
    const diffMs = Math.max(0, now - date.getTime());
    const totalMinutes = Math.floor(diffMs / 60000);
    const hours = totalMinutes / 60;
    const days = Math.floor(hours / 24);
    const remHours = Math.floor(hours % 24);
    const remMins = totalMinutes % 60;

    let text = '';
    if (days > 0) {
      text = `${days}d ${remHours}h`;
    } else if (remHours > 0) {
      text = `${remHours}h ${remMins}m`;
    } else {
      text = `${remMins}m`;
    }

    if (hours > 24) {
      return { text, hours, isOverdue: true, badgeClass: 'bg-rose-100 text-rose-800 border-rose-300 font-semibold' };
    }
    if (hours >= 4) {
      return { text, hours, isOverdue: false, badgeClass: 'bg-amber-100 text-amber-800 border-amber-300 font-medium' };
    }
    return { text, hours, isOverdue: false, badgeClass: 'bg-emerald-100 text-emerald-800 border-emerald-300' };
  };

  // Helper: Friendly Action Type Label
  const formatActionType = (actionType?: string) => {
    if (!actionType) return 'Standard Review';
    switch (actionType) {
      case 'APPROVE_EXCEPTION':
        return 'Exception Override';
      case 'POLICY_RENEWAL':
      case 'RENEW_POLICY':
        return 'Policy Renewal';
      case 'NEW_POLICY':
      case 'REGISTER_POLICY':
      case 'POLICY_REGISTRATION':
        return 'Policy Registration';
      case 'AMEND_POLICY':
      case 'POLICY_AMENDMENT':
        return 'Policy Amendment';
      case 'ENDORSE_POLICY':
      case 'POLICY_ENDORSEMENT':
        return 'Policy Endorsement';
      case 'REPLACE_POLICY':
      case 'POLICY_REPLACEMENT':
        return 'Policy Replacement';
      case 'CANCEL_POLICY':
      case 'POLICY_CANCELLATION':
        return 'Policy Cancellation';
      case 'CLOSE_POLICY':
      case 'POLICY_CLOSURE':
        return 'Policy Closure';
      case 'REOPEN_POLICY':
      case 'POLICY_REOPEN':
        return 'Policy Reopening';
      case 'COLLATERAL_REGISTRATION':
      case 'REGISTER_COLLATERAL':
      case 'REGISTRATION':
        return 'Collateral Registration';
      case 'COLLATERAL_AMENDMENT':
      case 'AMEND_COLLATERAL':
        return 'Collateral Amendment';
      case 'COLLATERAL_ENRICHMENT':
        return 'CBS Collateral Enrichment';
      case 'COLLATERAL_LINK':
      case 'LINK_COLLATERAL':
      case 'LINK_CREATION':
        return 'Collateral-to-Loan Link';
      case 'LINK_UPDATE':
        return 'Facility Link Update';
      case 'LINK_RELEASE':
      case 'RELEASE_COLLATERAL':
      case 'COLLATERAL_RELEASE':
        return 'Collateral Release';
      default:
        return actionType.replace(/_/g, ' ');
    }
  };

  // Helper: Resolve Comprehensive Context for a Task
  const resolveTaskContext = (task: WorkflowTask) => {
    let payload: any = {};
    if (task.payloadDiffJson) {
      try {
        payload = JSON.parse(task.payloadDiffJson);
      } catch {
        payload = {};
      }
    }

    const allLinksPool: Array<LoanCollateralLink | CollateralFacilityLinkDto> = [...links, ...draftLinks];
    const allCollateralsPool: Collateral[] = [...collaterals, ...draftCollaterals];
    const allPoliciesPool: InsurancePolicy[] = [...policies, ...draftPolicies];

    // Match Exception if entity is exception
    const exception: CimsException | undefined = exceptions.find(
      (e) =>
        e.id === task.entityId ||
        e.id === payload.exceptionId ||
        e.id === payload.id
    );

    // Match Link if entity is link or exception belongs to a link
    let activeLink: (LoanCollateralLink | CollateralFacilityLinkDto) | undefined = allLinksPool.find(
      (l) =>
        l.id === task.entityId ||
        l.id === payload.linkId ||
        l.id === payload.id ||
        (exception && exception.entityType === 'LoanCollateralLink' && l.id === exception.entityId)
    );
    if (!activeLink && (payload.collateralId || exception?.collateralId) && (payload.loanAccountId || exception?.facilityId)) {
      const cid = payload.collateralId || exception?.collateralId;
      const fid = payload.loanAccountId || exception?.facilityId;
      activeLink = allLinksPool.find(
        (l) =>
          l.collateralId === cid &&
          (l.loanAccountId === fid || (l as any).facilityId === fid)
      );
    }

    // Match Collateral
    let collateral: Collateral | undefined = allCollateralsPool.find(
      (c) =>
        c.id === task.entityId ||
        c.id === payload.collateralId ||
        (payload.collateralCode && c.code === payload.collateralCode) ||
        c.id === payload.id ||
        c.code === task.entityId ||
        c.registrationNumber === task.entityId ||
        (activeLink && (c.id === activeLink.collateralId || c.code === activeLink.collateralId)) ||
        (exception && (exception.collateralId === c.id || exception.collateralId === c.code ||
          ((exception.entityType === 'Collateral' || (exception as any).entityType === 'Collateral Asset') &&
            (c.id === exception.entityId || c.code === exception.entityId))))
    );

    // Match Policy
    let policy: InsurancePolicy | undefined = allPoliciesPool.find(
      (p) =>
        p.id === task.entityId ||
        p.policyNumber === task.entityId ||
        p.id === payload.policyId ||
        p.policyNumber === payload.policyNumber ||
        (exception && (exception.entityType === 'Insurance Policy' || exception.entityType === 'Policy') &&
          (p.id === exception.entityId || p.policyNumber === exception.entityId))
    );

    // If collateral wasn't matched directly, check if policy points to one
    if (!collateral && policy?.collateralId) {
      collateral = allCollateralsPool.find((c) => c.id === policy?.collateralId || c.code === policy?.collateralId);
    }
    // If policy wasn't matched directly, check if collateral has one
    if (!policy && collateral) {
      policy = allPoliciesPool.find((p) => p.collateralId === collateral?.id || p.collateralId === collateral?.code);
    }

    // Match Preceding Policy for Renewals and Replacements
    let previousPolicy: InsurancePolicy | undefined = undefined;
    if (policy?.renewedFromPolicyId) {
      previousPolicy = allPoliciesPool.find((p) => p.id === policy?.renewedFromPolicyId || p.policyNumber === policy?.renewedFromPolicyId);
    } else if (policy?.replacesPolicyId) {
      previousPolicy = allPoliciesPool.find((p) => p.id === policy?.replacesPolicyId || p.policyNumber === policy?.replacesPolicyId);
    } else if (payload.renewedFromPolicyId) {
      previousPolicy = allPoliciesPool.find((p) => p.id === payload.renewedFromPolicyId || p.policyNumber === payload.renewedFromPolicyId);
    } else if (payload.replacesPolicyId) {
      previousPolicy = allPoliciesPool.find((p) => p.id === payload.replacesPolicyId || p.policyNumber === payload.replacesPolicyId);
    }

    // Match Customer (checking borrower / link / exception / payload CIF as well)
    let customer: Customer | undefined = customers.find(
      (c) =>
        c.id === task.entityId ||
        c.cif === task.entityId ||
        c.id === payload.customerId ||
        c.id === payload.borrowerCustomerId ||
        (payload.customerCif && c.cif === payload.customerCif) ||
        (payload.borrowerCif && c.cif === payload.borrowerCif) ||
        c.cif === payload.customerId ||
        c.id === activeLink?.customerId ||
        c.id === (activeLink as any)?.borrowerCustomerId ||
        ((activeLink as any)?.customerCif && c.cif === (activeLink as any)?.customerCif) ||
        c.id === exception?.customerId ||
        (exception?.customerCif && c.cif === exception?.customerCif) ||
        c.id === collateral?.customerId ||
        c.cif === collateral?.customerId ||
        c.id === policy?.customerId ||
        c.cif === policy?.customerId
    );

    // Match Facility / Linked Loans (strictly scoped to task links/allocations; never infer customer facilities for collateral/policy tasks)
    const isCustomerTask = /^customer$/i.test((task.entityType || '').trim());
    const payloadAllocations: any[] = Array.isArray(payload.allocations) ? payload.allocations : [];
    const taskFacilities: LoanAccount[] = facilities.filter((f) => {
      if (
        f.id === task.entityId ||
        f.id === payload.facilityId ||
        f.id === payload.loanAccountId ||
        f.loanReference === task.entityId ||
        f.lineCode === task.entityId ||
        (exception && (f.id === exception.facilityId || f.loanReference === (exception as any).loanReference))
      )
        return true;
      if (
        payloadAllocations.some(
          (a) =>
            a &&
            (f.id === a.facilityId ||
              f.id === a.loanAccountId ||
              f.lineCode === a.facilityId ||
              f.lineCode === a.loanAccountId)
        )
      )
        return true;
      if (activeLink && (f.id === activeLink.loanAccountId || (activeLink as any).facilityId === f.id || f.lineCode === activeLink.loanAccountId))
        return true;
      if (collateral) {
        const hasLink = allLinksPool.some((l) => {
          const st = (l.relationshipStatus || l.status || '').trim();
          if (['Released', 'Closed', 'Cancelled', 'Rejected', 'Ended', 'Terminated'].includes(st) || l.authStat === 'R') {
            return false;
          }
          return (
            (l.collateralId === collateral?.id || l.collateralId === collateral?.code) &&
            (l.loanAccountId === f.id || (l as any).facilityId === f.id || l.loanAccountId === f.lineCode)
          );
        });
        if (hasLink) return true;
      }
      if (isCustomerTask && customer && (f.customerId === customer.id || f.customerId === customer.cif)) return true;
      return false;
    });

    // If customer wasn't matched directly, inherit from linked facility
    if (!customer && taskFacilities.length > 0) {
      customer = customers.find((c) => c.id === taskFacilities[0].customerId || c.cif === taskFacilities[0].customerId);
    }

    // Match Existing Links (scoped strictly to the target collateral/link, never unrelated customer collaterals)
    const isCollateralTask = Boolean(collateral) || /collateral/i.test(task.entityType || '');
    const relevantLinks = allLinksPool.filter((l) => {
      if (activeLink && l.id === activeLink.id) return true;
      if (collateral) {
        return l.collateralId === collateral.id || l.collateralId === collateral.code;
      }
      if (isCollateralTask) {
        return l.collateralId === task.entityId;
      }
      return isCustomerTask && Boolean(customer && (l.customerId === customer.id || (l as any).borrowerCif === customer.cif));
    });

    // Match Documents (covering collateralId, entityId, link consentDocumentRef, exception docs, and deduplicated)
    const docMap = new Map<string, OwnershipDocument>();
    documents.forEach((d) => {
      if (!d?.id) return;
      const matches =
        d.entityId === task.entityId ||
        d.collateralId === task.entityId ||
        (collateral && (d.entityId === collateral.id || d.entityId === collateral.code || d.collateralId === collateral.id || d.collateralId === collateral.code)) ||
        (policy && (d.entityId === policy.id || d.entityId === policy.policyNumber)) ||
        (customer && (d.entityId === customer.id || d.entityId === customer.cif)) ||
        (activeLink && (d.entityId === activeLink.id || d.entityId === activeLink.collateralId || d.collateralId === activeLink.collateralId || ((activeLink as any).consentDocumentRef && d.id === (activeLink as any).consentDocumentRef))) ||
        (exception && (d.entityId === exception.id || d.entityId === exception.entityId || (exception.collateralId && (d.collateralId === exception.collateralId || d.entityId === exception.collateralId)) || ((exception as any).policyId && d.entityId === (exception as any).policyId) || (exception.evidenceDocument && d.name?.includes(exception.evidenceDocument)))) ||
        (payload.collateralId && (d.collateralId === payload.collateralId || d.entityId === payload.collateralId)) ||
        (payload.policyId && d.entityId === payload.policyId) ||
        (payload.consentDocumentRef && d.id === payload.consentDocumentRef) ||
        (payload.documentId && d.id === payload.documentId) ||
        (payload.documentIds && Array.isArray(payload.documentIds) && payload.documentIds.includes(d.id)) ||
        (payload.evidenceDocument && (d.name?.includes(payload.evidenceDocument) || d.type?.includes(payload.evidenceDocument)));
      if (matches) docMap.set(d.id, d);
    });
    const relevantDocs = Array.from(docMap.values());

    // Submitting Branch
    const makerUser = allUsers.find((u) => u.userId === task.makerId || u.username === task.makerId);
    const branchName =
      makerUser?.branch ||
      customer?.branch ||
      collateral?.branch ||
      branches.find((b) => b.code === customer?.branch || b.name === customer?.branch)?.name ||
      'Main Corporate Branch';

    return {
      payload,
      customer,
      collateral,
      policy,
      previousPolicy,
      exception,
      activeLink,
      taskFacilities,
      relevantLinks,
      relevantDocs,
      makerUser,
      branchName,
    };
  };

  // Helper: check if task was created by the current user (Four-Eyes Principle)
  const normalizeIdentity = (val?: string | null): string =>
    (val || '')
      .trim()
      .toLowerCase()
      .replace(/_user$/, '')
      .replace(/^usr[-_ ]?/, '')
      .replace(/-/g, '');

  const isMakerSelfTask = (taskOrMakerId?: WorkflowTask | string | null): boolean => {
    if (!taskOrMakerId || !currentUser) return false;
    const maker = normalizeIdentity(typeof taskOrMakerId === 'string' ? taskOrMakerId : taskOrMakerId.makerId);
    const uname = normalizeIdentity(currentUser.username);
    const uid = normalizeIdentity(currentUser.userId);
    return Boolean(maker && ((uname !== '' && maker === uname) || (uid !== '' && maker === uid)));
  };

  // Helper: Evaluate Understandable 4-Part Validations (§Requirement 5)
  const evaluateUnderstandableValidations = (task: WorkflowTask): UnderstandableValidation[] => {
    const ctx = resolveTaskContext(task);
    const checks: UnderstandableValidation[] = [];

    // 1. Maker-Checker Segregation of Duties (Four-Eyes Principle)
    const isMakerSelf = isMakerSelfTask(task);

    checks.push({
      title: 'Maker-Checker Segregation of Duties',
      category: 'Governance',
      checked: 'Maker cannot approve their own submission.',
      found: `Maker ID: ${task.makerId || 'Unknown'} | Current Reviewer: ${currentUser.username} (${currentUser.role}).`,
      result: isMakerSelf ? 'FAILED' : 'PASSED',
      nextStep: isMakerSelf
        ? 'Hard-Stop: Self-approval is strictly prohibited by regulatory dual-control guidelines. Another independent checker must authorize this request.'
        : 'Requirement satisfied. Independent checker verification permitted to proceed.',
    });

    // 2. Insurance Sum Insured vs Collateral Value / Exposure Check (only for insurance policy workflows)
    const isPolicyWorkflow =
      /policy|insurance/i.test(task.entityType || '') ||
      /policy/i.test(task.actionType || '');
    const sumInsured = Number(ctx.policy?.insuredAmount || (ctx.policy as any)?.sumInsured || ctx.payload?.sumInsured || ctx.payload?.insuredAmount || 0);
    const collateralValue = Number(ctx.collateral?.valuationAmount || (ctx.collateral as any)?.marketValue || ctx.payload?.marketValue || ctx.payload?.collateralValue || 0);
    const outstandingExposure = ctx.taskFacilities.reduce((acc, f) => acc + Number(f.outstandingBalance || 0), 0);

    if (isPolicyWorkflow && (sumInsured > 0 || collateralValue > 0)) {
      const benchmarkValue = collateralValue > 0 ? collateralValue : outstandingExposure;
      const shortfallOrSurplus = sumInsured - benchmarkValue;
      const coverageRatio = benchmarkValue > 0 ? Math.round((sumInsured / benchmarkValue) * 100) : 100;

      const approvedStatuses = new Set(['approved', 'resolved', 'authorized', 'completed', 'cleared']);
      const isUnderinsuredExceptionToken = (e: any) =>
        /under[-_\s]?insur|coverage|adequacy|shortfall|deficit|sum[-_\s]?insured/i.test(
          `${e?.exceptionType || ''} ${e?.failedRequirement || ''} ${e?.description || ''}`
        );
      const matchesPolicyOrCollateralException = (e: any) => {
        if (!e) return false;
        const pid = ctx.policy?.id || (task.entityType?.toLowerCase().includes('policy') ? task.entityId : undefined);
        const pnum = ctx.policy?.policyNumber;
        const cid = ctx.collateral?.id || ctx.policy?.collateralId;
        const ccode = ctx.collateral?.code;
        return Boolean(
          (pid && ((e as any).policyId === pid || e.entityId === pid)) ||
          (pnum && ((e as any).policyId === pnum || e.entityId === pnum)) ||
          (cid && (e.collateralId === cid || (e.entityType === 'Collateral' && e.entityId === cid))) ||
          (ccode && (e.collateralId === ccode || (e.entityType === 'Collateral' && e.entityId === ccode)))
        );
      };
      const hasApprovedUnderinsuredOverride =
        (ctx.exception && approvedStatuses.has(String(ctx.exception.status || '').trim().toLowerCase()) && isUnderinsuredExceptionToken(ctx.exception)) ||
        exceptions.some(
          (e) =>
            approvedStatuses.has(String(e.status || '').trim().toLowerCase()) &&
            isUnderinsuredExceptionToken(e) &&
            matchesPolicyOrCollateralException(e)
        );
      const hasPendingUnderinsuredOverride =
        !hasApprovedUnderinsuredOverride &&
        exceptions.some(
          (e) =>
            /pending/i.test(String(e.status || '')) &&
            isUnderinsuredExceptionToken(e) &&
            matchesPolicyOrCollateralException(e)
        );

      if (shortfallOrSurplus < 0) {
        checks.push({
          title: 'Insurance Coverage Sufficiency Check',
          category: 'Coverage',
          checked: 'Policy Sum Insured evaluated against the collateral valuation / outstanding credit requirement.',
          found: `Sum Insured: ETB ${formatEtbNumber(sumInsured)} vs Benchmark Requirement: ETB ${formatEtbNumber(benchmarkValue)}. Shortfall: ETB ${formatEtbNumber(Math.abs(shortfallOrSurplus))} (Coverage: ${coverageRatio}%).`,
          result: hasApprovedUnderinsuredOverride ? 'PASSED' : hasPendingUnderinsuredOverride || coverageRatio >= 80 ? 'WARNING' : 'FAILED',
          nextStep: hasApprovedUnderinsuredOverride
            ? 'Authorized under-insurance exception approved — management override permits policy authorization to proceed.'
            : hasPendingUnderinsuredOverride
              ? 'An under-insurance exception request is linked to this policy and must be approved first before normal policy authorization.'
              : coverageRatio < 80
                ? 'Hard-Stop: Severe collateral under-insurance detected (<80%). Return to maker to obtain an insurance endorsement increasing the sum insured, or attach a Board/Credit Committee approved exception memo.'
                : 'Warning: Policy coverage is below 100% of collateral value. Review risk acceptance rationale or confirm if approved second-loss co-insurance is in place before approving.',
        });
      } else {
        checks.push({
          title: 'Insurance Coverage Sufficiency Check',
          category: 'Coverage',
          checked: 'Policy Sum Insured evaluated against collateral market value requirement.',
          found: `Sum Insured: ETB ${formatEtbNumber(sumInsured)} vs Collateral Value: ETB ${formatEtbNumber(benchmarkValue)}. Surplus: +ETB ${formatEtbNumber(shortfallOrSurplus)} (Coverage: ${coverageRatio}%).`,
          result: 'PASSED',
          nextStep: 'Adequate coverage verified. Meets prudential collateral security guidelines.',
        });
      }
    }

    // 3. Policy Tenor & Expiry Validity Check (Skip expired hard-stop for Cancellation/Closure/Overdue Case Resolution)
    const isTerminationOrResolution =
      task.actionType?.includes('CANCEL') ||
      task.actionType?.includes('CLOSE') ||
      task.actionType?.includes('CASE_RESOLUTION');
    const expiryDateStr =
      (task.actionType?.includes('AMEND') ? ctx.payload?.proposedAmendment?.expiryDate : undefined) ||
      ctx.payload?.newExpiry ||
      ctx.payload?.newExpiryDate ||
      ctx.payload?.expiryDate ||
      ctx.policy?.expiryDate;
    if (expiryDateStr && !isTerminationOrResolution) {
      const expiry = new Date(expiryDateStr);
      const now = new Date();
      const daysUntilExpiry = Math.ceil((expiry.getTime() - now.getTime()) / (1000 * 3600 * 24));

      if (daysUntilExpiry <= 0) {
        checks.push({
          title: 'Policy Validity & Expiry Timeline',
          category: 'Tenor',
          checked: 'Insurance policy effective validity period and expiration horizon.',
          found: `Policy expiration date is ${expiryDateStr} (${Math.abs(daysUntilExpiry)} days past expiration).`,
          result: 'FAILED',
          nextStep: 'Hard-Stop: The submitted policy has already expired. Return to maker to attach current valid renewal schedule and premium receipt.',
        });
      } else if (daysUntilExpiry < 30) {
        checks.push({
          title: 'Policy Validity & Expiry Timeline',
          category: 'Tenor',
          checked: 'Insurance policy effective validity period and expiration horizon.',
          found: `Policy expiration date is ${expiryDateStr} (${daysUntilExpiry} days remaining before lapse).`,
          result: 'WARNING',
          nextStep: 'Warning: Policy expires in less than 30 days. Recommend issuing renewal reminder notice to borrower.',
        });
      } else {
        checks.push({
          title: 'Policy Validity & Expiry Timeline',
          category: 'Tenor',
          checked: 'Insurance policy effective validity period and expiration horizon.',
          found: `Policy is active and valid until ${expiryDateStr} (${daysUntilExpiry} days remaining).`,
          result: 'PASSED',
          nextStep: 'Valid policy horizon confirmed.',
        });
      }
    }

    // 4. Renewal Continuous Coverage Gap Check (For Renewal Requests)
    if (task.actionType?.includes('RENEW') || ctx.payload?.previousExpiryDate) {
      const prevExpiry = ctx.payload?.previousExpiryDate || ctx.previousPolicy?.expiryDate || ctx.policy?.expiryDate;
      const newStart = ctx.payload?.startDate || ctx.payload?.newStartDate || ctx.policy?.effectiveDate;
      if (prevExpiry && newStart) {
        const gapDays = Math.ceil(
          (new Date(newStart).getTime() - new Date(prevExpiry).getTime()) / (1000 * 3600 * 24)
        );
        if (gapDays > 1) {
          checks.push({
            title: 'Insurance Continuity Gap Analysis',
            category: 'Coverage',
            checked: 'Continuity between preceding policy expiration and proposed renewal commencement.',
            found: `Prior Expiry: ${prevExpiry} | Renewal Start: ${newStart} | Coverage Gap: ${gapDays} days without insurance protection.`,
            result: 'WARNING',
            nextStep: 'Investigate lapse gap: Confirm borrower had no uninsured casualty loss or claim occurrence during the lapse window.',
          });
        } else {
          checks.push({
            title: 'Insurance Continuity Gap Analysis',
            category: 'Coverage',
            checked: 'Continuity between preceding policy expiration and proposed renewal commencement.',
            found: `Seamless transition: Prior Expiry: ${prevExpiry} matches Renewal Start: ${newStart}. Gap: 0 days.`,
            result: 'PASSED',
            nextStep: 'Continuous protection verified.',
          });
        }
      }
    }

    // 5. Documentation & Evidence Verification Check
    const hasDocs = ctx.relevantDocs.length > 0;
    const verifiedDocs = ctx.relevantDocs.filter((d) => d.verificationStatus === 'Verified' || d.status === 'Active');

    checks.push({
      title: 'Mandatory Supporting Documentation',
      category: 'Documentation',
      checked: 'Verification of mandatory source documents in DMS (Policy Schedule, Valuation Report, Title Deed).',
      found: `${ctx.relevantDocs.length} associated documents identified (${verifiedDocs.length} verified in DMS).`,
      result: hasDocs ? 'PASSED' : 'WARNING',
      nextStep: hasDocs
        ? 'Preview submitted documents in the Documents panel below before decision confirmation.'
        : 'Warning: No digital files attached to this request. Verify if paper files are in dual-control custody or request electronic upload from maker.',
    });

    // 6. Outstanding Loan Exposure (For Release or Closure Requests)
    if (task.actionType?.includes('RELEASE') || task.actionType?.includes('CLOSE')) {
      if (outstandingExposure > 0) {
        checks.push({
          title: 'Secured Obligations Discharge Check',
          category: 'Exposure',
          checked: 'Verification that all secured loan obligations and contingent facilities are fully liquidated prior to release/closure.',
          found: `Total outstanding balance across ${ctx.taskFacilities.length} linked facility account(s): ETB ${formatEtbNumber(outstandingExposure)}.`,
          result: 'FAILED',
          nextStep: 'Hard-Stop: Collateral/Policy cannot be released or closed while credit facilities maintain an outstanding active balance unless a substitution has been sanctioned.',
        });
      } else {
        checks.push({
          title: 'Secured Obligations Discharge Check',
          category: 'Exposure',
          checked: 'Verification of zero outstanding obligations for collateral release.',
          found: 'All linked loan accounts report zero outstanding principal and interest balances (ETB 0.00).',
          result: 'PASSED',
          nextStep: 'Zero loan balance confirmed. Authorized to release collateral/policy.',
        });
      }
    }

    // 7. Collateral Capacity & Allocation Overflow Check (For Links / Allocations)
    if (
      task.actionType?.includes('LINK') ||
      task.entityType?.includes('Link') ||
      task.actionType?.includes('ALLOCATION') ||
      ctx.activeLink ||
      ctx.payload?.allocatedAmount
    ) {
      const colNsv = Number(
        ctx.collateral?.nsv ||
        (ctx.collateral?.valuationAmount ? ctx.collateral.valuationAmount * (1 - (ctx.collateral.haircut || 0) / 100) : 0)
      );
      const proposedAlloc = Number(
        ctx.activeLink?.allocatedAmount ||
        ctx.payload?.allocatedAmount ||
        ctx.payload?.amount ||
        0
      );
      // Existing allocations on this collateral excluding this link
      const existingAllocations = links
        .filter(
          (l) =>
            (l.collateralId === ctx.collateral?.id || l.collateralId === ctx.collateral?.code) &&
            l.id !== ctx.activeLink?.id &&
            (l.status === 'Active' || (l as any).relationshipStatus === 'Active')
        )
        .reduce((sum, l) => sum + Number(l.allocatedAmount || 0), 0);

      const totalProposed = existingAllocations + proposedAlloc;
      const isOverflow = colNsv > 0 && totalProposed > colNsv + 0.01;
      const isCapExcToken = (e: any) =>
        /capacity\s*overflow|allocation\s*overflow|over[-_\s]?allocation|over[-_\s]?100/i.test(
          `${e?.exceptionType || ''} ${e?.failedRequirement || ''} ${e?.description || ''}`
        );
      const matchesCapCollateralOrLink = (e: any) => {
        if (!e) return false;
        const cid = ctx.collateral?.id;
        const ccode = ctx.collateral?.code;
        const lid = ctx.activeLink?.id || task.entityId;
        return Boolean(
          (lid && (e.entityId === lid)) ||
          (cid && (e.collateralId === cid || (e.entityType === 'Collateral' && e.entityId === cid))) ||
          (ccode && (e.collateralId === ccode || (e.entityType === 'Collateral' && e.entityId === ccode)))
        );
      };
      const approvedStatusesCap = new Set(['approved', 'resolved', 'authorized', 'completed', 'cleared']);
      const hasApprovedCapOverride =
        (ctx.exception && approvedStatusesCap.has(String(ctx.exception.status || '').trim().toLowerCase()) && isCapExcToken(ctx.exception)) ||
        exceptions.some(
          (e) =>
            approvedStatusesCap.has(String(e.status || '').trim().toLowerCase()) &&
            isCapExcToken(e) &&
            matchesCapCollateralOrLink(e)
        );
      const isReviewingCapException =
        (task.workflowKind === 'EXCEPTION' || task.entityType === 'CimsException' || task.actionType === 'APPROVE_EXCEPTION') &&
        isCapExcToken(ctx.exception || ctx.payload);
      const hasPendingCapOverride =
        isReviewingCapException ||
        exceptions.some(
          (e) =>
            /pending|open|escalated/i.test(String(e.status || '')) &&
            isCapExcToken(e) &&
            matchesCapCollateralOrLink(e)
        );

      if (isOverflow) {
        const excessAmt = totalProposed - colNsv;
        const pct = colNsv > 0 ? ((totalProposed / colNsv) * 100).toFixed(1) : '0.0';
        checks.push({
          title: 'Collateral Allocation & Capacity Check',
          category: 'Allocation',
          checked: 'Verification that total allocated security stays within Net Collateral Value (100% NSV) or holds an authorized Capacity Overflow exception (RM / BRMGR).',
          found: `Total allocations (ETB ${formatEtbNumber(totalProposed)}, ${pct}% of NSV) exceed Net Security Value (ETB ${formatEtbNumber(colNsv)}) by ETB ${formatEtbNumber(excessAmt)}.`,
          result: hasApprovedCapOverride ? 'PASSED' : hasPendingCapOverride ? 'WARNING' : 'FAILED',
          nextStep: hasApprovedCapOverride
            ? 'Authorized Over-100% Capacity Overflow Exception approved — RM / Branch Manager waiver permits activation.'
            : isReviewingCapException
              ? 'You are reviewing a Capacity Overflow (>100% Allocation) Exception. Approving grants the exception (authorized for RM or BRMGR).'
              : hasPendingCapOverride
                ? 'A Capacity Overflow Exception request is pending RM or BRMGR approval before normal link authorization can proceed.'
                : 'Hard-Stop: Proposed allocation exceeds 100% NSV capacity without a Capacity Overflow Exception. Return to maker to reduce allocation or submit via RM/BRMGR Exception Path.',
        });
      } else {
        checks.push({
          title: 'Collateral Allocation & Capacity Check',
          category: 'Allocation',
          checked: 'Verification that total allocated security remains within Net Collateral Value (NSV).',
          found: `Net Collateral Value: ETB ${formatEtbNumber(colNsv)} | Active Allocations: ETB ${formatEtbNumber(existingAllocations)} | Proposed: ETB ${formatEtbNumber(proposedAlloc)} | Remaining Capacity: ETB ${formatEtbNumber(Math.max(0, colNsv - totalProposed))}.`,
          result: 'PASSED',
          nextStep: 'Adequate unallocated collateral capacity verified. Allocation permitted.',
        });
      }
    }

    // 8. Third-Party Legal Prerequisite Check (When owner is third party or owner != borrower)
    const isThirdPartyCol =
      ctx.collateral?.ownerType === 'Third-party-owned' ||
      Boolean(
        ctx.collateral?.customerId &&
        ctx.taskFacilities[0]?.customerId &&
        ctx.collateral.customerId.trim().toLowerCase() !== ctx.taskFacilities[0].customerId.trim().toLowerCase()
      );

    if (isThirdPartyCol) {
      const primaryOwner = ctx.collateral?.owners?.[0];
      const hasAgreement = Boolean(
        primaryOwner?.pledgeAgreementRef ||
        ctx.collateral?.registrationNumber ||
        ctx.payload?.pledgeAgreementRef
      );

      if (!hasAgreement) {
        checks.push({
          title: 'Third-Party Pledge Agreement Verification',
          category: 'Third-Party',
          checked: 'Verification of registered third-party pledge agreement and contract reference.',
          found: `No registered pledge agreement reference found for legal owner (${primaryOwner?.name || 'Third-Party Pledgor'}).`,
          result: 'FAILED',
          nextStep: 'Hard-Stop: Third-party collateral requires an authenticated, registered pledge agreement before credit facility authorization.',
        });
      } else {
        checks.push({
          title: 'Third-Party Pledge Agreement Verification',
          category: 'Third-Party',
          checked: 'Verification of registered third-party pledge agreement and contract reference.',
          found: `Registered contract reference: ${primaryOwner?.pledgeAgreementRef || ctx.payload?.pledgeAgreementRef || 'Verified On-File'}. Legal relationship: ${primaryOwner?.relationshipToBorrower || 'Verified Pledgor'}.`,
          result: 'PASSED',
          nextStep: 'Third-party legal pledge prerequisites verified.',
        });
      }
    }

    return checks;
  };

  const matchesCommonFilters = (t: WorkflowTask): boolean => {
    if (priorityFilter !== 'ALL' && t.priority !== priorityFilter) return false;
    if (typeFilter !== 'ALL') {
      const typeNorm = formatActionType(t.actionType).toLowerCase();
      if (!typeNorm.includes(typeFilter.toLowerCase())) return false;
    }
    if (branchFilter !== 'ALL') {
      const ctx = resolveTaskContext(t);
      if (ctx.branchName !== branchFilter) return false;
    }
    if (slaFilter !== 'ALL') {
      const wait = getWaitingTimeInfo(t.submittedAt);
      if (slaFilter === 'OVERDUE' && !wait.isOverdue) return false;
      if (slaFilter === 'NORMAL' && wait.isOverdue) return false;
    }
    if (searchQuery.trim()) {
      const query = searchQuery.toLowerCase().trim();
      const ctx = resolveTaskContext(t);
      const matchId = t.id?.toLowerCase().includes(query);
      const matchEntity = t.entityId?.toLowerCase().includes(query);
      const matchMaker = t.makerId?.toLowerCase().includes(query);
      const matchCustName = (ctx.customer?.name || ctx.payload?.customerName || '').toLowerCase().includes(query);
      const matchCif = (ctx.customer?.cif || ctx.payload?.customerCif || ctx.payload?.customerId || '').toLowerCase().includes(query);
      const matchCollatId = (ctx.collateral?.id || ctx.collateral?.code || '').toLowerCase().includes(query);
      const matchPolicyNo = (ctx.policy?.policyNumber || '').toLowerCase().includes(query);
      const matchAction = t.actionType?.toLowerCase().includes(query);
      if (!matchId && !matchEntity && !matchMaker && !matchCustName && !matchCif && !matchCollatId && !matchPolicyNo && !matchAction) {
        return false;
      }
    }
    return true;
  };

  // Filter Tasks based on user input (deduplicated)
  const filteredTasks = useMemo(() => {
    const seen = new Set<string>();
    return tasks.filter((t) => {
      if (!t?.id || seen.has(t.id)) return false;
      seen.add(t.id);
      if (statusFilter === 'Pending' && isMakerSelfTask(t)) return false;
      if (statusFilter !== 'ALL') {
        if (statusFilter === 'Pending' && t.status !== 'Pending') return false;
        if (statusFilter === 'Returned' && t.status !== 'Returned') return false;
        if (statusFilter === 'Approved' && t.status !== 'Approved') return false;
        if (statusFilter === 'Rejected' && t.status !== 'Rejected') return false;
      }
      return matchesCommonFilters(t);
    });
  }, [tasks, statusFilter, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery, currentUser]);

  // Submissions & Involved Approvals (persistent tracking across every stage & final outcome for both Maker and Checkers)
  const isCurrentUserActor = (actorId?: string | null): boolean => {
    if (!actorId || !currentUser) return false;
    const norm = (v: string) => v.trim().toLowerCase().replace(/_user$/, '').replace(/^usr[-_ ]?/, '').replace(/-/g, '');
    const target = norm(actorId);
    const u1 = currentUser.username ? norm(currentUser.username) : '';
    const u2 = currentUser.userId ? norm(currentUser.userId) : '';
    return Boolean(target && ((u1 && target === u1) || (u2 && target === u2)));
  };

  const canonicalRoleClient = (rawRole?: string | null): string => {
    const r = String(rawRole || '').trim().toUpperCase().replace(/_USER$/, '');
    if (['CRO', 'BRO', 'RO', 'MAKER', 'LOAN_OFFICER'].includes(r)) return 'RO';
    if (['SRM', 'BRM', 'RM', 'CRM'].includes(r)) return 'RM';
    if (['BRANCH_MANAGER', 'BRANCH_MGR', 'BRMGR'].includes(r)) return 'BRMGR';
    if (['SENIOR_MANAGEMENT', 'SR_MGMT', 'SRMGMT'].includes(r)) return 'SRMGMT';
    if (['DISTRICT_DIRECTOR', 'DIST_DIR', 'DISTDIR'].includes(r)) return 'DISTDIR';
    if (['HO_SEGMENT', 'HO_SEGMENT_USER', 'HO_USER', 'HODEPT_USER', 'SEGMENT_USER', 'HODEPT'].includes(r)) return 'HODEPT';
    if (['EXECUTIVE', 'EXEC_MGMT', 'MANAGEMENT', 'EXEC'].includes(r)) return 'EXEC';
    return r;
  };

  const parseCandidateRolesClient = (rawRole?: string | null): string[] => {
    if (!rawRole) return [];
    const seen = new Set<string>();
    const out: string[] = [];
    for (const part of String(rawRole).split(',')) {
      const c = canonicalRoleClient(part);
      if (c && !seen.has(c)) {
        seen.add(c);
        out.push(c);
      }
    }
    return out;
  };

  const roleMatchesCandidateClient = (actorRole?: string | null, candidateRole?: string | null): boolean => {
    const actorCanonical = canonicalRoleClient(actorRole);
    if (!actorCanonical) return false;
    return parseCandidateRolesClient(candidateRole).includes(actorCanonical);
  };

  const matchesDelegatedAuthorityForTask = (t: WorkflowTask): boolean => {
    if (!t || !currentUser) return false;
    if (t.status !== 'Pending' && t.status !== 'Pending Exception') return false;
    if (isMakerSelfTask(t)) return false;
    return delegations.some((d) => {
      if (!isDelegationDateActive(d) || !isCurrentUserActor(d.delegateId)) return false;
      const delegatorUser = allUsers.find(
        (u) =>
          (u.userId && d.delegatorId && u.userId.toLowerCase() === d.delegatorId.toLowerCase()) ||
          (u.username && d.delegatorId && u.username.toLowerCase() === d.delegatorId.toLowerCase())
      );
      if (!t.candidateRole) return true;
      if (!delegatorUser?.role) return true;
      return roleMatchesCandidateClient(delegatorUser.role, t.candidateRole);
    });
  };

  const userParticipatedOrAssigned = (t: WorkflowTask): boolean => {
    if (isMakerSelfTask(t)) return true;
    if (isCurrentUserActor(t.candidateUserId)) return true;
    if ((t.actorIds || []).some((id) => isCurrentUserActor(id))) return true;
    if ((t.approvalHistory || []).some((h) => isCurrentUserActor(h.actorId))) return true;
    const actorRole = canonicalRoleClient(currentUser?.role);
    if ((t.status === 'Pending' || t.status === 'Pending Exception') && (roleMatchesCandidateClient(actorRole, t.candidateRole) || matchesDelegatedAuthorityForTask(t))) {
      return true;
    }
    return mySubmissionTasks.some((m) => m.id === t.id);
  };

  const allDeduplicatedTasks = useMemo(() => {
    const merged = new Map<string, WorkflowTask>();
    [...tasks, ...mySubmissionTasks].forEach((t) => {
      if (!t?.id || String(t.status || '').trim().toLowerCase() === 'draft') return;
      const existing = merged.get(t.id);
      if (!existing || ((t.approvalHistory?.length || 0) > (existing.approvalHistory?.length || 0))) {
        merged.set(t.id, t);
      }
    });
    return Array.from(merged.values()).sort((a, b) =>
      String(b.submittedAt || '').localeCompare(String(a.submittedAt || ''))
    );
  }, [tasks, mySubmissionTasks]);

  const mySubmissions = useMemo(() => {
    return allDeduplicatedTasks.filter(
      (t) => userParticipatedOrAssigned(t) && matchesCommonFilters(t)
    );
  }, [allDeduplicatedTasks, currentUser, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const assignedTasks = useMemo(() => {
    const actorRole = canonicalRoleClient(currentUser?.role);
    return allDeduplicatedTasks.filter((t) => {
      // Only tasks actively ready at the current approver stage appear in 'Assigned to You'.
      // Parent tasks paused in 'Pending Exception' remain tracked in Exceptions / Submitted until the exception clears.
      if (t.status !== 'Pending') return false;
      if (isMakerSelfTask(t)) return false;
      const directMatch = isCurrentUserActor(t.candidateUserId);
      const roleMatch = roleMatchesCandidateClient(actorRole, t.candidateRole);
      const delegatedMatch = matchesDelegatedAuthorityForTask(t);
      return (directMatch || roleMatch || delegatedMatch) && matchesCommonFilters(t);
    });
  }, [allDeduplicatedTasks, currentUser, delegations, allUsers, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const approvedTasks = useMemo(() => {
    return allDeduplicatedTasks.filter(
      (t) => t.status === 'Approved' && userParticipatedOrAssigned(t) && matchesCommonFilters(t)
    );
  }, [allDeduplicatedTasks, currentUser, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const returnedTasks = useMemo(() => {
    return allDeduplicatedTasks.filter(
      (t) => t.status === 'Returned' && userParticipatedOrAssigned(t) && matchesCommonFilters(t)
    );
  }, [allDeduplicatedTasks, currentUser, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const rejectedTasks = useMemo(() => {
    return allDeduplicatedTasks.filter(
      (t) => t.status === 'Rejected' && userParticipatedOrAssigned(t) && matchesCommonFilters(t)
    );
  }, [allDeduplicatedTasks, currentUser, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const exceptionTasks = useMemo(() => {
    const actorRole = canonicalRoleClient(currentUser?.role);
    const isHoUser = ['EXEC', 'SYSADMIN', 'HODEPT', 'RISK', 'COMPLIANCE', 'AUDITOR'].includes(actorRole);
    const isDistrictUser = ['DISTDIR', 'SRMGMT'].includes(actorRole);
    return allDeduplicatedTasks.filter((t) => {
      const isExc =
        t.workflowKind === 'EXCEPTION' ||
        t.entityType === 'CimsException' ||
        t.entityType === 'Exception' ||
        t.actionType === 'APPROVE_EXCEPTION';
      if (!isExc) return false;
      const participated =
        isMakerSelfTask(t) ||
        isCurrentUserActor(t.candidateUserId) ||
        (t.actorIds || []).some((id) => isCurrentUserActor(id)) ||
        (t.approvalHistory || []).some((h) => isCurrentUserActor(h.actorId)) ||
        roleMatchesCandidateClient(actorRole, t.candidateRole) ||
        matchesDelegatedAuthorityForTask(t);
      if (!participated && !isHoUser) return false;
      if (!isHoUser && !isMakerSelfTask(t) && !isCurrentUserActor(t.candidateUserId)) {
        if (isDistrictUser && currentUser?.district && t.originDistrict && t.originDistrict.toLowerCase() !== currentUser.district.toLowerCase()) {
          return false;
        }
        if (!isDistrictUser && currentUser?.branch && t.originBranch && t.originBranch.toLowerCase() !== currentUser.branch.toLowerCase()) {
          return false;
        }
      }
      return matchesCommonFilters(t);
    });
  }, [allDeduplicatedTasks, currentUser, priorityFilter, typeFilter, branchFilter, slaFilter, searchQuery]);

  const canEditReturnedTask = (t: WorkflowTask): boolean => {
    if (t.status !== 'Returned' || !isMakerSelfTask(t)) return false;
    if (String(t.actionType || '').toUpperCase() === 'COLLATERAL_RELEASE') return true;
    const ctx = resolveTaskContext(t);
    return Boolean(
      (ctx.activeLink && onEditLinkDraft) ||
      (ctx.policy && onEditPolicyDraft) ||
      (ctx.collateral && onEditCollateralDraft)
    );
  };

  const handleOpenReturnedTaskForEdit = async (t: WorkflowTask) => {
    const ctx = resolveTaskContext(t);
    setShowDetailScreen(false);
    setSelectedTask(null);
    if (String(t.actionType || '').toUpperCase() === 'COLLATERAL_RELEASE') {
      let relId = String(ctx.payload?.releaseRequestId || t.entityId || '').trim();
      let initialReason = String(ctx.payload?.reason || '').trim();
      let initialDms = String(ctx.payload?.dmsDocumentReference || ctx.payload?.supportingDocumentIds || '').trim();
      const colId = String(ctx.collateral?.id || ctx.payload?.collateralId || '').trim();
      if (colId) {
        try {
          const latestRel = await cimsApi.getReleaseRequestByCollateral(colId);
          if (latestRel?.id) {
            relId = latestRel.id;
            if (latestRel.reason) initialReason = latestRel.reason;
            if (latestRel.supportingDocumentIds || latestRel.dmsDocumentReference) {
              initialDms = String(latestRel.supportingDocumentIds || latestRel.dmsDocumentReference);
            }
          }
        } catch {
          // fallback to task payload values
        }
      }
      setEditingReleaseTask(t);
      setEditingReleaseId(relId);
      setEditingReleaseReason(initialReason);
      setEditingReleaseDmsRef(initialDms);
      return;
    }
    if (ctx.activeLink && onEditLinkDraft) {
      onEditLinkDraft(ctx.activeLink as CollateralFacilityLinkDto);
    } else if (ctx.policy && onEditPolicyDraft) {
      onEditPolicyDraft(ctx.policy);
    } else if (ctx.collateral && onEditCollateralDraft) {
      onEditCollateralDraft(ctx.collateral);
    }
  };

  // Saved Collateral & Insurance Drafts (persisted in DB without triggering approval workflow)
  const myDrafts = useMemo(() => {
    const colMap = new Map<string, Collateral>();
    [...collaterals, ...draftCollaterals].forEach((c) => {
      if (c?.id && String(c.status || '').trim().toLowerCase() === 'draft') {
        colMap.set(c.id, c);
      }
    });
    const polMap = new Map<string, InsurancePolicy>();
    [...policies, ...draftPolicies].forEach((p) => {
      if (p?.id && String(p.status || '').trim().toLowerCase() === 'draft') {
        polMap.set(p.id, p);
      }
    });

    const colItems = Array.from(colMap.values())
      .filter((c) => !c.makerId || isCurrentUserActor(c.makerId) || draftCollaterals.some((d) => d.id === c.id))
      .map((c) => ({
        kind: 'collateral' as const,
        id: c.id,
        reference: c.code || c.id,
        typeLabel: 'Collateral',
        summary: c.description || `${c.category || 'Collateral'}${c.type ? ` - ${c.type}` : ''}`,
        customerId: c.customerId || '',
        amount: Number(c.valuationAmount || 0),
        branch: c.branch || '',
        segment: c.owningSegment || '',
        lastSaved: c.makerDtStamp || '',
        raw: c,
      }));

    const polItems = Array.from(polMap.values())
      .filter((p) => !p.makerId || isCurrentUserActor(p.makerId) || draftPolicies.some((d) => d.id === p.id))
      .map((p) => {
        const linkedCol = collaterals.find((c) => c.id === p.collateralId || c.code === p.collateralId);
        return {
          kind: 'policy' as const,
          id: p.id,
          reference: p.policyNumber || p.id,
          typeLabel: 'Insurance Policy',
          summary: `${p.coverageType || 'Insurance Policy'}${p.insurerName ? ` (${p.insurerName})` : ''}`,
          customerId: p.customerId || linkedCol?.customerId || '',
          amount: Number(p.insuredAmount || 0),
          branch: linkedCol?.branch || '',
          segment: linkedCol?.owningSegment || '',
          lastSaved: p.makerDtStamp || '',
          raw: p,
        };
      });

    const linkMap = new Map<string, CollateralFacilityLinkDto>();
    draftLinks.forEach((l) => {
      if (l?.id && String(l.status || l.relationshipStatus || '').trim().toLowerCase() === 'draft') {
        linkMap.set(l.id, l);
      }
    });
    links.forEach((l) => {
      if (l?.id && String(l.status || l.relationshipStatus || '').trim().toLowerCase() === 'draft' && !linkMap.has(l.id)) {
        const linkedCol = collaterals.find((c) => c.id === l.collateralId || c.code === l.collateralId);
        const linkedFac = facilities.find((f) => f.id === l.loanAccountId || f.id === l.facilityId);
        linkMap.set(l.id, {
          ...(l as any),
          collateralCode: l.collateralCode || linkedCol?.code,
          collateralDescription: linkedCol?.description,
          loanReference: linkedFac?.loanReference,
          branch: linkedFac?.branch || linkedCol?.branch || '',
          businessSegment: linkedFac?.segment || linkedCol?.owningSegment || '',
          relationshipStatus: l.relationshipStatus || l.status || 'Draft',
          status: l.status || l.relationshipStatus || 'Draft',
        });
      }
    });

    const linkItems = Array.from(linkMap.values())
      .filter((l) => !l.makerId || isCurrentUserActor(l.makerId) || draftLinks.some((d) => d.id === l.id))
      .map((l) => {
        const linkedCol = collaterals.find((c) => c.id === l.collateralId || c.code === l.collateralId);
        const linkedFac = facilities.find((f) => f.id === l.loanAccountId || f.id === l.facilityId);
        const colLabel = l.collateralCode || linkedCol?.code || l.collateralId;
        const facLabel = l.loanReference || linkedFac?.loanReference || l.loanAccountId;
        return {
          kind: 'link' as const,
          id: l.id,
          reference: l.id,
          typeLabel: 'Facility Link',
          summary: `${colLabel || 'Collateral'} -> ${facLabel || 'Facility'}`,
          customerId: l.customerId || linkedFac?.customerId || linkedCol?.customerId || '',
          amount: Number(l.allocatedAmount || 0),
          branch: l.branch || linkedFac?.branch || linkedCol?.branch || '',
          segment: l.businessSegment || linkedFac?.segment || linkedCol?.owningSegment || '',
          lastSaved: l.makerDtStamp || '',
          raw: l,
        };
      });

    return [...colItems, ...polItems, ...linkItems].sort((a, b) =>
      String(b.lastSaved || '').localeCompare(String(a.lastSaved || ''))
    );
  }, [collaterals, policies, links, facilities, draftCollaterals, draftPolicies, draftLinks, currentUser]);



  // Context for Selected Task
  const selectedContext = useMemo(() => {
    if (!selectedTask) return null;
    return resolveTaskContext(selectedTask);
  }, [selectedTask, collaterals, customers, facilities, policies, documents, links, branches, allUsers, exceptions]);

  // Segregation of Duties Check for currently selected task
  const isSelectedTaskMakerSelf = useMemo(() => {
    return isMakerSelfTask(selectedTask);
  }, [selectedTask, currentUser]);

  const isSelectedTaskWrongStageRole = Boolean(
    selectedTask &&
    selectedTask.candidateRole &&
    !roleMatchesCandidateClient(currentUser?.role, selectedTask.candidateRole) &&
    !matchesDelegatedAuthorityForTask(selectedTask)
  );

  // Validations for Selected Task
  const selectedValidations = useMemo(() => {
    if (!selectedTask) return [];
    return evaluateUnderstandableValidations(selectedTask);
  }, [selectedTask, selectedContext, currentUser]);

  // Execution Handlers
  const handleInitiateDecision = (action: 'Approve' | 'Reject' | 'Return') => {
    setDecisionError(null);
    if (!checkerRemarks.trim()) {
      setDecisionError(`Decision comment is required before clicking ${action}. Please enter your remarks above.`);
      return;
    }
    setConfirmationAction(action);
  };

  const handleConfirmDecision = async () => {
    if (!selectedTask || !confirmationAction) return;
    setActionLoading(true);
    setDecisionError(null);
    try {
      const targetTaskId = selectedTask.id;
      const targetAction = confirmationAction;
      const newStatus = targetAction === 'Approve' ? 'Approved' : targetAction === 'Reject' ? 'Rejected' : 'Returned';

      if (targetAction === 'Approve') {
        await onApproveTask(targetTaskId, checkerRemarks.trim());
        setPersistedOutcome({
          type: 'success',
          message: 'Request successfully approved and recorded in the dual-control audit log.',
        });
      } else if (targetAction === 'Reject') {
        await onRejectTask(targetTaskId, checkerRemarks.trim());
        setPersistedOutcome({
          type: 'success',
          message: 'Request rejected with recorded justification.',
        });
      } else if (targetAction === 'Return') {
        await onReturnTask(targetTaskId, checkerRemarks.trim());
        setPersistedOutcome({
          type: 'success',
          message: 'Request returned to maker for correction with instructions.',
        });
      }

      // Immediately reflect new status on the inspected task
      setSelectedTask((prev) => (prev && prev.id === targetTaskId ? { ...prev, status: newStatus as any } : prev));

      // Remove from selected task IDs (for bulk selection)
      setSelectedTaskIds((prev) => prev.filter((id) => id !== targetTaskId));

      setConfirmationAction(null);

      // Refresh task history
      try {
        const updatedHistory = await cimsApi.getTaskHistory(targetTaskId);
        setTaskHistory(updatedHistory);
      } catch (err) {
        console.warn('Could not fetch updated task history', err);
      }

      if (onReload) await onReload();

      // Auto-dismiss modal after 1.2s to smoothly return checker to work queue
      setTimeout(() => {
        setShowDetailScreen(false);
        setSelectedTask(null);
        setPersistedOutcome(null);
      }, 1200);
    } catch (err: any) {
      setDecisionError(err?.message || 'Dual-control action failed to persist.');
      setPersistedOutcome({
        type: 'error',
        message: `Decision error: ${err?.message || 'Unable to complete action.'}`,
      });
      setConfirmationAction(null);
    } finally {
      setActionLoading(false);
    }
  };

  const handleBulkDecision = async () => {
    if (selectedTaskIds.length === 0) return;
    if (!bulkRemarks.trim()) {
      setBulkError('Mandatory audit rationale required for bulk authorization.');
      return;
    }
    setBulkError(null);
    setActionLoading(true);
    try {
      await onBulkApprove(selectedTaskIds, bulkRemarks.trim());
      setSelectedTaskIds([]);
      setShowBulkModal(false);
      setBulkRemarks('');
      if (onReload) await onReload();
    } catch (err: any) {
      setBulkError(err?.message || 'Bulk authorization failed.');
    } finally {
      setActionLoading(false);
    }
  };

  const handleDocumentDownload = async (doc: OwnershipDocument) => {
    const rawData = (doc as any).fileDetails?.base64 || doc.fileContent || doc.fileUrl;
    if (rawData && (rawData.startsWith('data:') || rawData.startsWith('blob:'))) {
      const a = document.createElement('a');
      a.href = rawData;
      a.download = doc.fileName || doc.name || 'document.pdf';
      a.click();
      return;
    }
    try {
      const res = await authenticatedFetch(`/api/documents/${encodeURIComponent(doc.id)}/download`);
      if (!res.ok) {
        throw new Error(`Unable to download document (${res.status})`);
      }
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = doc.fileName || doc.name || 'document.pdf';
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (err: any) {
      showNotice(err?.message || `Download failed for document: ${doc.fileName || doc.name}`);
    }
  };

  return (
    <div className="p-6 space-y-6 max-w-7xl mx-auto">
      {/* Active Delegation Banner */}
      {activeDelegation && (
        <div className="p-4 bg-gradient-to-r from-blue-50 to-indigo-50 border border-blue-200 rounded-xl flex items-center justify-between text-blue-900 text-xs shadow-sm">
          <div className="flex items-center gap-3">
            <div className="w-8 h-8 rounded-lg bg-blue-100 flex items-center justify-center text-blue-700">
              <UserCheck className="w-5 h-5" />
            </div>
            <div>
              <div className="font-bold text-[#00205B]">Active Approval Authority Delegation</div>
              <p className="text-slate-600 mt-0.5">
                {isCurrentUserActor(activeDelegation.delegatorId)
                  ? `You have delegated dual-control approval authority to ${activeDelegation.delegateId} until ${activeDelegation.endDate}.`
                  : `You are exercising delegated dual-control approval authority from ${activeDelegation.delegatorId} until ${activeDelegation.endDate}.`}
              </p>
            </div>
          </div>
          {isCurrentUserActor(activeDelegation.delegatorId) && (
            <button
              onClick={() => onRevokeDelegation(activeDelegation.id)}
              className="text-xs font-semibold px-3 py-1.5 bg-rose-50 border border-rose-200 text-rose-700 rounded-lg hover:bg-rose-100 transition"
            >
              Revoke Authority
            </button>
          )}
        </div>
      )}

      {/* Top Header & Metrics Bar */}
      <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4 bg-white p-5 rounded-2xl border border-slate-200 shadow-sm">
        <div>
          <div className="flex items-center gap-2.5">
            <div className="w-9 h-9 rounded-xl bg-[#00205B] flex items-center justify-center text-white shadow-sm">
              <CheckSquare className="w-5 h-5 text-blue-200" />
            </div>
            <div>
              <h1 className="text-xl font-bold text-[#00205B]">Checker Approval Work Queue</h1>
              <p className="text-xs text-slate-500">
                Four-Eyes Dual Control: Independent verification, automated rule checks, and audit trails
              </p>
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2">
          {onReload && (
            <button
              onClick={() => onReload()}
              className="btn-secondary py-2 px-3 text-xs flex items-center gap-1.5 border-slate-200 hover:bg-slate-50"
              title="Refresh Approval Work Queue"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Refresh Queue</span>
            </button>
          )}
          <button
            onClick={() => setShowDelegateModal(true)}
            className="btn-secondary py-2 px-3 text-xs flex items-center gap-1.5 border-slate-200 hover:bg-slate-50"
          >
            <UserCheck className="w-3.5 h-3.5 text-blue-700" />
            <span>Delegate Authority</span>
          </button>
        </div>
      </div>



      {/* Tabs Row */}
      <div className="flex border-b border-slate-200 bg-white px-5 pt-3 rounded-t-xl justify-between items-center shadow-sm overflow-x-auto">
        <div className="flex gap-1 whitespace-nowrap">
          <button
            onClick={() => setActiveTab('pending')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'pending'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <Clock className="w-3.5 h-3.5" />
            Approval Work Queue ({filteredTasks.length})
          </button>
          <button
            onClick={() => setActiveTab('my-submissions')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'my-submissions'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <FileText className="w-3.5 h-3.5" />
            My Submissions ({mySubmissions.length})
          </button>
          <button
            onClick={() => setActiveTab('delegations')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'delegations'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <UserCheck className="w-3.5 h-3.5" />
            Delegated Powers ({delegations.length})
          </button>
          <button
            onClick={() => setActiveTab('drafts')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'drafts'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <Edit className="w-3.5 h-3.5" />
            Drafts ({myDrafts.length})
          </button>
          <button
            onClick={() => setActiveTab('assigned')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'assigned'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <CheckSquare className="w-3.5 h-3.5" />
            Assigned to You ({assignedTasks.length})
          </button>
          <button
            onClick={() => setActiveTab('approved')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'approved'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <CheckCircle className="w-3.5 h-3.5" />
            Approved ({approvedTasks.length})
          </button>
          <button
            onClick={() => setActiveTab('returned')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'returned'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Returned ({returnedTasks.length})
          </button>
          <button
            onClick={() => setActiveTab('rejected')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'rejected'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <XCircle className="w-3.5 h-3.5" />
            Rejected ({rejectedTasks.length})
          </button>
          <button
            onClick={() => setActiveTab('exceptions')}
            className={`pb-3 px-3.5 text-xs font-bold border-b-2 flex items-center gap-1.5 transition-colors ${activeTab === 'exceptions'
              ? 'border-[#D48806] text-[#00205B]'
              : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
          >
            <AlertTriangle className="w-3.5 h-3.5" />
            Exceptions ({exceptionTasks.length})
          </button>
        </div>

        {/* Bulk Action Controls */}
        {activeTab === 'pending' && selectedTaskIds.length > 0 && (
          <div className="flex items-center gap-2.5 pb-2">
            <span className="text-xs font-medium text-slate-600 bg-slate-100 px-2.5 py-1 rounded-md">
              {selectedTaskIds.length} tasks selected
            </span>
            <button
              onClick={() => {
                setBulkError(null);
                setBulkRemarks('');
                setShowBulkModal(true);
              }}
              disabled={currentUser.canApprove === false}
              title={
                currentUser.canApprove === false
                  ? 'Bulk authorization restricted by System Administration Matrix'
                  : 'Bulk Authorize Selected Tasks'
              }
              className="btn-primary py-1.5 px-3.5 text-xs bg-emerald-700 hover:bg-emerald-800 text-white font-semibold rounded-lg shadow-sm disabled:opacity-40"
            >
              Bulk Authorize ({selectedTaskIds.length})
            </button>
          </div>
        )}
      </div>

      {/* Main Tab Views */}
      {activeTab === 'pending' && (
        <div className="space-y-4">
          {/* Filtering and Search Controls (§Requirement 2) */}
          <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm space-y-3">
            <div className="grid grid-cols-1 md:grid-cols-6 gap-3">
              {/* Search Bar */}
              <div className="md:col-span-2 relative">
                <Search className="w-4 h-4 absolute left-3 top-2.5 text-slate-400" />
                <input
                  type="text"
                  placeholder="Search Ref, Customer, CIF, Loan, Collateral, Maker..."
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  className="w-full pl-9 pr-3 py-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806]"
                />
              </div>

              {/* Request Type Filter */}
              <div>
                <select
                  value={typeFilter}
                  onChange={(e) => setTypeFilter(e.target.value)}
                  className="w-full p-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] bg-white"
                >
                  <option value="ALL">All Request Types</option>
                  <option value="Policy Renewal">Policy Renewal</option>
                  <option value="New Policy">New Policy Registration</option>
                  <option value="Policy Amendment">Policy Amendment</option>
                  <option value="Policy Closure">Policy Closure</option>
                  <option value="Collateral Registration">Collateral Registration</option>
                  <option value="Collateral Amendment">Collateral Amendment</option>
                  <option value="Collateral-to-Loan Link">Collateral Link</option>
                  <option value="Collateral Release">Collateral Release</option>
                  <option value="Exception Override">Exception Override</option>
                </select>
              </div>

              {/* Status Filter */}
              <div>
                <select
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value)}
                  className="w-full p-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] bg-white"
                >
                  <option value="Pending">Pending My Approval</option>
                  <option value="Returned">Returned to Maker</option>
                  <option value="Approved">Approved / Historical</option>
                  <option value="Rejected">Rejected</option>
                  <option value="ALL">All Workflow Statuses</option>
                </select>
              </div>

              {/* Branch Filter */}
              <div>
                <select
                  value={branchFilter}
                  onChange={(e) => setBranchFilter(e.target.value)}
                  className="w-full p-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] bg-white"
                >
                  <option value="ALL">All Branches</option>
                  {branches.map((b) => (
                    <option key={b.code} value={b.name}>
                      {b.name}
                    </option>
                  ))}
                </select>
              </div>

              {/* Priority & SLA */}
              <div>
                <select
                  value={priorityFilter}
                  onChange={(e) => setPriorityFilter(e.target.value)}
                  className="w-full p-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] bg-white"
                >
                  <option value="ALL">All Priorities</option>
                  <option value="High">High Priority</option>
                  <option value="Medium">Medium Priority</option>
                  <option value="Low">Low Priority</option>
                </select>
              </div>
            </div>

            <div className="flex justify-between items-center text-[11px] text-slate-500 pt-1 border-t border-slate-100">
              <div className="flex items-center gap-4">
                <span>
                  Showing <strong>{filteredTasks.length}</strong> of <strong>{tasks.length}</strong> requests
                </span>
                <span className="flex items-center gap-1.5">
                  <span className="w-2 h-2 rounded-full bg-emerald-500 inline-block"></span> Normal (&lt;4h)
                  <span className="w-2 h-2 rounded-full bg-amber-500 inline-block ml-2"></span> Approaching SLA (4-24h)
                  <span className="w-2 h-2 rounded-full bg-rose-500 inline-block ml-2"></span> Overdue (&gt;24h)
                </span>
              </div>
              {(searchQuery || typeFilter !== 'ALL' || statusFilter !== 'Pending' || priorityFilter !== 'ALL' || branchFilter !== 'ALL' || slaFilter !== 'ALL') && (
                <button
                  onClick={() => {
                    setSearchQuery('');
                    setTypeFilter('ALL');
                    setStatusFilter('Pending');
                    setPriorityFilter('ALL');
                    setBranchFilter('ALL');
                    setSlaFilter('ALL');
                  }}
                  className="text-blue-700 font-semibold hover:underline"
                >
                  Reset All Filters
                </button>
              )}
            </div>
          </div>

          {/* Work Queue Table (§Requirement 2) */}
          <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-[#EFF5FB] text-[#00205B] font-bold border-b border-slate-200">
                  <tr>
                    <th className="p-3 w-10 text-center">
                      <input
                        type="checkbox"
                        checked={filteredTasks.length > 0 && selectedTaskIds.length === filteredTasks.length}
                        onChange={(e) => {
                          if (e.target.checked) setSelectedTaskIds(filteredTasks.map((t) => t.id));
                          else setSelectedTaskIds([]);
                        }}
                        className="rounded text-[#00205B] focus:ring-[#3E7AB0]"
                      />
                    </th>
                    <th className="p-3">Request Number</th>
                    <th className="p-3">Request Type</th>
                    <th className="p-3">Customer</th>
                    <th className="p-3">Loan / Facility</th>
                    <th className="p-3">Collateral</th>
                    <th className="p-3">Maker</th>
                    <th className="p-3">Submitted Date</th>
                    <th className="p-3">Waiting Time</th>
                    <th className="p-3">Risk / Validation</th>
                    <th className="p-3">Status</th>

                    <th className="p-3 text-right whitespace-nowrap min-w-[140px]">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {filteredTasks.length === 0 ? (
                    <tr>
                      <td colSpan={12} className="p-8 text-center text-slate-500">
                        <CheckCircle className="w-8 h-8 text-emerald-500 mx-auto mb-2" />
                        <div className="font-semibold text-slate-700">No requests in approval queue</div>
                        <p className="text-xs text-slate-400 mt-0.5">
                          There are currently no maker submissions matching your role or search filters.
                        </p>
                      </td>
                    </tr>
                  ) : (
                    filteredTasks.map((t) => {
                      const ctx = resolveTaskContext(t);
                      const wait = getWaitingTimeInfo(t.submittedAt);
                      const validations = evaluateUnderstandableValidations(t);
                      const failedCount = validations.filter((v) => v.result === 'FAILED').length;
                      const warnCount = validations.filter((v) => v.result === 'WARNING').length;

                      const isSelected = selectedTaskIds.includes(t.id);

                      return (
                        <tr
                          key={t.id}
                          onClick={() => {
                            setSelectedTask(t);
                            setCheckerRemarks('');
                            setDecisionError(null);
                            setPersistedOutcome(null);
                            setShowDetailScreen(true);
                          }}
                          className={`hover:bg-blue-50/40 cursor-pointer transition ${isSelected ? 'bg-blue-50/60' : ''
                            }`}
                        >
                          <td className="p-3 text-center" onClick={(e) => e.stopPropagation()}>
                            <input
                              type="checkbox"
                              checked={isSelected}
                              onChange={(e) => {
                                if (e.target.checked) setSelectedTaskIds([...selectedTaskIds, t.id]);
                                else setSelectedTaskIds(selectedTaskIds.filter((id) => id !== t.id));
                              }}
                              className="rounded text-[#00205B] focus:ring-[#3E7AB0]"
                            />
                          </td>
                          <td className="p-3 font-mono font-bold text-[#00205B]">
                            <div className="flex items-center gap-1.5">
                              {t.priority === 'High' && (
                                <span className="w-2 h-2 rounded-full bg-rose-500" title="High Priority" />
                              )}
                              <span>{t.id}</span>
                            </div>
                          </td>
                          <td className="p-3">
                            <span className="font-semibold text-slate-800">
                              {formatActionType(t.actionType)}
                            </span>
                            <div className="text-[10px] text-slate-500">{formatEntityTypeLabel(t.entityType)}</div>
                            <div className="text-[10px] font-semibold text-[#00205B] mt-0.5">
                              {t.currentStep || `Stage ${t.currentStageOrder || 1} of ${t.totalStages || 1}`}
                            </div>
                            {t.candidateRole && (
                              <div className="text-[10px] text-slate-500">
                                Approver Role: <span className="font-semibold text-[#00205B]">{formatRoleLabel(t.candidateRole)}</span>
                              </div>
                            )}
                          </td>
                          <td className="p-3">
                            <div className="font-semibold text-[#00205B]">
                              {ctx.customer?.name || ctx.payload?.customerName || ctx.payload?.borrowerName || (ctx.activeLink as any)?.customerName || (ctx.activeLink as any)?.borrowerName || (ctx.exception as any)?.customerName || 'N/A'}
                            </div>
                            <div className="text-[10px] text-slate-500 font-mono">
                              CIF: {ctx.customer?.cif || ctx.payload?.customerCif || ctx.payload?.borrowerCif || (ctx.activeLink as any)?.customerCif || (ctx.activeLink as any)?.borrowerCif || ctx.exception?.customerCif || ctx.payload?.customerId || ctx.activeLink?.customerId || '000000'}
                            </div>
                          </td>
                          <td className="p-3">
                            {ctx.taskFacilities.length > 0 ? (
                              <div>
                                <div className="font-mono text-[#00205B] font-semibold">
                                  {ctx.taskFacilities[0].loanReference || ctx.taskFacilities[0].lineCode || ctx.taskFacilities[0].id}
                                </div>
                                <div className="text-[10px] text-slate-500">
                                  ETB {formatEtbNumber(Number(ctx.taskFacilities[0].outstandingBalance || 0))}
                                </div>
                              </div>
                            ) : (
                              <span className="text-slate-400">Unlinked</span>
                            )}
                          </td>
                          <td className="p-3">
                            {ctx.collateral ? (
                              <div>
                                <div className="font-mono text-[#00205B] font-semibold">
                                  {ctx.collateral.id}
                                </div>
                                <div className="text-[10px] text-slate-500">
                                  {ctx.collateral.type}
                                </div>
                              </div>
                            ) : (
                              <span className="text-slate-400">N/A</span>
                            )}
                          </td>
                          <td className="p-3">
                            <div className="font-medium text-slate-800">{ctx.makerUser?.name || t.makerId}</div>
                            <div className="text-[10px] text-slate-500">
                              {t.originBranch || ctx.branchName}
                              {t.originDistrict ? ` • ${t.originDistrict}` : ''}
                            </div>
                          </td>
                          <td className="p-3 text-slate-600">
                            {t.submittedAt?.replace('T', ' ').substring(0, 16)}
                          </td>
                          <td className="p-3">
                            <span
                              className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] border ${wait.badgeClass}`}
                            >
                              <Clock className="w-3 h-3" />
                              {wait.text}
                            </span>
                          </td>
                          <td className="p-3">
                            {failedCount > 0 ? (
                              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-bold bg-rose-100 text-rose-800 border border-rose-300">
                                <XCircle className="w-3 h-3 text-rose-600" />
                                {failedCount} Failed
                              </span>
                            ) : warnCount > 0 ? (
                              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-bold bg-amber-100 text-amber-900 border border-amber-300">
                                <AlertTriangle className="w-3 h-3 text-amber-600" />
                                {warnCount} Warning
                              </span>
                            ) : (
                              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] font-bold bg-emerald-100 text-emerald-800 border border-emerald-300">
                                <CheckCircle2 className="w-3 h-3 text-emerald-600" />
                                Passed ({validations.length}/{validations.length})
                              </span>
                            )}
                          </td>
                          <td className="p-3">
                            <StatusChip label={t.status} />
                            {(t.status === 'Returned' || t.status === 'Rejected') && t.remarks && (
                              <div className="text-[11px] text-slate-600 mt-1 max-w-xs truncate" title={t.remarks}>
                                Note: {t.remarks}
                              </div>
                            )}
                          </td>
                          <td className="p-3 text-right whitespace-nowrap" onClick={(e) => e.stopPropagation()}>
                            <button
                              onClick={() => {
                                setSelectedTask(t);
                                setCheckerRemarks('');
                                setDecisionError(null);
                                setPersistedOutcome(null);
                                setShowDetailScreen(true);
                              }}
                              className="btn-primary py-1 px-2.5 text-xs bg-[#00205B] hover:bg-[#1a446c] text-white flex items-center gap-1.5 ml-auto"
                            >
                              <Eye className="w-3.5 h-3.5" />
                              <span>Review & Decide</span>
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
        </div>
      )}

      {/* My Submissions Tab */}
      {activeTab === 'my-submissions' && (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-4 space-y-4">
          <div className="flex flex-wrap justify-between items-center gap-3">
            <div>
              <h2 className="text-sm font-bold text-[#00205B]">My Submissions &amp; Reviewed Requests</h2>
              <p className="text-xs text-slate-500">
                Persistent tracking for Makers and involved Checkers across pending, in-review, approved, rejected, and returned stages.
              </p>
            </div>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] text-[#00205B] font-bold border-b border-slate-200">
                <tr>
                  <th className="p-3">Task ID</th>
                  <th className="p-3">Request Type</th>
                  <th className="p-3">Entity</th>
                  <th className="p-3">Customer Name / CIF</th>
                  <th className="p-3">Property Type</th>
                  <th className="p-3">Collateral Description</th>
                  <th className="p-3">My Role</th>
                  <th className="p-3">Current Stage &amp; Routing Destination</th>
                  <th className="p-3">Origin Branch / District</th>
                  <th className="p-3">Status</th>
                  <th className="p-3">Latest Feedback</th>
                  <th className="p-3">Submitted At</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {mySubmissions.length === 0 ? (
                  <tr>
                    <td colSpan={13} className="p-6 text-center text-slate-400">
                      No submissions found for this filter.
                    </td>
                  </tr>
                ) : (
                  mySubmissions.map((t) => {
                    const submittedByMe = isMakerSelfTask(t);
                    const ctx = resolveTaskContext(t);
                    const customerName =
                      ctx.customer?.name ||
                      ctx.payload?.customerName ||
                      ctx.payload?.borrowerName ||
                      (ctx.activeLink as any)?.customerName ||
                      (ctx.activeLink as any)?.borrowerName ||
                      (ctx.exception as any)?.customerName ||
                      '—';
                    const customerCif =
                      ctx.customer?.cif ||
                      ctx.payload?.customerCif ||
                      ctx.payload?.borrowerCif ||
                      (ctx.activeLink as any)?.customerCif ||
                      (ctx.activeLink as any)?.borrowerCif ||
                      ctx.exception?.customerCif ||
                      ctx.customer?.id ||
                      ctx.payload?.customerId ||
                      ctx.activeLink?.customerId ||
                      ctx.collateral?.customerId ||
                      '';
                    const propertyType = ctx.collateral?.type
                      || ctx.collateral?.category
                      || ctx.payload?.collateralType
                      || ctx.payload?.collateralCategory
                      || (ctx.policy ? ctx.policy.coverageType : '');
                    const collateralDescription = ctx.collateral?.description
                      || ctx.payload?.collateralDescription
                      || ctx.payload?.description
                      || ctx.exception?.description
                      || '';
                    const latestHistoryComment = t.approvalHistory && t.approvalHistory.length > 0
                      ? t.approvalHistory[t.approvalHistory.length - 1]?.comments
                      : undefined;
                    return (
                      <tr
                        key={t.id}
                        onClick={() => {
                          setSelectedTask(t);
                          setCheckerRemarks('');
                          setDecisionError(null);
                          setPersistedOutcome(null);
                          setShowDetailScreen(true);
                        }}
                        className="hover:bg-slate-50 cursor-pointer"
                      >
                        <td className="p-3 font-medium text-[#00205B]">{ctx.collateral?.code || ctx.policy?.policyNumber || ctx.customer?.cif || ctx.taskFacilities?.[0]?.loanReference || t.entityId}</td>
                        <td className="p-3 font-semibold">{formatActionType(t.actionType)}</td>
                        <td className="p-3 text-slate-600">
                          <div>{formatEntityTypeLabel(t.entityType)}: {ctx.collateral?.code || ctx.policy?.policyNumber || t.entityId}</div>
                        </td>
                        <td className="p-3">
                          <div className="font-semibold text-[#00205B]">{customerName}</div>
                          {customerCif && <div className="text-[10px] text-slate-500 font-mono">CIF: {customerCif}</div>}
                        </td>
                        <td className="p-3 text-slate-700">
                          <div className="font-medium">{propertyType || '—'}</div>
                          {ctx.collateral?.category && ctx.collateral?.type && (
                            <div className="text-[10px] text-slate-500">{ctx.collateral.category}</div>
                          )}
                        </td>
                        <td className="p-3 text-slate-600 max-w-[220px] truncate" title={collateralDescription || ''}>
                          {collateralDescription || '—'}
                        </td>
                        <td className="p-3">
                          <span className={`px-2 py-0.5 rounded text-[10px] font-bold ${submittedByMe ? 'bg-blue-100 text-blue-800' : 'bg-purple-100 text-purple-800'}`}>
                            {submittedByMe ? 'Maker (Submitter)' : 'Checker (Reviewer)'}
                          </span>
                        </td>
                        <td className="p-3">
                          <div className="font-bold text-[#00205B]">{t.currentStep || `Stage ${t.currentStageOrder || 1} of ${t.totalStages || 1}`}</div>
                          <div className="text-[10px] text-slate-600">
                            Role: <span className="font-semibold">{formatRoleLabel(t.candidateRole)}</span>
                            {t.assignedApproverName ? ` (${t.assignedApproverName})` : ''}
                          </div>
                        </td>
                        <td className="p-3 text-slate-600">
                          <div>{t.originBranch || '—'}</div>
                          {t.originDistrict && <div className="text-[10px] text-slate-500">{t.originDistrict}</div>}
                        </td>
                        <td className="p-3">
                          <StatusChip
                            label={t.status}
                            variant={
                              t.status === 'Approved'
                                ? 'success'
                                : t.status === 'Rejected'
                                  ? 'danger'
                                  : t.status === 'Returned'
                                    ? 'neutral'
                                    : 'warning'
                            }
                          />
                        </td>
                        <td className="p-3 text-slate-500 max-w-[220px] truncate" title={latestHistoryComment || t.remarks || ''}>
                          {latestHistoryComment || t.remarks || '—'}
                        </td>
                        <td className="p-3 text-slate-500">
                          {t.submittedAt?.replace('T', ' ').substring(0, 16)}
                        </td>
                        <td className="p-3 text-right space-x-2 whitespace-nowrap" onClick={(e) => e.stopPropagation()}>
                          <button
                            onClick={() => {
                              setSelectedTask(t);
                              setCheckerRemarks('');
                              setDecisionError(null);
                              setPersistedOutcome(null);
                              setShowDetailScreen(true);
                            }}
                            className="text-[#00205B] hover:underline font-semibold"
                          >
                            View History
                          </button>
                          {canEditReturnedTask(t) && (
                            <button
                              onClick={() => handleOpenReturnedTaskForEdit(t)}
                              className="inline-flex items-center gap-1 px-2.5 py-1 bg-[#00205B] text-white rounded text-xs font-semibold hover:bg-[#0E284E]"
                            >
                              <Edit className="w-3 h-3" />
                              Edit Request
                            </button>
                          )}
                          {t.status === 'Returned' && submittedByMe && (
                            <button
                              onClick={async () => {
                                await onResubmitTask(t.id);
                                if (onReload) await onReload();
                              }}
                              className="btn-primary py-1 px-3 text-xs bg-amber-600 hover:bg-amber-700"
                            >
                              Resubmit to Checker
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
        </div>
      )}

      {/* Delegations Tab */}
      {activeTab === 'delegations' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-xl border border-slate-200">
            <div>
              <h2 className="text-sm font-bold text-[#00205B]">Approval Authority Delegations</h2>
              <p className="text-xs text-slate-500">
                Temporarily assign dual-control approval rights to another branch/department officer
              </p>
            </div>
            <button
              onClick={() => setShowDelegateModal(true)}
              className="btn-primary py-1.5 px-3 text-xs bg-[#00205B] text-white"
            >
              + Delegate Approval Authority
            </button>
          </div>

          <div className="cims-card bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] text-[#00205B] font-bold border-b border-slate-200">
                <tr>
                  <th className="p-3">Delegator</th>
                  <th className="p-3">Delegate Officer</th>
                  <th className="p-3">Start Date</th>
                  <th className="p-3">End Date</th>
                  <th className="p-3">Status</th>

                  <th className="p-3">Reason</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {delegations.map((d) => (
                  <tr key={d.id}>
                    <td className="p-3 font-semibold text-[#00205B]">{d.delegatorId}</td>
                    <td className="p-3 font-semibold">{d.delegateId}</td>
                    <td className="p-3 text-slate-600">{d.startDate}</td>
                    <td className="p-3 text-slate-600">{d.endDate}</td>
                    <td className="p-3">
                      <StatusChip label={d.status} />
                    </td>
                    <td className="p-3 text-slate-600">{d.reason}</td>
                    <td className="p-3 text-right">
                      {d.status === 'Active' && isCurrentUserActor(d.delegatorId) && (
                        <button
                          onClick={() => onRevokeDelegation(d.id)}
                          className="btn-secondary py-0.5 px-2 text-xs text-rose-700 border-rose-200 hover:bg-rose-50"
                        >
                          Revoke
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* Saved Drafts Tab (Always visible; displays "No drafts" when empty) */}
      {activeTab === 'drafts' && (
        <div className="cims-card bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <div className="p-4 border-b border-slate-200 flex items-center justify-between">
            <div>
              <h2 className="text-sm font-bold text-[#00205B]">Saved Registration Drafts</h2>
              <p className="text-xs text-slate-500">
                Saved Collateral and Insurance Policy registrations stored in the database before submission to Approval Workflow
              </p>
            </div>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] text-[#00205B] font-bold border-b border-slate-200">
                <tr>
                  <th className="p-3">Reference</th>
                  <th className="p-3">Type</th>
                  <th className="p-3">Description / Coverage</th>
                  <th className="p-3">Customer / CIF</th>
                  <th className="p-3">Amount (ETB)</th>
                  <th className="p-3">Branch / Segment</th>
                  <th className="p-3">Last Saved</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {myDrafts.length === 0 ? (
                  <tr>
                    <td colSpan={9} className="p-8 text-center text-slate-500 font-medium">
                      No drafts
                    </td>
                  </tr>
                ) : (
                  myDrafts.map((item) => {
                    const cust = (customers || []).find((c) => c.id === item.customerId || c.cif === item.customerId);
                    return (
                      <tr key={`${item.kind}-${item.id}`} className="hover:bg-slate-50">
                        <td className="p-3 font-mono font-bold text-[#00205B]">{item.reference}</td>
                        <td className="p-3">
                          <span className={`px-2 py-0.5 rounded text-[10px] font-bold ${item.kind === 'collateral'
                            ? 'bg-blue-100 text-blue-800'
                            : item.kind === 'link'
                              ? 'bg-amber-100 text-amber-800'
                              : 'bg-emerald-100 text-emerald-800'
                            }`}>
                            {item.typeLabel}
                          </span>
                        </td>
                        <td className="p-3 font-medium text-slate-800 max-w-[240px] truncate" title={item.summary}>
                          {item.summary}
                        </td>
                        <td className="p-3 text-slate-600">
                          {cust ? `${cust.name} (${cust.cif})` : (item.customerId || '—')}
                        </td>
                        <td className="p-3 tabular-nums font-semibold text-slate-800">
                          {formatEtbNumber(item.amount)}
                        </td>
                        <td className="p-3 text-slate-600">
                          <div>{item.branch || '—'}</div>
                          {item.segment && <div className="text-[10px] text-slate-500">{item.segment}</div>}
                        </td>
                        <td className="p-3 text-slate-500">
                          {item.lastSaved ? item.lastSaved.replace('T', ' ').substring(0, 16) : '—'}
                        </td>
                        <td className="p-3">
                          <StatusChip label="Draft" variant="neutral" />
                        </td>
                        <td className="p-3 text-right whitespace-nowrap space-x-2">
                          <button
                            type="button"
                            onClick={() => {
                              if (item.kind === 'collateral' && onEditCollateralDraft) {
                                onEditCollateralDraft(item.raw as Collateral);
                              } else if (item.kind === 'policy' && onEditPolicyDraft) {
                                onEditPolicyDraft(item.raw as InsurancePolicy);
                              } else if (item.kind === 'link' && onEditLinkDraft) {
                                onEditLinkDraft(item.raw as CollateralFacilityLinkDto);
                              }
                            }}
                            className="inline-flex items-center gap-1 px-3 py-1 bg-[#00205B] text-white rounded font-semibold hover:bg-[#0E284E] text-xs cursor-pointer"
                          >
                            <Edit className="w-3.5 h-3.5" />
                            Edit
                          </button>
                          <button
                            type="button"
                            onClick={async () => {
                              if (!(await confirmAction(`Delete saved ${item.typeLabel} draft "${item.reference}"?`))) return;
                              try {
                                if (item.kind === 'collateral') {
                                  await cimsApi.deleteCollateralDraft(item.id);
                                } else if (item.kind === 'policy') {
                                  await cimsApi.deletePolicyDraft(item.id);
                                } else if (item.kind === 'link') {
                                  await cimsApi.deleteLinkDraft(item.id);
                                }
                                if (onReload) await onReload();
                              } catch (err: any) {
                                showNotice(err?.message || 'Unable to delete draft.');
                              }
                            }}
                            className="inline-flex items-center gap-1 px-2.5 py-1 bg-red-50 text-red-700 border border-red-200 rounded font-semibold hover:bg-red-100 text-xs cursor-pointer"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                            Delete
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

      {/* Assigned to You, Approved, Returned, Rejected, and Exceptions Tabs */}
      {(activeTab === 'assigned' || activeTab === 'approved' || activeTab === 'returned' || activeTab === 'rejected' || activeTab === 'exceptions') && (() => {
        const tabMeta: Record<'assigned' | 'approved' | 'returned' | 'rejected' | 'exceptions', { title: string; subtitle: string; rows: WorkflowTask[]; empty: string }> = {
          assigned: {
            title: 'Assigned to You',
            subtitle: 'Requests currently awaiting your review and authorization decision.',
            rows: assignedTasks,
            empty: 'No requests are currently awaiting your approval action.',
          },
          approved: {
            title: 'Approved Requests',
            subtitle: 'Approved transactions where you participated as Maker or Checker.',
            rows: approvedTasks,
            empty: 'No approved requests found.',
          },
          returned: {
            title: 'Returned for Correction',
            subtitle: 'Requests returned by Checkers for maker correction and resubmission.',
            rows: returnedTasks,
            empty: 'No returned requests found.',
          },
          rejected: {
            title: 'Rejected Requests',
            subtitle: 'Requests formally rejected during dual-control review (excludes returned items).',
            rows: rejectedTasks,
            empty: 'No rejected requests found.',
          },
          exceptions: {
            title: 'Exceptions & Policy Waivers',
            subtitle: 'Exception requests within your organizational scope and workflow authorization.',
            rows: exceptionTasks,
            empty: 'No exception requests found within your scope.',
          },
        };
        const currentMeta = tabMeta[activeTab];
        return (
          <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-4 space-y-4">
            <div>
              <h2 className="text-sm font-bold text-[#00205B]">{currentMeta.title}</h2>
              <p className="text-xs text-slate-500">{currentMeta.subtitle}</p>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-[#EFF5FB] text-[#00205B] font-bold border-b border-slate-200">
                  <tr>
                    <th className="p-3">Task ID</th>
                    <th className="p-3">Request Type</th>
                    <th className="p-3">Entity</th>
                    <th className="p-3">Customer Name / CIF</th>
                    <th className="p-3">Collateral / Details</th>
                    <th className="p-3">My Role</th>
                    <th className="p-3">Stage &amp; Approver</th>
                    <th className="p-3">Origin Branch / District</th>
                    <th className="p-3">Status</th>
                    <th className="p-3">Latest Comment</th>
                    <th className="p-3">Submitted At</th>
                    <th className="p-3 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {currentMeta.rows.length === 0 ? (
                    <tr>
                      <td colSpan={12} className="p-6 text-center text-slate-400">
                        {currentMeta.empty}
                      </td>
                    </tr>
                  ) : (
                    currentMeta.rows.map((t) => {
                      const submittedByMe = isMakerSelfTask(t);
                      const ctx = resolveTaskContext(t);
                      const customerName =
                        ctx.customer?.name ||
                        ctx.payload?.customerName ||
                        ctx.payload?.borrowerName ||
                        (ctx.activeLink as any)?.customerName ||
                        (ctx.activeLink as any)?.borrowerName ||
                        (ctx.exception as any)?.customerName ||
                        '—';
                      const customerCif =
                        ctx.customer?.cif ||
                        ctx.payload?.customerCif ||
                        ctx.payload?.borrowerCif ||
                        (ctx.activeLink as any)?.customerCif ||
                        (ctx.activeLink as any)?.borrowerCif ||
                        ctx.exception?.customerCif ||
                        ctx.customer?.id ||
                        ctx.payload?.customerId ||
                        ctx.activeLink?.customerId ||
                        ctx.collateral?.customerId ||
                        '';
                      const desc =
                        ctx.collateral?.description ||
                        ctx.payload?.collateralDescription ||
                        ctx.payload?.description ||
                        ctx.exception?.description ||
                        (ctx.taskFacilities[0] ? `${ctx.taskFacilities[0].loanReference || ctx.taskFacilities[0].id}` : '') ||
                        '—';
                      const latestComment =
                        t.approvalHistory && t.approvalHistory.length > 0
                          ? t.approvalHistory[t.approvalHistory.length - 1]?.comments
                          : t.remarks;
                      return (
                        <tr
                          key={t.id}
                          onClick={() => {
                            setSelectedTask(t);
                            setCheckerRemarks('');
                            setDecisionError(null);
                            setPersistedOutcome(null);
                            setShowDetailScreen(true);
                          }}
                          className="hover:bg-slate-50 cursor-pointer"
                        >
                          <td className="p-3 font-medium text-[#00205B]">{ctx.collateral?.code || ctx.policy?.policyNumber || ctx.customer?.cif || ctx.taskFacilities?.[0]?.loanReference || t.entityId}</td>
                          <td className="p-3 font-semibold">{formatActionType(t.actionType)}</td>
                          <td className="p-3 text-slate-600">
                            {formatEntityTypeLabel(t.entityType)}: {ctx.collateral?.code || ctx.policy?.policyNumber || t.entityId}
                          </td>
                          <td className="p-3">
                            <div className="font-semibold text-[#00205B]">{customerName}</div>
                            {customerCif && <div className="text-[10px] text-slate-500 font-mono">CIF: {customerCif}</div>}
                          </td>
                          <td className="p-3 text-slate-600 max-w-[220px] truncate" title={desc}>
                            {desc}
                          </td>
                          <td className="p-3">
                            <span className={`px-2 py-0.5 rounded text-[10px] font-bold ${submittedByMe ? 'bg-blue-100 text-blue-800' : 'bg-purple-100 text-purple-800'}`}>
                              {submittedByMe ? 'Maker' : 'Checker'}
                            </span>
                          </td>
                          <td className="p-3">
                            <div className="font-bold text-[#00205B] flex items-center gap-1.5 flex-wrap">
                              <span>{t.currentStep || `Stage ${t.currentStageOrder || 1} of ${t.totalStages || 1}`}</span>
                              {t.requiresEsgReview && (
                                <span className="px-1.5 py-0.5 rounded bg-teal-100 text-teal-900 text-[9px] font-bold">
                                  ESG
                                </span>
                              )}
                            </div>
                            <div className="text-[10px] text-slate-600">
                              {formatRoleLabel(t.candidateRole)}{t.assignedApproverName ? ` • ${t.assignedApproverName}` : ''}
                            </div>
                          </td>
                          <td className="p-3 text-slate-600">
                            <div>{t.originBranch || '—'}</div>
                            {t.originDistrict && <div className="text-[10px] text-slate-500">{t.originDistrict}</div>}
                          </td>
                          <td className="p-3">
                            <StatusChip
                              label={t.status === 'Returned' ? 'Returned (Editable)' : t.status}
                              variant={
                                t.status === 'Approved'
                                  ? 'success'
                                  : t.status === 'Rejected'
                                    ? 'danger'
                                    : t.status === 'Returned'
                                      ? 'warning'
                                      : 'neutral'
                              }
                            />
                          </td>
                          <td className="p-3 text-slate-600 max-w-[220px] truncate" title={latestComment || ''}>
                            {latestComment || '—'}
                          </td>
                          <td className="p-3 text-slate-500">{t.submittedAt?.replace('T', ' ').substring(0, 16)}</td>
                          <td className="p-3 text-right space-x-2 whitespace-nowrap" onClick={(e) => e.stopPropagation()}>
                            <button
                              onClick={() => {
                                setSelectedTask(t);
                                setCheckerRemarks('');
                                setDecisionError(null);
                                setPersistedOutcome(null);
                                setShowDetailScreen(true);
                              }}
                              className="text-[#00205B] hover:underline font-semibold"
                            >
                              {activeTab === 'assigned' ? 'Inspect & Act' : 'Inspect'}
                            </button>
                            {canEditReturnedTask(t) && (
                              <button
                                onClick={() => handleOpenReturnedTaskForEdit(t)}
                                className="inline-flex items-center gap-1 px-2.5 py-1 bg-[#00205B] text-white rounded text-xs font-semibold hover:bg-[#0E284E]"
                              >
                                <Edit className="w-3 h-3" />
                                Edit Request
                              </button>
                            )}
                            {t.status === 'Returned' && submittedByMe && (
                              <button
                                onClick={async () => {
                                  await onResubmitTask(t.id);
                                  if (onReload) await onReload();
                                }}
                                className="btn-primary py-1 px-2.5 text-xs bg-amber-600 hover:bg-amber-700"
                              >
                                Resubmit
                              </button>
                            )}
                            {t.status === 'Rejected' && (t.entityType === 'Collateral' || t.entityType === 'Insurance Policy' || t.entityType === 'InsurancePolicy') && !isReadOnlyUser(currentUser) && (
                              <button
                                type="button"
                                onClick={async () => {
                                  if (!(await confirmAction(`Delete rejected ${t.entityType} registration (${ctx.collateral?.code || ctx.policy?.policyNumber || t.entityId})? Audit history will remain preserved.`))) return;
                                  try {
                                    if (t.entityType === 'Collateral') {
                                      await cimsApi.deleteRejectedCollateral(t.entityId);
                                    } else {
                                      await cimsApi.deleteRejectedPolicy(t.entityId);
                                    }
                                    if (onReload) await onReload();
                                  } catch (err: any) {
                                    showNotice(err?.message || 'Unable to delete rejected registration.');
                                  }
                                }}
                                className="inline-flex items-center gap-1 py-1 px-2.5 text-xs bg-red-50 text-red-700 border border-red-200 hover:bg-red-100 rounded font-semibold"
                              >
                                <Trash2 className="w-3 h-3" />
                                Delete Rejected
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
          </div>
        );
      })()}

      {/* ============================================================== */}
      {/* APPROVAL DETAIL SCREEN (§Requirement 1, 3, 4, 5, 6)           */}
      {/* ============================================================== */}
      {showDetailScreen && selectedTask && selectedContext && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-sm flex justify-center items-center z-50 p-4 sm:p-6 overflow-y-auto">
          <div className="bg-white w-full max-w-5xl rounded-2xl shadow-2xl flex flex-col max-h-[92vh] overflow-hidden border border-slate-200 text-xs my-auto animate-in fade-in zoom-in duration-150">
            {/* Top Detail Header Bar (§Requirement 1) */}
            <div className="p-5 bg-[#00205B] text-white flex justify-between items-start shrink-0 border-b border-blue-900">
              <div className="flex items-start gap-4">
                <div className="w-11 h-11 rounded-xl bg-blue-900/60 border border-blue-400/30 flex items-center justify-center text-white shrink-0">
                  <ShieldCheck className="w-6 h-6 text-blue-300" />
                </div>
                <div>
                  <div className="flex items-center gap-3 flex-wrap">
                    <span className="font-mono text-sm font-bold bg-blue-950/80 px-2.5 py-0.5 rounded border border-blue-800 text-blue-200">
                      {selectedTask.id}
                    </span>
                    <h2 className="text-base font-bold text-white">
                      {formatActionType(selectedTask.actionType)}
                    </h2>
                    <StatusChip label={selectedTask.status} />
                    {selectedTask.priority === 'High' && (
                      <span className="px-2 py-0.5 rounded bg-rose-500/20 text-rose-200 border border-rose-500 text-[10px] font-bold">
                        HIGH PRIORITY
                      </span>
                    )}
                  </div>

                  <div className="text-xs text-blue-200 mt-2 flex flex-wrap gap-x-5 gap-y-1">
                    <span>
                      Customer:{' '}
                      <strong className="text-white">
                        {selectedContext.customer?.name || selectedContext.payload?.customerName || selectedContext.payload?.borrowerName || (selectedContext.activeLink as any)?.customerName || 'N/A'}
                      </strong>{' '}
                      (CIF: {selectedContext.customer?.cif || selectedContext.payload?.customerCif || selectedContext.payload?.borrowerCif || (selectedContext.activeLink as any)?.customerCif || selectedContext.payload?.customerId || 'N/A'})
                    </span>
                    <span>
                      Branch: <strong className="text-white">{selectedContext.branchName}</strong>
                    </span>
                    <span>
                      Maker:{' '}
                      <strong className="text-white">
                        {selectedContext.makerUser?.name || selectedTask.makerId}
                      </strong>
                    </span>
                    <span>
                      Submitted:{' '}
                      <strong className="text-white">
                        {selectedTask.submittedAt?.replace('T', ' ').substring(0, 16)}
                      </strong>
                    </span>
                    <span>
                      Waiting:{' '}
                      <strong className="text-amber-300">
                        {getWaitingTimeInfo(selectedTask.submittedAt).text}
                      </strong>
                    </span>
                  </div>
                </div>
              </div>

              <button
                onClick={() => {
                  setShowDetailScreen(false);
                  setSelectedTask(null);
                  setPersistedOutcome(null);
                }}
                className="w-8 h-8 rounded-lg bg-white/10 hover:bg-white/20 text-white flex items-center justify-center transition"
                title="Close Screen"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {/* Scrollable Dossier Content */}
            <div className="p-6 overflow-y-auto flex-1 space-y-6 bg-slate-50">
              {/* Persisted Outcome Alert */}
              {persistedOutcome && (
                <div
                  className={`p-4 rounded-xl border flex items-center gap-3 ${persistedOutcome.type === 'success'
                    ? 'bg-emerald-50 border-emerald-300 text-emerald-900'
                    : 'bg-rose-50 border-rose-300 text-rose-900'
                    }`}
                >
                  {persistedOutcome.type === 'success' ? (
                    <CheckCircle2 className="w-5 h-5 text-emerald-600 shrink-0" />
                  ) : (
                    <AlertCircle className="w-5 h-5 text-rose-600 shrink-0" />
                  )}
                  <div className="flex-1 font-semibold">{persistedOutcome.message}</div>
                </div>
              )}

              {/* Segregation of Duties Warning (If Maker == Checker) */}
              {isSelectedTaskMakerSelf && (
                <div className="p-4 bg-amber-50 border-2 border-amber-400 rounded-xl text-amber-900 flex items-start gap-3 shadow-sm">
                  <ShieldAlert className="w-5 h-5 text-amber-700 shrink-0 mt-0.5" />
                  <div>
                    <div className="font-bold text-xs uppercase tracking-wider text-amber-900">
                      Segregation of Duties Enforced
                    </div>
                    <p className="text-xs mt-1 text-amber-800 leading-relaxed">
                      You initiated this request as <strong>Maker ({selectedTask.makerId})</strong>. Under banking dual-control regulations and NBE compliance directives, you are strictly prohibited from self-authorizing your own transactions. An independent checker (such as a Branch Manager or Collateral Checker) must review and authorize this submission.
                    </p>
                  </div>
                </div>
              )}

              {/* ESG Risk Review Stage & Preserved Checker Info (#4) */}
              {(selectedTask.requiresEsgReview || (selectedTask.esgReviewStatus && selectedTask.esgReviewStatus !== 'NOT_REQUIRED')) && (
                <div className="p-4 bg-teal-50/80 border border-teal-300 rounded-xl text-teal-950 space-y-2 shadow-2xs">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2 font-bold text-xs text-teal-900">
                      <Shield className="w-4 h-4 text-teal-700" />
                      <span>ESG Risk Review (Risk Department)</span>
                    </div>
                    <StatusChip label={selectedTask.esgReviewStatus || 'PENDING_RISK_REVIEW'} />
                  </div>
                  <div className="grid grid-cols-1 md:grid-cols-3 gap-2 text-[11px]">
                    <div>
                      <span className="text-slate-600">Current Stage / Reviewer:</span>{' '}
                      <strong>
                        {selectedTask.esgReviewStatus === 'PENDING_RISK_REVIEW'
                          ? (selectedTask.assignedApproverName || selectedTask.candidateUserId || 'RISK Department')
                          : (selectedTask.esgReviewedBy || 'Risk Reviewer')}
                      </strong>
                    </div>
                    <div>
                      <span className="text-slate-600">Preserved Normal Checker:</span>{' '}
                      <strong>
                        {selectedTask.preservedCheckerName || selectedTask.preservedCheckerUserId || selectedTask.preservedCheckerRole || 'Assigned Workflow Checker'}
                      </strong>
                    </div>
                    {selectedTask.esgReviewedAt && (
                      <div>
                        <span className="text-slate-600">Risk Decision Time:</span>{' '}
                        <strong>{selectedTask.esgReviewedAt.replace('T', ' ').substring(0, 16)}</strong>
                      </div>
                    )}
                  </div>
                  {selectedTask.esgReviewComments && (
                    <div className="text-[11px] bg-white/80 p-2 rounded border border-teal-200">
                      <strong>Risk Review Comments:</strong> {selectedTask.esgReviewComments}
                    </div>
                  )}
                </div>
              )}

              {/* SECTION 1: Customer, Loan, and Collateral Dossier (§Requirement 1 & 4) */}
              <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                {/* Customer Details Card */}
                <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm space-y-2">
                  <div className="flex items-center gap-2 text-[#00205B] font-bold pb-2 border-b border-slate-100">
                    <Building className="w-4 h-4 text-blue-700" />
                    <span>Customer Details</span>
                  </div>
                  <div className="space-y-1.5 text-xs">
                    <div>
                      <span className="text-slate-500">Legal Name:</span>{' '}
                      <span className="font-bold text-slate-800">
                        {selectedContext.customer?.name || selectedContext.payload?.customerName || 'N/A'}
                      </span>
                    </div>
                    <div>
                      <span className="text-slate-500">CIF / ID:</span>{' '}
                      <span className="font-mono font-semibold text-slate-800">
                        {selectedContext.customer?.cif || selectedContext.payload?.customerId || 'N/A'}
                      </span>
                    </div>
                    <div>
                      <span className="text-slate-500">Segment:</span>{' '}
                      <span className="text-slate-700">
                        {selectedContext.customer?.segment || 'Retail & Commercial'}
                      </span>
                    </div>
                    <div>
                      <span className="text-slate-500">Risk Category:</span>{' '}
                      <span className="font-semibold text-slate-800">
                        {selectedContext.customer?.riskRating || 'Standard'}
                      </span>
                    </div>
                    {/* Third-Party Legal Owner Badge if applicable */}
                    {selectedContext.collateral?.ownerType === 'Third-party-owned' && selectedContext.collateral?.owners?.[0] && (
                      <div className="pt-1.5 border-t border-slate-100 text-[11px]">
                        <span className="text-amber-800 font-semibold">Third-Party Legal Pledgor:</span>{' '}
                        <span className="font-bold text-slate-900">{selectedContext.collateral.owners[0].name}</span>
                        <div className="text-slate-500">
                          Relationship: {selectedContext.collateral.owners[0].relationshipToBorrower || 'Guarantor'}
                        </div>
                      </div>
                    )}
                  </div>
                </div>

                {/* Loan & Facility Card */}
                <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm space-y-2">
                  <div className="flex items-center justify-between pb-2 border-b border-slate-100">
                    <div className="flex items-center gap-2 text-[#00205B] font-bold">
                      <DollarSign className="w-4 h-4 text-emerald-700" />
                      <span>Linked Credit Facility</span>
                    </div>
                    {selectedContext.taskFacilities.length > 1 && (
                      <span className="text-[10px] bg-slate-100 text-slate-700 px-1.5 py-0.5 rounded font-semibold">
                        {selectedContext.taskFacilities.length} Linked Facilities
                      </span>
                    )}
                  </div>
                  {selectedContext.taskFacilities.length > 0 ? (
                    <div className="space-y-1.5 text-xs">
                      <div>
                        <span className="text-slate-500">Facility ID:</span>{' '}
                        <span className="font-mono font-bold text-slate-800">
                          {selectedContext.taskFacilities[0].loanReference || selectedContext.taskFacilities[0].lineCode || selectedContext.taskFacilities[0].id}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Facility Type:</span>{' '}
                        <span className="text-slate-700">
                          {selectedContext.taskFacilities[0].facilityType || 'Term Loan'}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Sanctioned Limit:</span>{' '}
                        <span className="font-semibold text-slate-800">
                          ETB {formatEtbNumber(Number(selectedContext.taskFacilities[0].approvedLimit || 0))}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Outstanding Balance:</span>{' '}
                        <span className="font-bold text-rose-700">
                          ETB {formatEtbNumber(Number(selectedContext.taskFacilities[0].outstandingBalance || 0))}
                        </span>
                      </div>
                      {selectedContext.taskFacilities.length > 1 && (
                        <div className="pt-1 text-[11px] text-slate-500 border-t border-slate-100">
                          Total Aggregate Exposure: <strong className="text-rose-700">ETB {formatEtbNumber(selectedContext.taskFacilities.reduce((sum, f) => sum + Number(f.outstandingBalance || 0), 0))}</strong>
                        </div>
                      )}
                    </div>
                  ) : (
                    <div className="text-slate-400 py-2">No linked credit facilities for this asset.</div>
                  )}
                </div>

                {/* Collateral Asset Card */}
                <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm space-y-2">
                  <div className="flex items-center justify-between pb-2 border-b border-slate-100">
                    <div className="flex items-center gap-2 text-[#00205B] font-bold">
                      <Layers className="w-4 h-4 text-indigo-700" />
                      <span>Collateral Security</span>
                    </div>
                    {selectedContext.collateral && (
                      <span className={`text-[10px] font-bold px-1.5 py-0.5 rounded ${selectedContext.collateral.ownerType === 'Third-party-owned'
                        ? 'bg-amber-100 text-amber-800'
                        : selectedContext.collateral.ownerType === 'Jointly-owned'
                          ? 'bg-purple-100 text-purple-800'
                          : 'bg-blue-100 text-blue-800'
                        }`}>
                        {selectedContext.collateral.ownerType || 'Borrower-owned'}
                      </span>
                    )}
                  </div>
                  {selectedContext.collateral ? (
                    <div className="space-y-1.5 text-xs">
                      <div>
                        <span className="text-slate-500">Collateral ID:</span>{' '}
                        <span className="font-mono font-bold text-slate-800">
                          {selectedContext.collateral.code || selectedContext.collateral.id}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Asset Type:</span>{' '}
                        <span className="text-slate-700">
                          {selectedContext.collateral.category} - {selectedContext.collateral.type}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Security Rank:</span>{' '}
                        <span className={`font-bold ${selectedContext.collateral.collateralRank === '2nd' ? 'text-purple-700' : 'text-[#00205B]'}`}>
                          {selectedContext.collateral.collateralRank === '2nd'
                            ? '2nd-Degree (External 1st Degree)'
                            : '1st-Degree (Dashen Bank)'}
                        </span>
                      </div>
                      <div>
                        <span className="text-slate-500">Market Value / NSV:</span>{' '}
                        <span className="font-bold text-[#00205B]">
                          ETB {formatEtbNumber(Number(selectedContext.collateral.valuationAmount || (selectedContext.collateral as any).marketValue || 0))}
                        </span>
                        <span className="text-slate-500 text-[11px] block">
                          Net Security Value: <strong className="text-emerald-700">ETB {formatEtbNumber(Number(selectedContext.collateral.nsv || (selectedContext.collateral.valuationAmount ? selectedContext.collateral.valuationAmount * (1 - (selectedContext.collateral.haircut || 0) / 100) : 0)))}</strong> (Haircut: {selectedContext.collateral.haircut || 0}%)
                        </span>
                        {selectedContext.collateral.valuationDate && (
                          <span className="text-slate-500 text-[11px] block">
                            Valuation Date: <strong>{selectedContext.collateral.valuationDate}</strong>
                          </span>
                        )}
                      </div>
                      <div>
                        <span className="text-slate-500">Legal Owner:</span>{' '}
                        <span className="font-semibold text-slate-800">
                          {(selectedContext.collateral.owners && selectedContext.collateral.owners.length > 0 && selectedContext.collateral.owners.map(o => o.name).join(', ')) ||
                            (selectedContext.collateral as any).legalOwnerNames ||
                            selectedContext.customer?.name ||
                            'Borrower'}
                        </span>
                      </div>
                    </div>
                  ) : (
                    <div className="text-slate-400 py-2">No collateral asset mapped directly.</div>
                  )}
                </div>
              </div>

              {/* SECTION 2: Dynamic Information According to Request Type (§Requirement 4) */}
              <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-4">
                <div className="flex items-center gap-2 text-sm font-bold text-[#00205B] border-b border-slate-100 pb-2">
                  <FileSpreadsheet className="w-4 h-4 text-blue-700" />
                  <span>Request Specific Information & Changes</span>
                </div>

                {/* Case A: Policy Renewal */}
                {(selectedTask.actionType?.includes('RENEW') || selectedContext.payload?.previousExpiryDate) && (
                  <div className="space-y-3">
                    <div className="p-3 bg-blue-50 border border-blue-200 rounded-lg text-xs text-blue-900 flex items-center gap-2">
                      <Info className="w-4 h-4 text-blue-700 shrink-0" />
                      <span>
                        <strong>Policy Renewal Comparison:</strong> Review proposed renewal terms versus expiring policy schedule.
                      </span>
                    </div>

                    <div className="overflow-x-auto">
                      <table className="w-full text-left text-xs border border-slate-200 rounded-lg overflow-hidden">
                        <thead className="bg-[#EFF5FB] text-[#00205B] font-bold">
                          <tr>
                            <th className="p-2.5">Attribute</th>
                            <th className="p-2.5">Expiring / Preceding Policy</th>
                            <th className="p-2.5">Proposed Renewal Policy</th>
                            <th className="p-2.5">Variance / Status</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-200">
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Policy Expiration Date</td>
                            <td className="p-2.5 font-mono text-slate-700">
                              {selectedContext.payload?.previousExpiryDate || selectedContext.previousPolicy?.expiryDate || selectedContext.policy?.expiryDate || 'N/A'}
                            </td>
                            <td className="p-2.5 font-mono font-bold text-emerald-700">
                              {selectedContext.payload?.newExpiryDate || selectedContext.payload?.expiryDate || selectedContext.policy?.expiryDate || 'N/A'}
                            </td>
                            <td className="p-2.5 text-emerald-700 font-semibold">
                              {selectedContext.payload?.newExpiryDate && (selectedContext.payload?.previousExpiryDate || selectedContext.previousPolicy?.expiryDate)
                                ? 'Tenor Extended'
                                : 'Scheduled Renewal'}
                            </td>
                          </tr>
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Sum Insured</td>
                            <td className="p-2.5 font-semibold text-slate-700">
                              ETB {formatEtbNumber(Number(selectedContext.payload?.previousSumInsured || selectedContext.previousPolicy?.insuredAmount || selectedContext.policy?.insuredAmount || 0))}
                            </td>
                            <td className="p-2.5 font-bold text-[#00205B]">
                              ETB {formatEtbNumber(Number(selectedContext.payload?.newSumInsured || selectedContext.payload?.sumInsured || selectedContext.policy?.insuredAmount || 0))}
                            </td>
                            <td className="p-2.5 text-slate-700">
                              {Number(selectedContext.payload?.newSumInsured || selectedContext.payload?.sumInsured || selectedContext.policy?.insuredAmount || 0) >=
                                Number(selectedContext.payload?.previousSumInsured || selectedContext.previousPolicy?.insuredAmount || selectedContext.policy?.insuredAmount || 0)
                                ? 'Maintained / Enhanced'
                                : 'Reduced Coverage'}
                            </td>
                          </tr>
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Annual Premium</td>
                            <td className="p-2.5 text-slate-700">
                              ETB {formatEtbNumber(Number(selectedContext.payload?.previousPremium || selectedContext.previousPolicy?.premium || 0))}
                            </td>
                            <td className="p-2.5 font-bold text-[#00205B]">
                              ETB {formatEtbNumber(Number(selectedContext.payload?.newPremium || selectedContext.payload?.premium || selectedContext.policy?.premium || 0))}
                            </td>
                            <td className="p-2.5 text-slate-700">Standard Scheduled</td>
                          </tr>
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Underwriting Insurer</td>
                            <td className="p-2.5 text-slate-700">
                              {selectedContext.payload?.previousInsurer || selectedContext.previousPolicy?.insurerName || selectedContext.policy?.insurerName || 'N/A'}
                            </td>
                            <td className="p-2.5 font-semibold text-slate-900">
                              {selectedContext.payload?.newInsurer || selectedContext.policy?.insurerName || 'N/A'}
                            </td>
                            <td className="p-2.5 text-emerald-700 font-semibold">Approved Insurer</td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}

                {/* Case B: Policy Amendment (Before vs After Diff) */}
                {(selectedTask.actionType?.includes('AMEND') || selectedTask.actionType?.includes('DIFF')) &&
                  !selectedTask.actionType?.includes('COLLATERAL') && (() => {
                    const prevSnap = selectedContext.payload?.previousPolicy || {};
                    const nextSnap = selectedContext.payload?.proposedAmendment || {};
                    const oldAmt = Number(selectedContext.payload?.oldSumInsured ?? prevSnap.insuredAmount ?? selectedContext.policy?.insuredAmount ?? 0);
                    const newAmt = Number(selectedContext.payload?.newSumInsured ?? nextSnap.insuredAmount ?? selectedContext.payload?.sumInsured ?? selectedContext.policy?.insuredAmount ?? 0);
                    const oldIns = selectedContext.payload?.oldInsurer || prevSnap.insurerName || selectedContext.policy?.insurerName || 'N/A';
                    const newIns = selectedContext.payload?.newInsurer || nextSnap.insurerName || selectedContext.policy?.insurerName || 'N/A';
                    const oldCov = selectedContext.payload?.oldCoverageType || prevSnap.coverageType || selectedContext.policy?.coverageType || 'N/A';
                    const newCov = selectedContext.payload?.newCoverageType || nextSnap.coverageType || selectedContext.policy?.coverageType || 'N/A';
                    const oldPrem = Number(selectedContext.payload?.oldPremium ?? prevSnap.premium ?? selectedContext.policy?.premium ?? 0);
                    const newPrem = Number(selectedContext.payload?.newPremium ?? nextSnap.premium ?? selectedContext.payload?.premium ?? selectedContext.policy?.premium ?? 0);
                    const oldExp = selectedContext.payload?.oldExpiry || prevSnap.expiryDate || selectedContext.policy?.expiryDate || 'N/A';
                    const newExp = selectedContext.payload?.newExpiry || nextSnap.expiryDate || selectedContext.policy?.expiryDate || 'N/A';
                    const baseVer = Number(prevSnap.version ?? selectedContext.policy?.version ?? 1);
                    const nextVer = Number(nextSnap.version ?? (baseVer + 1));
                    return (
                      <div className="space-y-3">
                        <div className="p-3 bg-amber-50 border border-amber-200 rounded-lg text-xs text-amber-900 flex items-center justify-between">
                          <div className="flex items-center gap-2">
                            <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0" />
                            <span>
                              <strong>Policy Amendment Diff:</strong> Maker submitted modifications for policy {selectedContext.policy?.policyNumber || selectedTask.entityId}.
                            </span>
                          </div>
                          <span className="font-bold bg-amber-200 text-amber-900 px-2 py-0.5 rounded text-[10px]">
                            Version v{baseVer} &rarr; v{nextVer}
                          </span>
                        </div>

                        <div className="overflow-x-auto">
                          <table className="w-full text-left text-xs border border-slate-200 rounded-lg overflow-hidden">
                            <thead className="bg-[#EFF5FB] text-[#00205B] font-bold">
                              <tr>
                                <th className="p-2.5">Policy Attribute</th>
                                <th className="p-2.5">Preceding Baseline (Authorized)</th>
                                <th className="p-2.5">Proposed Amendment</th>
                                <th className="p-2.5">Variance Status</th>
                              </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-200">
                              <tr>
                                <td className="p-2.5 font-semibold text-slate-600">Sum Insured</td>
                                <td className="p-2.5 font-mono text-slate-700">
                                  ETB {formatEtbNumber(oldAmt)}
                                </td>
                                <td className="p-2.5 font-mono font-bold text-emerald-700">
                                  ETB {formatEtbNumber(newAmt)}
                                </td>
                                <td className="p-2.5 text-slate-700 font-semibold">
                                  {Math.abs(newAmt - oldAmt) > 0.01 ? 'Modified' : 'Unchanged'}
                                </td>
                              </tr>
                              <tr>
                                <td className="p-2.5 font-semibold text-slate-600">Underwriting Insurer</td>
                                <td className="p-2.5 text-slate-700">{oldIns}</td>
                                <td className="p-2.5 font-bold text-[#00205B]">{newIns}</td>
                                <td className="p-2.5 text-slate-700">
                                  {newIns !== oldIns ? 'Insurer Changed' : 'Unchanged'}
                                </td>
                              </tr>
                              <tr>
                                <td className="p-2.5 font-semibold text-slate-600">Coverage Type</td>
                                <td className="p-2.5 text-slate-700">{oldCov}</td>
                                <td className="p-2.5 font-bold text-[#00205B]">{newCov}</td>
                                <td className="p-2.5 text-slate-700">
                                  {newCov !== oldCov ? 'Scope Amended' : 'Unchanged'}
                                </td>
                              </tr>
                              <tr>
                                <td className="p-2.5 font-semibold text-slate-600">Annual Premium</td>
                                <td className="p-2.5 font-mono text-slate-700">
                                  ETB {formatEtbNumber(oldPrem)}
                                </td>
                                <td className="p-2.5 font-mono font-bold text-emerald-700">
                                  ETB {formatEtbNumber(newPrem)}
                                </td>
                                <td className="p-2.5 text-slate-700">
                                  {Math.abs(newPrem - oldPrem) > 0.01 ? 'Premium Adjusted' : 'Unchanged'}
                                </td>
                              </tr>
                              <tr>
                                <td className="p-2.5 font-semibold text-slate-600">Policy Expiration</td>
                                <td className="p-2.5 font-mono text-slate-700">{oldExp}</td>
                                <td className="p-2.5 font-mono font-bold text-emerald-700">{newExp}</td>
                                <td className="p-2.5 text-slate-700">
                                  {newExp !== oldExp ? 'Horizon Adjusted' : 'Unchanged'}
                                </td>
                              </tr>
                            </tbody>
                          </table>
                        </div>
                      </div>
                    );
                  })()}

                {/* Case C: Exception Override Request */}
                {selectedTask.actionType === 'APPROVE_EXCEPTION' && (
                  <div className="space-y-3">
                    <div className="p-3.5 bg-amber-50 border border-amber-300 rounded-xl space-y-2">
                      <div className="flex items-center justify-between">
                        <div className="flex items-center gap-2 text-amber-900 font-bold text-xs">
                          <ShieldAlert className="w-4 h-4 text-amber-700" />
                          <span>Credit Validation Override Request: {selectedContext.exception?.exceptionType || selectedContext.payload?.exceptionType || 'Policy Exception'}</span>
                        </div>
                        <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-amber-200 text-amber-900 border border-amber-300">
                          Severity: {selectedContext.exception?.severity || selectedContext.payload?.severity || 'HIGH'}
                        </span>
                      </div>
                      <div className="text-xs text-amber-950 font-medium">
                        Failed Requirement: <span className="font-bold text-rose-700">{selectedContext.exception?.failedRequirement || selectedContext.payload?.failedRequirement || 'Mandatory Validation Rule'}</span>
                      </div>
                    </div>

                    <div className="p-3.5 bg-slate-50 border border-slate-200 rounded-xl space-y-2 text-xs">
                      <div className="font-bold text-[#00205B]">Maker RO Justification & Mitigating Factors:</div>
                      <div className="p-2.5 bg-white border border-slate-200 rounded-lg text-slate-800 italic">
                        "{selectedContext.exception?.reason || selectedContext.payload?.reason || selectedTask.remarks || 'No justification provided.'}"
                      </div>
                      {(selectedContext.exception?.comments || selectedContext.payload?.comments) && (
                        <div className="text-slate-600 mt-1">
                          <strong>Additional Notes:</strong> {selectedContext.exception?.comments || selectedContext.payload?.comments}
                        </div>
                      )}
                      {(selectedContext.exception?.evidenceDocument || selectedContext.payload?.evidenceDocument) && (
                        <div className="text-slate-600 mt-1 flex items-center gap-1.5">
                          <Paperclip className="w-3.5 h-3.5 text-blue-600" />
                          <span>Attached Memo / Approval Evidence: <strong>{selectedContext.exception?.evidenceDocument || selectedContext.payload?.evidenceDocument}</strong></span>
                        </div>
                      )}
                    </div>
                  </div>
                )}

                {/* Case D: Collateral-to-Loan Link / Allocation */}
                {(selectedTask.actionType?.includes('LINK') ||
                  selectedTask.entityType?.includes('Link') ||
                  selectedTask.actionType?.includes('ALLOCATION') ||
                  Boolean(selectedContext.activeLink)) && (
                    <div className="space-y-4">
                      <div className="p-3 bg-blue-50 border border-blue-200 rounded-lg text-xs text-blue-900 flex items-center gap-2">
                        <Layers className="w-4 h-4 text-blue-700 shrink-0" />
                        <span>
                          <strong>Facility Collateral Allocation Proposal:</strong> Review proposed security pledge against collateral capacity and borrower line.
                        </span>
                      </div>

                      <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
                        <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                          <div className="text-slate-500">Proposed Allocation</div>
                          <div className="font-bold text-[#00205B] mt-1 text-sm">
                            ETB {formatEtbNumber(Number(selectedContext.activeLink?.allocatedAmount || selectedContext.payload?.allocatedAmount || selectedContext.payload?.amount || 0))}
                          </div>
                        </div>
                        <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                          <div className="text-slate-500">Linkage Type</div>
                          <div className="font-bold text-slate-800 mt-1">
                            {selectedContext.activeLink?.linkageType || selectedContext.payload?.linkageType || 'Primary'}
                          </div>
                        </div>
                        <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                          <div className="text-slate-500">Collateral Net Security Value</div>
                          <div className="font-bold text-slate-800 mt-1">
                            ETB {formatEtbNumber(Number(selectedContext.collateral?.nsv || (selectedContext.collateral?.valuationAmount ? selectedContext.collateral.valuationAmount * (1 - (selectedContext.collateral.haircut || 0) / 100) : 0)))}
                          </div>
                        </div>
                        <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                          <div className="text-slate-500">Target Credit Facility</div>
                          <div className="font-mono font-bold text-slate-800 mt-1">
                            {selectedContext.taskFacilities[0]?.loanReference || selectedContext.taskFacilities[0]?.lineCode || selectedContext.payload?.facilityId || 'Facility'}
                          </div>
                        </div>
                      </div>

                      {/* Third-Party Collateral Pledge Context */}
                      {(selectedContext.collateral?.ownerType === 'Third-party-owned' ||
                        (selectedContext.collateral?.customerId && selectedContext.taskFacilities[0]?.customerId && selectedContext.collateral.customerId !== selectedContext.taskFacilities[0].customerId)) && (
                          <div className="p-3.5 bg-amber-50/70 border border-amber-300 rounded-xl space-y-2 text-xs">
                            <div className="flex items-center gap-2 font-bold text-amber-900">
                              <ShieldAlert className="w-4 h-4 text-amber-700" />
                              <span>Third-Party Collateral Pledge Underwriting Context</span>
                            </div>
                            <div className="grid grid-cols-1 md:grid-cols-3 gap-2 bg-white/90 p-2.5 rounded-lg border border-amber-200">
                              <div>
                                <span className="text-slate-500 text-[11px] block">Legal Owner (Pledgor)</span>
                                <span className="font-bold text-slate-900">
                                  {selectedContext.collateral?.owners?.[0]?.name || (selectedContext.collateral as any)?.legalOwnerNames || 'Third-Party Pledgor'}
                                </span>
                              </div>
                              <div>
                                <span className="text-slate-500 text-[11px] block">Borrower Legal Entity</span>
                                <span className="font-bold text-slate-900">
                                  {selectedContext.customer?.name || selectedContext.payload?.borrowerName || 'Borrower'}
                                </span>
                              </div>
                              <div>
                                <span className="text-slate-500 text-[11px] block">Relationship to Borrower</span>
                                <span className="font-semibold text-emerald-800">
                                  {selectedContext.collateral?.owners?.[0]?.relationshipToBorrower || selectedContext.payload?.relationshipToBorrower || 'Verified Guarantor'}
                                </span>
                              </div>
                            </div>
                          </div>
                        )}
                    </div>
                  )}

                {/* Case E: Collateral Release */}
                {selectedTask.actionType?.includes('RELEASE') && (
                  <div className="space-y-3">
                    <div className="p-3.5 bg-amber-50 border border-amber-300 rounded-xl space-y-2 text-xs">
                      <div className="flex items-center gap-2 text-amber-900 font-bold">
                        <AlertTriangle className="w-4 h-4 text-amber-700" />
                        <span>Collateral Legal Release & Lien Discharge Request</span>
                      </div>
                      <div className="text-slate-800">
                        Collateral Asset: <strong className="text-[#00205B]">{selectedContext.collateral?.code || selectedContext.collateral?.id}</strong> ({selectedContext.collateral?.type}) | Valuation: ETB {formatEtbNumber(Number(selectedContext.collateral?.valuationAmount || 0))}
                      </div>
                      <div className="text-slate-700 italic bg-white p-2.5 rounded-lg border border-amber-200">
                        Maker Release Reason: "{selectedContext.payload?.reason || selectedTask.remarks || 'Full liquidation of facilities'}"
                      </div>
                    </div>
                  </div>
                )}

                {/* Case F: Collateral Registration / Amendment */}
                {(selectedTask.actionType?.includes('COLLATERAL_REGISTRATION') ||
                  selectedTask.actionType?.includes('COLLATERAL_AMENDMENT') ||
                  (selectedTask.entityType === 'Collateral' &&
                    !selectedTask.actionType?.includes('RELEASE') &&
                    !selectedTask.actionType?.includes('LINK'))) && (() => {
                      const colRec: any = selectedContext.collateral || selectedContext.payload || {};
                      const parsedDraftMeta: Record<string, any> = (() => {
                        if (!colRec?.draftPayloadJson || typeof colRec.draftPayloadJson !== 'string') return {};
                        try { return JSON.parse(colRec.draftPayloadJson) || {}; } catch { return {}; }
                      })();
                      const marketVal = Number(colRec.valuationAmount || colRec.marketValue || 0);
                      const estVal = Number(colRec.estimatedValue || parsedDraftMeta.estimatedValue || 0);
                      const insurableVal = Number(colRec.insurableValue || marketVal || 0);
                      const landVal = Number(colRec.landValue || parsedDraftMeta.landValue || 0);
                      const hcPct = Number(colRec.haircut ?? colRec.haircutPct ?? 0);
                      const netVal = Number(colRec.nsv || (marketVal * (1 - hcPct / 100)));
                      const valDate = colRec.valuationDate || colRec.estimatedValuationDate || parsedDraftMeta.valuationDate;
                      const valMethod = colRec.valuationMethod || parsedDraftMeta.valuationMethod || (colRec.category ? 'Bank Approved Independent Valuation' : undefined);
                      const valSource = colRec.estimatedValueSource || parsedDraftMeta.estimatedValueSource || colRec.bankAssessedValueSource;
                      const valRef = colRec.valuationReportRef || parsedDraftMeta.valuationReportRef;
                      const valuator = colRec.valuatorOfficer || parsedDraftMeta.valuatorOfficer;
                      const revDate = colRec.reviewDate || parsedDraftMeta.valuationReviewDate;
                      const rank = colRec.collateralRank || '1st';

                      const inboxProfile = inferFieldProfile(colRec.category, colRec.type);
                      const inboxShowLoc = supportsPhysicalLocationProfile(inboxProfile);
                      const inboxShowDeed = supportsTitleDeedOrLhcProfile(inboxProfile);
                      const inboxShowUnderCon = supportsUnderConstructionProfile(inboxProfile);
                      const assetSpecificRows: Array<{ label: string; value: any }> = [
                        { label: 'Asset Description', value: colRec.description },
                        { label: 'Owning Segment', value: colRec.owningSegment },
                        { label: 'Branch / District', value: [colRec.branch, colRec.district].filter(Boolean).join(' • ') },
                        ...(inboxShowLoc ? [
                          { label: 'Region / Zone', value: [colRec.locationRegion, colRec.locationZone].filter(Boolean).join(' / ') },
                          { label: 'City / Sub-City', value: [colRec.locationCity, colRec.locationSubcity].filter(Boolean).join(' / ') },
                          { label: 'Woreda / Kebele', value: [colRec.locationWoreda, colRec.locationKebele].filter(Boolean).join(' / ') },
                          { label: 'Specific Address', value: colRec.locationAddress || colRec.location },
                        ] : []),
                        ...(inboxShowDeed ? [
                          { label: 'GPS Coordinates', value: colRec.gpsCoordinates },
                          { label: 'LHC Number', value: colRec.lhcNumber },
                          { label: 'Title Deed Number', value: colRec.titleDeedNumber },
                          { label: 'Property Cert Number', value: colRec.propertyCertNumber },
                        ] : []),
                        { label: 'Registration / Approval Number', value: colRec.registrationNumber },
                        { label: 'TIN Number', value: colRec.tinNumber },
                        ...(inboxShowUnderCon ? [
                          { label: 'Building Type / Use', value: [colRec.buildingType, colRec.buildingUse].filter(Boolean).join(' / ') },
                          { label: 'Under Construction', value: colRec.isUnderConstruction !== undefined ? (colRec.isUnderConstruction ? `Yes (${colRec.constructionCompletionPct || 0}% complete, expected ${colRec.expectedCompletionDate || 'N/A'})` : 'No (Completed Building)') : undefined },
                        ] : []),
                        ...(inboxProfile === 'VEHICLE' ? [
                          { label: 'Vehicle Make / Model / Year', value: [colRec.vehicleMake, colRec.vehicleModel, colRec.vehicleYear ? String(colRec.vehicleYear) : ''].filter(Boolean).join(' ') },
                          { label: 'Vehicle Type', value: colRec.vehicleType },
                          { label: 'Plate Number', value: colRec.vehiclePlateNumber },
                          { label: 'Chassis Number', value: colRec.vehicleChassisNumber },
                          { label: 'Engine Number', value: colRec.vehicleEngineNumber },
                        ] : []),
                        ...((inboxProfile === 'MACHINERY' || inboxProfile === 'BUSINESS_MORTGAGE') ? [
                          { label: 'Machinery Type / Manufacturer', value: [colRec.machineryType, colRec.machineryManufacturer].filter(Boolean).join(' — ') },
                          { label: 'Machinery Model / Serial No', value: [colRec.machineryModel, colRec.machinerySerialNo].filter(Boolean).join(' / ') },
                          { label: 'Machinery Purchase Date / Cert Ref', value: [colRec.machineryPurchaseDate, colRec.machineryOwnershipCertRef].filter(Boolean).join(' • ') },
                          { label: 'Furniture Type / Qty', value: colRec.furnitureType ? `${colRec.furnitureType}${colRec.furnitureQuantity ? ` (Qty: ${colRec.furnitureQuantity})` : ''}` : undefined },
                        ] : []),
                        ...(inboxProfile === 'PRECIOUS_METAL' ? [
                          { label: 'Precious Metal / Purity / Weight', value: [colRec.preciousMetalType, colRec.metalPurity, colRec.metalWeightGrams ? `${colRec.metalWeightGrams}g` : ''].filter(Boolean).join(' • ') },
                          { label: 'Bank Custody / Vault Ref', value: colRec.custodyVaultRef },
                          { label: 'Approved Valuator', value: colRec.approvedValuatorName },
                        ] : []),
                        { label: 'Livestock Breed / Qty / Tag', value: [colRec.livestockBreed, colRec.livestockQuantity ? `${colRec.livestockQuantity} head(s)` : '', colRec.livestockTagNumber].filter(Boolean).join(' • ') },
                        { label: 'Vet Health Cert Date', value: colRec.veterinaryHealthCertDate },
                        { label: 'Farm Crop / Holding Cert / Qty', value: [colRec.farmCropType, colRec.farmLandHoldingCert, colRec.farmQuantity ? String(colRec.farmQuantity) : ''].filter(Boolean).join(' • ') },
                        { label: 'Warehouse / Inventory Ref', value: [colRec.warehouseReceiptNumber, colRec.warehouseName, colRec.warehouseCommodityType].filter(Boolean).join(' • ') },
                        { label: 'Share Issuer / Type / Qty / Cert', value: [colRec.shareIssuer, colRec.shareType, colRec.shareQuantity ? `${colRec.shareQuantity} shares` : '', colRec.shareCertRef].filter(Boolean).join(' • ') },
                        { label: 'Blocked Deposit Account / Amount', value: colRec.blockedAccountNumber ? `${colRec.blockedAccountNumber} (${colRec.depositCurrency || 'ETB'} ${formatEtbNumber(Number(colRec.depositAmount || 0))})` : undefined },
                        { label: 'Treasury Bill Series / Face Value', value: colRec.treasuryBillSeries ? `${colRec.treasuryBillSeries} (ETB ${formatEtbNumber(Number(colRec.treasuryBillFaceValue || 0))})` : undefined },
                        { label: 'Bill Reference / Drawer -> Drawee', value: [colRec.billReference, colRec.billDrawer, colRec.billDrawee].filter(Boolean).join(' • ') },
                        { label: 'IP Title / Reg No / Authority', value: [colRec.ipTitle, colRec.ipRegistrationNumber, colRec.ipAuthority].filter(Boolean).join(' • ') },
                        { label: 'Guarantor / Agreement / Amount', value: colRec.guarantorName ? `${colRec.guarantorName} (${colRec.guaranteeAgreementRef || 'No Ref'}) — ETB ${formatEtbNumber(Number(colRec.guaranteeAmount || 0))}` : undefined },
                        { label: 'Coffee Site / Cert Ref', value: [colRec.coffeeSiteLocation, colRec.coffeeSiteCertRef].filter(Boolean).join(' • ') },
                        { label: 'Land Use Right Cert Ref', value: colRec.landUseRightCertRef },
                      ].filter((item) => item.value !== undefined && item.value !== null && String(item.value).trim() !== '' && String(item.value).trim() !== '0');

                      return (
                        <div className="space-y-4">
                          {/* Read-Only Valuation Information */}
                          <div className="p-3.5 bg-slate-50 rounded-xl border border-slate-200 space-y-2.5 text-xs">
                            <div className="flex items-center justify-between border-b border-slate-200 pb-1.5">
                              <span className="font-bold text-[#00205B]">Complete Valuation Details (Read-Only)</span>
                              <span className="text-[10px] font-semibold px-2 py-0.5 rounded bg-slate-200 text-slate-700">
                                {colRec.type || 'Collateral'} — {colRec.category || 'Asset'}
                              </span>
                            </div>
                            <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Bank-Assessed / Market Value</div>
                                <div className="font-bold text-[#00205B] mt-0.5 text-sm">ETB {formatEtbNumber(marketVal)}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Estimated Market Value</div>
                                <div className="font-bold text-slate-800 mt-0.5">{estVal > 0 ? `ETB ${formatEtbNumber(estVal)}` : '—'}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Insurable Value</div>
                                <div className="font-bold text-slate-800 mt-0.5">ETB {formatEtbNumber(insurableVal)}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Haircut %</div>
                                <div className="font-bold text-slate-800 mt-0.5">{hcPct}%</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Net Security Value (NSV)</div>
                                <div className="font-bold text-emerald-700 mt-0.5 text-sm">ETB {formatEtbNumber(netVal)}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Valuation Date</div>
                                <div className="font-mono font-semibold text-slate-800 mt-0.5">{valDate || '—'}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Valuation Method / Basis</div>
                                <div className="font-semibold text-slate-800 mt-0.5">{valMethod || '—'}</div>
                              </div>
                              <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                <div className="text-[10px] text-slate-500 uppercase font-semibold">Review Date</div>
                                <div className="font-mono font-semibold text-slate-800 mt-0.5">{revDate || '—'}</div>
                              </div>
                              {landVal > 0 && (
                                <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                  <div className="text-[10px] text-slate-500 uppercase font-semibold">Land Value (Excluded from Insurable)</div>
                                  <div className="font-bold text-slate-800 mt-0.5">ETB {formatEtbNumber(landVal)}</div>
                                </div>
                              )}
                              {valSource && (
                                <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                  <div className="text-[10px] text-slate-500 uppercase font-semibold">Valuation Source</div>
                                  <div className="font-semibold text-slate-800 mt-0.5">{valSource}</div>
                                </div>
                              )}
                              {valRef && (
                                <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                  <div className="text-[10px] text-slate-500 uppercase font-semibold">Valuation Report Ref</div>
                                  <div className="font-mono font-semibold text-slate-800 mt-0.5">{valRef}</div>
                                </div>
                              )}
                              {valuator && (
                                <div className="p-2.5 bg-white rounded-lg border border-slate-200">
                                  <div className="text-[10px] text-slate-500 uppercase font-semibold">Valuator / Officer</div>
                                  <div className="font-semibold text-slate-800 mt-0.5">{valuator}</div>
                                </div>
                              )}
                            </div>
                          </div>

                          {/* Security Rank Card (Read-Only) */}
                          <div className="p-3.5 bg-slate-50 rounded-xl border border-slate-200 space-y-2 text-xs">
                            <div className="flex items-center justify-between pb-1 border-b border-slate-200">
                              <span className="font-bold text-[#00205B]">Security Rank &amp; Charge Priority</span>
                              <span className={`px-2 py-0.5 rounded font-bold text-[10px] ${rank === '2nd' ? 'bg-purple-100 text-purple-800' : 'bg-blue-100 text-blue-800'}`}>
                                {rank === '2nd' ? '2nd Degree' : '1st Degree'}
                              </span>
                            </div>
                            {rank === '2nd' ? (
                              <div className="grid grid-cols-2 md:grid-cols-4 gap-2.5">
                                <div>
                                  <span className="text-[10px] text-slate-500 block">1st-Degree Holding Bank</span>
                                  <strong className="text-slate-800">{colRec.firstDegreeHolderName || '—'}</strong>
                                </div>
                                <div>
                                  <span className="text-[10px] text-slate-500 block">1st-Degree Facility Ref</span>
                                  <strong className="font-mono text-slate-800">{colRec.firstDegreeFacilityRef || '—'}</strong>
                                </div>
                                <div>
                                  <span className="text-[10px] text-slate-500 block">1st-Degree Outstanding Bal</span>
                                  <strong className="text-rose-700">ETB {formatEtbNumber(Number(colRec.firstDegreeOutstandingBalance || 0))}</strong>
                                </div>
                                <div>
                                  <span className="text-[10px] text-slate-500 block">Registered Mortgage</span>
                                  <strong className="text-slate-800">
                                    {colRec.registeredMortgageAmount ? `ETB ${formatEtbNumber(Number(colRec.registeredMortgageAmount))}` : '—'}
                                    {colRec.mortgageRegistrationNumber ? ` (#${colRec.mortgageRegistrationNumber})` : ''}
                                  </strong>
                                </div>
                              </div>
                            ) : (
                              <div className="text-slate-600">
                                Dashen Bank S.C. holds senior <strong>First-Degree (1st Degree)</strong> security charge.
                              </div>
                            )}
                          </div>

                          {/* Complete Asset-Specific Details Entered by RO (Read-Only) */}
                          {assetSpecificRows.length > 0 && (
                            <div className="p-3.5 bg-slate-50 rounded-xl border border-slate-200 space-y-2 text-xs">
                              <div className="font-bold text-[#00205B] pb-1 border-b border-slate-200">
                                Asset-Specific Details &amp; Location (Entered by RO — Read-Only)
                              </div>
                              <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-2.5">
                                {assetSpecificRows.map((item) => (
                                  <div key={item.label} className="p-2 bg-white rounded-lg border border-slate-200/80">
                                    <div className="text-[10px] text-slate-500 uppercase font-semibold">{item.label}</div>
                                    <div className="font-medium text-slate-800 mt-0.5 break-words">{String(item.value)}</div>
                                  </div>
                                ))}
                              </div>
                            </div>
                          )}

                          {/* Legal Ownership Structure */}
                          <div className="p-3 bg-slate-50 rounded-xl border border-slate-200 space-y-2 text-xs">
                            <div className="flex items-center justify-between pb-1 border-b border-slate-200">
                              <span className="font-bold text-[#00205B]">Legal Ownership Structure</span>
                              <span className="px-2 py-0.5 rounded font-semibold text-[10px] bg-blue-100 text-blue-800">
                                {selectedContext.collateral?.ownerType || 'Borrower-owned'}
                              </span>
                            </div>
                            {selectedContext.collateral?.owners && selectedContext.collateral.owners.length > 0 ? (
                              <div className="space-y-1.5">
                                {selectedContext.collateral.owners.map((owner, idx) => (
                                  <div key={idx} className="flex items-center justify-between p-2 bg-white rounded-lg border border-slate-100">
                                    <div>
                                      <span className="font-bold text-slate-800">{owner.name}</span>
                                      <span className="text-slate-500 ml-2">({owner.relationshipToBorrower || 'Primary Owner'})</span>
                                    </div>
                                    <div className="flex items-center gap-3">
                                      <span className="font-mono font-semibold text-slate-700">
                                        {(owner.percentage ?? owner.ownershipPercentage ?? 100)}%
                                      </span>
                                      <span className={`text-[10px] font-bold px-1.5 py-0.5 rounded ${owner.verificationStatus === 'Verified' ? 'bg-emerald-100 text-emerald-800' : 'bg-amber-100 text-amber-800'}`}>
                                        {owner.verificationStatus || 'Pending'}
                                      </span>
                                    </div>
                                  </div>
                                ))}
                              </div>
                            ) : (
                              <div className="text-slate-600">
                                Owner: <strong>{selectedContext.customer?.name || 'Borrower'}</strong> (100% Sole Ownership)
                              </div>
                            )}
                          </div>
                        </div>
                      );
                    })()}

                {/* Case G: Policy Closure / Cancellation / Reopen */}
                {(selectedTask.actionType?.includes('CLOSE') || selectedTask.actionType?.includes('CANCEL') || selectedTask.actionType?.includes('REOPEN')) && (
                  <div className="space-y-3">
                    <div className={`p-3.5 border rounded-xl space-y-2 text-xs ${selectedTask.actionType?.includes('REOPEN')
                      ? 'bg-emerald-50 border-emerald-300'
                      : 'bg-rose-50 border-rose-300'
                      }`}>
                      <div className={`flex items-center gap-2 font-bold ${selectedTask.actionType?.includes('REOPEN') ? 'text-emerald-900' : 'text-rose-900'
                        }`}>
                        {selectedTask.actionType?.includes('REOPEN') ? (
                          <CheckCircle className="w-4 h-4 text-emerald-700" />
                        ) : (
                          <XCircle className="w-4 h-4 text-rose-700" />
                        )}
                        <span>
                          {selectedTask.actionType?.includes('CANCEL')
                            ? 'Policy Cancellation Request'
                            : selectedTask.actionType?.includes('REOPEN')
                              ? 'Policy Reopening Request'
                              : 'Policy Closure Request'}
                        </span>
                      </div>
                      <div className="text-slate-800">
                        Policy: <strong className="text-[#00205B]">{selectedContext.policy?.policyNumber || selectedTask.entityId}</strong> ({selectedContext.policy?.coverageType}) | Insurer: {selectedContext.policy?.insurerName}
                      </div>
                      <div className={`text-slate-700 italic bg-white p-2.5 rounded-lg border ${selectedTask.actionType?.includes('REOPEN') ? 'border-emerald-200' : 'border-rose-200'
                        }`}>
                        Maker Rationale: "{selectedContext.payload?.reason || selectedContext.policy?.reopeningReason || selectedContext.policy?.closureReason || selectedContext.policy?.cancellationReason || selectedTask.remarks || 'No reason provided'}"
                      </div>
                    </div>
                  </div>
                )}

                {/* Case H: Policy Endorsement */}
                {selectedTask.actionType?.includes('ENDORSE') && (
                  <div className="space-y-3 text-xs">
                    <div className="p-3.5 bg-blue-50 border border-blue-200 rounded-xl space-y-2">
                      <div className="flex items-center gap-2 text-blue-900 font-bold">
                        <FileText className="w-4 h-4 text-blue-700" />
                        <span>Policy Endorsement Schedule</span>
                      </div>
                      <div className="text-slate-800">
                        Endorsement Ref: <strong className="font-mono text-[#00205B]">{selectedContext.payload?.endorsementNo || 'END-Pending'}</strong> | Effective: {selectedContext.payload?.effectiveDate || selectedContext.policy?.effectiveDate || 'Immediate'}
                      </div>
                      <div className="p-2.5 bg-white rounded-lg border border-blue-200 text-slate-800">
                        Clauses & Modifications: {selectedContext.payload?.description || selectedTask.remarks || 'Endorsement clauses schedule updated.'}
                      </div>
                    </div>
                  </div>
                )}

                {/* Case J: Policy Replacement */}
                {selectedTask.actionType?.includes('REPLACE') && (
                  <div className="space-y-3">
                    <div className="p-3 bg-blue-50 border border-blue-200 rounded-lg text-xs text-blue-900 flex items-center gap-2">
                      <Info className="w-4 h-4 text-blue-700 shrink-0" />
                      <span>
                        <strong>Policy Replacement Review:</strong> Comparing proposed replacement policy against the predecessor policy being replaced.
                      </span>
                    </div>

                    <div className="overflow-x-auto">
                      <table className="w-full text-left text-xs border border-slate-200 rounded-lg overflow-hidden">
                        <thead className="bg-[#EFF5FB] text-[#00205B] font-bold">
                          <tr>
                            <th className="p-2.5">Attribute</th>
                            <th className="p-2.5">Predecessor Policy (Replaced)</th>
                            <th className="p-2.5">New Replacement Policy</th>
                            <th className="p-2.5">Lineage / Status</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-200">
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Policy Number</td>
                            <td className="p-2.5 font-mono text-slate-700">
                              {selectedContext.previousPolicy?.policyNumber || selectedContext.payload?.previousPolicyNumber || 'Predecessor'}
                            </td>
                            <td className="p-2.5 font-mono font-bold text-[#00205B]">
                              {selectedContext.policy?.policyNumber || selectedContext.payload?.policyNumber || selectedTask.entityId}
                            </td>
                            <td className="p-2.5 text-blue-700 font-semibold">Active Chain</td>
                          </tr>
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Underwriting Insurer</td>
                            <td className="p-2.5 text-slate-700">
                              {selectedContext.previousPolicy?.insurerName || 'N/A'}
                            </td>
                            <td className="p-2.5 font-bold text-[#00205B]">
                              {selectedContext.policy?.insurerName || selectedContext.payload?.insurerName || 'N/A'}
                            </td>
                            <td className="p-2.5 text-slate-700">
                              {selectedContext.policy?.insurerName !== selectedContext.previousPolicy?.insurerName ? 'New Underwriter' : 'Same Insurer'}
                            </td>
                          </tr>
                          <tr>
                            <td className="p-2.5 font-semibold text-slate-600">Sum Insured</td>
                            <td className="p-2.5 font-semibold text-slate-700">
                              ETB {formatEtbNumber(Number(selectedContext.previousPolicy?.insuredAmount || 0))}
                            </td>
                            <td className="p-2.5 font-bold text-emerald-700">
                              ETB {formatEtbNumber(Number(selectedContext.policy?.insuredAmount || selectedContext.payload?.insuredAmount || 0))}
                            </td>
                            <td className="p-2.5 text-slate-700 font-semibold">
                              {Number(selectedContext.policy?.insuredAmount || 0) >= Number(selectedContext.previousPolicy?.insuredAmount || 0) ? 'Adequate' : 'Review Sum'}
                            </td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                    {selectedTask.remarks && (
                      <div className="p-2.5 bg-slate-50 rounded-lg border border-slate-200 text-slate-700 italic text-xs">
                        Replacement Reason: "{selectedTask.remarks}"
                      </div>
                    )}
                  </div>
                )}

                {/* Case I: Standard Policy Registration (when not renewal, amend, close, endorse, replace, reopen, or collateral) */}
                {!selectedTask.actionType?.includes('RENEW') &&
                  !selectedTask.actionType?.includes('AMEND') &&
                  !selectedTask.actionType?.includes('DIFF') &&
                  selectedTask.actionType !== 'APPROVE_EXCEPTION' &&
                  !selectedTask.actionType?.includes('LINK') &&
                  !selectedTask.entityType?.includes('Link') &&
                  !selectedTask.actionType?.includes('ALLOCATION') &&
                  !selectedContext.activeLink &&
                  !selectedTask.actionType?.includes('RELEASE') &&
                  !selectedTask.actionType?.includes('COLLATERAL') &&
                  selectedTask.entityType !== 'Collateral' &&
                  !selectedTask.actionType?.includes('CLOSE') &&
                  !selectedTask.actionType?.includes('CANCEL') &&
                  !selectedTask.actionType?.includes('REOPEN') &&
                  !selectedTask.actionType?.includes('REPLACE') &&
                  !selectedTask.actionType?.includes('ENDORSE') && (
                    <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
                      <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                        <div className="text-slate-500">Underwriting Insurer</div>
                        <div className="font-bold text-slate-800 mt-1">
                          {selectedContext.policy?.insurerName || selectedContext.payload?.insurerName || 'Approved Insurer'}
                        </div>
                      </div>
                      <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                        <div className="text-slate-500">Policy Number</div>
                        <div className="font-mono font-bold text-slate-800 mt-1">
                          {selectedContext.policy?.policyNumber || selectedContext.payload?.policyNumber || 'POL-Draft'}
                        </div>
                      </div>
                      <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                        <div className="text-slate-500">Sum Insured</div>
                        <div className="font-bold text-[#00205B] mt-1 text-sm">
                          ETB {formatEtbNumber(Number(selectedContext.policy?.insuredAmount || selectedContext.payload?.sumInsured || selectedContext.payload?.insuredAmount || 0))}
                        </div>
                      </div>
                      <div className="p-3 bg-slate-50 rounded-lg border border-slate-200">
                        <div className="text-slate-500">Coverage Type</div>
                        <div className="font-bold text-slate-800 mt-1">
                          {selectedContext.policy?.coverageType || selectedContext.payload?.coverageType || 'Comprehensive Fire & Perils'}
                        </div>
                      </div>
                    </div>
                  )}

                {/* Maker Business Remarks */}
                <div className="p-3 bg-blue-50/50 border border-blue-100 rounded-lg space-y-1">
                  <span className="text-[11px] font-bold uppercase text-[#00205B] tracking-wider">
                    Maker Remarks / Submission Rationale
                  </span>
                  <p className="text-slate-700 text-xs">
                    {selectedTask.remarks || selectedContext.payload?.reason || 'No specific remarks entered by maker.'}
                  </p>
                </div>
              </div>

              {/* SECTION 3: Understandable 4-Part Validation Results (§Requirement 5) */}
              <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-4">
                <div className="flex items-center justify-between border-b border-slate-100 pb-2">
                  <div className="flex items-center gap-2 text-sm font-bold text-[#00205B]">
                    <ShieldCheck className="w-4 h-4 text-emerald-700" />
                    <span>Underwriting & Dual-Control Rule Validations</span>
                  </div>
                  <span className="text-[11px] text-slate-500">
                    4-Point Verification: What was checked, what was found, result, and next action.
                  </span>
                </div>

                <div className="space-y-3">
                  {selectedValidations.map((v, i) => {
                    const isPassed = v.result === 'PASSED';
                    const isFailed = v.result === 'FAILED';
                    const isWarn = v.result === 'WARNING';

                    return (
                      <div
                        key={i}
                        className={`p-4 rounded-xl border transition ${isFailed
                          ? 'bg-rose-50/60 border-rose-300'
                          : isWarn
                            ? 'bg-amber-50/60 border-amber-300'
                            : 'bg-emerald-50/40 border-emerald-200'
                          }`}
                      >
                        <div className="flex items-start justify-between gap-3">
                          <div className="flex items-center gap-2">
                            {isFailed ? (
                              <XCircle className="w-5 h-5 text-rose-600 shrink-0" />
                            ) : isWarn ? (
                              <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0" />
                            ) : (
                              <CheckCircle2 className="w-5 h-5 text-emerald-600 shrink-0" />
                            )}
                            <h4 className="font-bold text-xs text-slate-900">{v.title}</h4>
                            <span className="text-[10px] uppercase font-semibold px-2 py-0.5 rounded bg-white/80 border border-slate-200 text-slate-600">
                              {v.category}
                            </span>
                          </div>

                          <div>
                            {isFailed && (
                              <span className="px-2.5 py-0.5 rounded-full text-[10px] font-bold bg-rose-200 text-rose-800 border border-rose-300">
                                FAILED
                              </span>
                            )}
                            {isWarn && (
                              <span className="px-2.5 py-0.5 rounded-full text-[10px] font-bold bg-amber-200 text-amber-900 border border-amber-300">
                                WARNING
                              </span>
                            )}
                            {isPassed && (
                              <span className="px-2.5 py-0.5 rounded-full text-[10px] font-bold bg-emerald-200 text-emerald-800 border border-emerald-300">
                                PASSED
                              </span>
                            )}
                          </div>
                        </div>

                        {/* 4-Item Breakdown (§Requirement 5) */}
                        <div className="mt-3 grid grid-cols-1 md:grid-cols-3 gap-2.5 text-xs bg-white/80 p-3 rounded-lg border border-slate-200/80">
                          <div>
                            <span className="text-[10px] font-bold uppercase text-slate-500 block">
                              1. What was checked?
                            </span>
                            <span className="text-slate-800">{v.checked}</span>
                          </div>
                          <div>
                            <span className="text-[10px] font-bold uppercase text-slate-500 block">
                              2. What was found?
                            </span>
                            <span className="font-semibold text-slate-900">{v.found}</span>
                          </div>
                          <div>
                            <span className="text-[10px] font-bold uppercase text-slate-500 block">
                              3. What must happen next?
                            </span>
                            <span
                              className={`font-medium ${isFailed ? 'text-rose-700' : isWarn ? 'text-amber-800' : 'text-emerald-700'
                                }`}
                            >
                              {v.nextStep}
                            </span>
                          </div>
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>

              {/* SECTION 4: Attached Documents & Document Review Integration (§Requirement 1 & 3) */}
              <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-3">
                <div className="flex items-center justify-between border-b border-slate-100 pb-2">
                  <div className="flex items-center gap-2 text-sm font-bold text-[#00205B]">
                    <Paperclip className="w-4 h-4 text-blue-700" />
                    <span>Supporting Verification Documents ({selectedContext.relevantDocs.length})</span>
                  </div>
                  <span className="text-[11px] text-slate-500">
                    Click 'Preview Document' to inspect high-resolution electronic records.
                  </span>
                </div>

                {selectedContext.relevantDocs.length === 0 ? (
                  <div className="p-4 bg-slate-50 rounded-lg text-center text-slate-500">
                    No electronic documents uploaded in DMS for this entity.
                  </div>
                ) : (
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                    {selectedContext.relevantDocs.map((doc) => (
                      <div
                        key={doc.id}
                        className="p-3 bg-slate-50 rounded-xl border border-slate-200 flex items-center justify-between hover:border-blue-300 transition"
                      >
                        <div className="flex items-center gap-3">
                          <div className="w-8 h-8 rounded-lg bg-blue-100 flex items-center justify-center text-blue-700 shrink-0">
                            <FileText className="w-4 h-4" />
                          </div>
                          <div>
                            <div className="font-bold text-slate-800 text-xs">{doc.fileName || doc.name}</div>
                            <div className="text-[10px] text-slate-500 flex items-center gap-2 mt-0.5 flex-wrap">
                              <span>Type: {doc.type}</span>
                              {doc.expiryDate && <span>Expires: {doc.expiryDate}</span>}
                              <span
                                className={`font-semibold ${doc.verificationStatus === 'Verified' ? 'text-emerald-700' : 'text-amber-700'
                                  }`}
                              >
                                {doc.verificationStatus || doc.status || 'Attached'}
                              </span>
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => setPreviewDoc(doc)}
                            className="btn-secondary py-1 px-2.5 text-xs flex items-center gap-1 border-blue-200 text-blue-800 hover:bg-blue-50"
                          >
                            <Eye className="w-3.5 h-3.5" />
                            <span>Preview</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDocumentDownload(doc)}
                            className="btn-secondary py-1 px-2.5 text-xs flex items-center gap-1 border-slate-200 text-slate-700 hover:bg-slate-100"
                          >
                            <Download className="w-3.5 h-3.5" />
                            <span>Download</span>
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* SECTION 5: Approval Audit Trail & Decision History (§Requirement 1 & 6) */}
              <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-3">
                <div className="flex items-center gap-2 text-sm font-bold text-[#00205B] border-b border-slate-100 pb-2">
                  <History className="w-4 h-4 text-purple-700" />
                  <span>Workflow Comment History &amp; Dual-Control Audit Trail (Chronological)</span>
                </div>

                {(() => {
                  const combinedHistoryMap = new Map<string, ApprovalHistory>();
                  [...(selectedTask.approvalHistory || []), ...taskHistory].forEach((h) => {
                    if (h?.id) combinedHistoryMap.set(h.id, h);
                  });
                  const orderedHistory = Array.from(combinedHistoryMap.values()).sort((a, b) =>
                    String(a.decidedAt || '').localeCompare(String(b.decidedAt || ''))
                  );
                  if (historyLoading && orderedHistory.length === 0) {
                    return <div className="p-4 text-center text-slate-400">Loading audit history...</div>;
                  }
                  if (orderedHistory.length === 0) {
                    return (
                      <div className="p-3 bg-slate-50 rounded-lg text-slate-500 text-xs">
                        {selectedTask.remarks
                          ? `Maker comment (${selectedTask.makerId}): "${selectedTask.remarks}"`
                          : 'Initial maker submission. No prior checker rejections or returns recorded for this task.'}
                      </div>
                    );
                  }
                  return (
                    <div className="space-y-2.5">
                      {orderedHistory.map((hist, idx) => (
                        <div
                          key={hist.id || idx}
                          className="p-3 bg-slate-50 border border-slate-200 rounded-xl flex items-start justify-between gap-3 text-xs"
                        >
                          <div className="flex items-start gap-2.5">
                            <div
                              className={`w-6 h-6 rounded-full flex items-center justify-center shrink-0 mt-0.5 ${hist.decision === 'Approved'
                                ? 'bg-emerald-100 text-emerald-700'
                                : hist.decision === 'Returned'
                                  ? 'bg-amber-100 text-amber-700'
                                  : hist.decision === 'Rejected'
                                    ? 'bg-rose-100 text-rose-700'
                                    : 'bg-blue-100 text-blue-700'
                                }`}
                            >
                              {hist.decision === 'Approved' ? (
                                <CheckCircle className="w-3.5 h-3.5" />
                              ) : hist.decision === 'Returned' ? (
                                <RotateCcw className="w-3.5 h-3.5" />
                              ) : hist.decision === 'Rejected' ? (
                                <XCircle className="w-3.5 h-3.5" />
                              ) : (
                                <FileText className="w-3.5 h-3.5" />
                              )}
                            </div>
                            <div>
                              <div className="font-semibold text-slate-800 flex flex-wrap items-center gap-1.5">
                                <span className="px-1.5 py-0.5 rounded bg-slate-200/80 text-slate-700 text-[10px] font-bold">
                                  {(hist as any).stepName || formatActionType(selectedTask.actionType)}
                                </span>
                                <span>{hist.decision} by</span>
                                <strong className="text-[#00205B]">{(hist as any).actorName || hist.actorId}</strong>
                                <span className="text-slate-500 font-mono">({hist.actorRole})</span>
                              </div>
                              <div className="text-slate-700 mt-1.5 bg-white p-2 rounded border border-slate-200">
                                {hist.comments || 'No comment recorded.'}
                              </div>
                            </div>
                          </div>
                          <div className="text-[10px] text-slate-500 font-mono shrink-0">
                            {hist.decidedAt?.replace('T', ' ').substring(0, 19)}
                          </div>
                        </div>
                      ))}
                    </div>
                  );
                })()}
              </div>

              {/* SECTION 6: Checker Decision Comments Input Box */}
              <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-2">
                <div className="flex items-center justify-between flex-wrap gap-2">
                  <label className="block font-bold text-slate-900 text-xs">
                    Checker Decision Comments / Audit Notes{' '}
                    <span className="text-rose-600 font-semibold">* (Required before clicking Approve, Reject, or Return)</span>
                  </label>
                  {selectedTask.status === 'Pending' && !isSelectedTaskMakerSelf && !checkerRemarks.trim() && (
                    <span className="text-[11px] font-semibold text-amber-800 bg-amber-50 border border-amber-200 px-2 py-0.5 rounded">
                      Enter a comment below to enable your decision
                    </span>
                  )}
                </div>
                {decisionError && (
                  <div className="p-2.5 bg-rose-50 border border-rose-200 text-rose-700 text-xs rounded-lg flex items-center gap-2">
                    <AlertCircle className="w-4 h-4 text-rose-500 shrink-0" />
                    <span>{decisionError}</span>
                  </div>
                )}
                <textarea
                  rows={3}
                  disabled={isSelectedTaskMakerSelf || selectedTask.status !== 'Pending'}
                  placeholder={
                    isSelectedTaskMakerSelf
                      ? 'Self-authorization disabled for maker under Four-Eyes Principle.'
                      : selectedTask.status !== 'Pending'
                        ? 'Task has already concluded its workflow lifecycle.'
                        : 'Enter checker approval audit notes, return correction feedback, or rejection rationale...'
                  }
                  value={checkerRemarks}
                  onChange={(e) => {
                    setCheckerRemarks(e.target.value);
                    if (e.target.value.trim()) setDecisionError(null);
                  }}
                  className={`w-full p-3 border rounded-xl text-xs focus:outline-none focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] ${isSelectedTaskMakerSelf || selectedTask.status !== 'Pending'
                    ? 'bg-slate-100 cursor-not-allowed border-slate-200'
                    : 'border-slate-300'
                    }`}
                />
              </div>
            </div>

            {/* Bottom Actions Bar (§Requirement 1 & 6) */}
            <div className="p-4 bg-white border-t border-slate-200 flex items-center justify-between gap-3 shrink-0">
              <button
                type="button"
                onClick={() => {
                  setShowDetailScreen(false);
                  setSelectedTask(null);
                  setPersistedOutcome(null);
                }}
                className="btn-secondary py-2 px-4 text-xs border-slate-200 hover:bg-slate-50"
              >
                Close & Return to Queue
              </button>

              {selectedTask.status !== 'Pending' ? (
                <div className="flex items-center gap-2 flex-wrap">
                  <span
                    className={`px-3 py-1.5 rounded-lg text-xs font-semibold flex items-center gap-1.5 ${selectedTask.status === 'Approved'
                      ? 'bg-emerald-100 text-emerald-800 border border-emerald-300'
                      : selectedTask.status === 'Rejected'
                        ? 'bg-rose-100 text-rose-800 border border-rose-300'
                        : 'bg-amber-100 text-amber-800 border border-amber-300'
                      }`}
                  >
                    <CheckCircle className="w-4 h-4" />
                    Transaction {selectedTask.status}
                  </span>
                  {canEditReturnedTask(selectedTask) && (
                    <button
                      type="button"
                      onClick={() => handleOpenReturnedTaskForEdit(selectedTask)}
                      className="py-2 px-4 text-xs bg-[#00205B] hover:bg-[#0E284E] text-white rounded-lg font-semibold inline-flex items-center gap-1.5"
                    >
                      <Edit className="w-3.5 h-3.5" />
                      Edit Returned Request
                    </button>
                  )}
                  {selectedTask.status === 'Returned' && isSelectedTaskMakerSelf && (
                    <button
                      type="button"
                      onClick={async () => {
                        await onResubmitTask(selectedTask.id);
                        setShowDetailScreen(false);
                        setSelectedTask(null);
                        if (onReload) await onReload();
                      }}
                      className="py-2 px-4 text-xs bg-amber-600 hover:bg-amber-700 text-white rounded-lg font-semibold inline-flex items-center gap-1.5"
                    >
                      <RotateCcw className="w-3.5 h-3.5" />
                      Resubmit to Checker
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      setShowDetailScreen(false);
                      setSelectedTask(null);
                      setPersistedOutcome(null);
                    }}
                    className="btn-primary py-2 px-4 text-xs bg-[#00205B] hover:bg-[#00205B]/90 text-white rounded-lg font-semibold"
                  >
                    Return to Queue
                  </button>
                </div>
              ) : (
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => handleInitiateDecision('Reject')}
                    disabled={
                      isSelectedTaskMakerSelf ||
                      isSelectedTaskWrongStageRole ||
                      selectedTask.status !== 'Pending' ||
                      actionLoading ||
                      currentUser.canApprove === false
                    }
                    className="btn-destructive py-2 px-4 text-xs bg-rose-700 hover:bg-rose-800 text-white rounded-lg font-semibold disabled:opacity-40"
                    title={
                      isSelectedTaskMakerSelf
                        ? 'Maker cannot reject their own submission.'
                        : isSelectedTaskWrongStageRole
                          ? `Current stage requires ${formatRoleLabel(selectedTask.candidateRole)} role.`
                          : 'Reject this request'
                    }
                  >
                    <XCircle className="w-4 h-4 inline mr-1" />
                    Reject Request
                  </button>

                  <button
                    type="button"
                    onClick={() => handleInitiateDecision('Return')}
                    disabled={
                      isSelectedTaskMakerSelf ||
                      isSelectedTaskWrongStageRole ||
                      selectedTask.status !== 'Pending' ||
                      actionLoading ||
                      currentUser.canApprove === false
                    }
                    className="btn-secondary py-2 px-4 text-xs bg-amber-50 border border-amber-300 text-amber-900 hover:bg-amber-100 rounded-lg font-semibold disabled:opacity-40"
                    title={
                      isSelectedTaskWrongStageRole
                        ? `Current stage requires ${formatRoleLabel(selectedTask.candidateRole)} role.`
                        : 'Return to Maker for specific correction'
                    }
                  >
                    <RotateCcw className="w-4 h-4 inline mr-1 text-amber-700" />
                    Return for Correction
                  </button>

                  <button
                    type="button"
                    onClick={() => handleInitiateDecision('Approve')}
                    disabled={
                      isSelectedTaskMakerSelf ||
                      isSelectedTaskWrongStageRole ||
                      selectedTask.status !== 'Pending' ||
                      actionLoading ||
                      currentUser.canApprove === false
                    }
                    className="btn-primary py-2 px-5 text-xs bg-emerald-700 hover:bg-emerald-800 text-white rounded-lg font-semibold shadow-sm disabled:opacity-40"
                    title={
                      isSelectedTaskMakerSelf
                        ? 'Self-approval prohibited (Four-Eyes Principle)'
                        : isSelectedTaskWrongStageRole
                          ? `Awaiting Stage ${selectedTask.currentStageOrder || 1} Approver (${formatRoleLabel(selectedTask.candidateRole)})`
                          : 'Authorize and seal transaction'
                    }
                  >
                    <CheckCircle className="w-4 h-4 inline mr-1.5" />
                    {isSelectedTaskMakerSelf
                      ? 'Self-Approval Prohibited'
                      : isSelectedTaskWrongStageRole
                        ? `Awaiting ${formatRoleLabel(selectedTask.candidateRole)} (Stage ${selectedTask.currentStageOrder || 1})`
                        : currentUser.canApprove === false
                          ? 'Authorization Restricted'
                          : 'Approve & Advance'}
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Decision Confirmation Modal (§Requirement 6) */}
      {confirmationAction && selectedTask && (
        <div className="fixed inset-0 bg-black/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl border border-slate-200 shadow-2xl max-w-md w-full overflow-hidden text-xs p-5 space-y-4 animate-in fade-in zoom-in duration-100">
            <div className="flex items-center gap-3 pb-3 border-b border-slate-100">
              <div
                className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 ${confirmationAction === 'Approve'
                  ? 'bg-emerald-100 text-emerald-700'
                  : confirmationAction === 'Return'
                    ? 'bg-amber-100 text-amber-700'
                    : 'bg-rose-100 text-rose-700'
                  }`}
              >
                {confirmationAction === 'Approve' ? (
                  <CheckCircle className="w-5 h-5" />
                ) : confirmationAction === 'Return' ? (
                  <RotateCcw className="w-5 h-5" />
                ) : (
                  <XCircle className="w-5 h-5" />
                )}
              </div>
              <div>
                <h3 className="text-sm font-bold text-[#00205B]">
                  Confirm {confirmationAction} Decision
                </h3>
                <p className="text-slate-500 text-[11px]">
                  Immutable dual-control action for Request {selectedTask.id}
                </p>
              </div>
            </div>

            <div className="bg-slate-50 p-3.5 rounded-xl border border-slate-200 space-y-1.5 text-xs">
              <div>
                <span className="text-slate-500">Request Type:</span>{' '}
                <strong className="text-slate-800">{formatActionType(selectedTask.actionType)}</strong>
              </div>
              <div>
                <span className="text-slate-500">Authorized Checker:</span>{' '}
                <strong className="text-slate-800">{currentUser.name} ({currentUser.role})</strong>
              </div>
              <div>
                <span className="text-slate-500">Recorded Comments:</span>{' '}
                <span className="italic text-slate-700">
                  "{checkerRemarks.trim() || (confirmationAction === 'Approve' ? 'Approved by Checker' : 'N/A')}"
                </span>
              </div>
            </div>

            <p className="text-[11px] text-slate-500">
              This action will be stamped permanently into the regulatory dual-control audit ledger and notify the submitting maker.
            </p>

            <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
              <button
                type="button"
                onClick={() => setConfirmationAction(null)}
                disabled={actionLoading}
                className="btn-secondary py-1.5 px-3 text-xs"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleConfirmDecision}
                disabled={actionLoading}
                className={`btn-primary py-1.5 px-4 text-xs font-semibold text-white rounded-lg ${confirmationAction === 'Approve'
                  ? 'bg-emerald-700 hover:bg-emerald-800'
                  : confirmationAction === 'Return'
                    ? 'bg-amber-600 hover:bg-amber-700'
                    : 'bg-rose-700 hover:bg-rose-800'
                  }`}
              >
                {actionLoading ? 'Persisting Decision...' : `Confirm ${confirmationAction}`}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Bulk Approval Modal */}
      {showBulkModal && (
        <div className="fixed inset-0 bg-[#00205B]/50 flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl border border-slate-200 shadow-xl max-w-md w-full overflow-hidden text-xs space-y-4 p-5">
            <div className="flex justify-between items-center border-b border-slate-100 pb-3">
              <h3 className="text-sm font-bold text-[#00205B]">
                Authorize {selectedTaskIds.length} Selected Tasks
              </h3>
              <button onClick={() => setShowBulkModal(false)} className="text-slate-400 hover:text-slate-700">
                ✕
              </button>
            </div>
            {bulkError && (
              <div className="p-2.5 bg-rose-50 border border-rose-200 text-rose-700 rounded-lg flex items-center gap-2">
                <AlertCircle className="w-4 h-4 text-rose-500 shrink-0" />
                <span>{bulkError}</span>
              </div>
            )}
            <div>
              <label className="block font-semibold text-slate-800 mb-1">
                Bulk Authorization Comments / Audit Rationale *
              </label>
              <textarea
                rows={3}
                required
                value={bulkRemarks}
                onChange={(e) => {
                  setBulkRemarks(e.target.value);
                  if (e.target.value.trim()) setBulkError(null);
                }}
                placeholder="Enter mandatory dual-control verification comments covering all selected tasks..."
                className="w-full p-2.5 border border-slate-200 rounded-lg text-xs focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806]"
              />
              <p className="text-[10px] text-slate-500 mt-1">
                Comments are recorded immutably in each transaction's dual-control audit trail.
              </p>
            </div>
            <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
              <button
                type="button"
                onClick={() => setShowBulkModal(false)}
                className="btn-secondary py-1.5 px-3"
                disabled={actionLoading}
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleBulkDecision}
                disabled={actionLoading || !bulkRemarks.trim()}
                className="btn-primary py-1.5 px-4 bg-emerald-700 hover:bg-emerald-800 text-white disabled:opacity-40"
              >
                {actionLoading ? 'Authorizing...' : `Authorize (${selectedTaskIds.length})`}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Delegate Authority Modal */}
      {showDelegateModal && (
        <div className="fixed inset-0 bg-[#00205B]/50 flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl border border-slate-200 shadow-xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <h3 className="text-sm font-bold">Delegate Approval Authority</h3>
              <button onClick={() => setShowDelegateModal(false)} className="text-white hover:text-slate-300">
                ✕
              </button>
            </div>
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                setDelegationError(null);
                if (!delegateUserId) {
                  setDelegationError('Please select an eligible delegate officer.');
                  return;
                }
                if (delegationEnd < delegationStart) {
                  setDelegationError('End date cannot be earlier than start date.');
                  return;
                }
                try {
                  await onCreateDelegation({
                    delegatorId: currentUser.userId,
                    delegateId: delegateUserId,
                    startDate: delegationStart,
                    endDate: delegationEnd,
                    reason: delegationReason,
                  });
                  setShowDelegateModal(false);
                } catch (err: any) {
                  setDelegationError(err?.message || 'Unable to save delegation.');
                }
              }}
              className="p-5 space-y-3"
            >
              {delegationError && (
                <div className="p-2.5 bg-rose-50 border border-rose-200 text-rose-700 rounded-lg text-[11px] font-medium">
                  {delegationError}
                </div>
              )}
              <div>
                <label className="block font-semibold text-slate-800 mb-1">Delegate To (Officer) *</label>
                {eligibleDelegatesLoading ? (
                  <div className="p-2 text-slate-500 border border-slate-200 rounded-lg bg-slate-50">
                    Loading eligible officers...
                  </div>
                ) : eligibleDelegates.length === 0 ? (
                  <div className="p-2 text-amber-700 border border-amber-200 rounded-lg bg-amber-50">
                    No eligible approver officers are available in your branch/district scope.
                  </div>
                ) : (
                  <select
                    value={delegateUserId}
                    onChange={(e) => setDelegateUserId(e.target.value)}
                    className="w-full p-2 border border-slate-200 rounded-lg"
                    required
                  >
                    {eligibleDelegates.map((u) => (
                      <option key={u.userId} value={u.userId}>
                        {u.name} ({formatRoleLabel(u.role)}{u.branch ? ` — ${u.branch}` : u.district ? ` — ${u.district}` : ''})
                      </option>
                    ))}
                  </select>
                )}
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-slate-800 mb-1">Start Date *</label>
                  <input
                    type="date"
                    required
                    value={delegationStart}
                    onChange={(e) => setDelegationStart(e.target.value)}
                    className="w-full p-2 border border-slate-200 rounded-lg"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-800 mb-1">End Date *</label>
                  <input
                    type="date"
                    required
                    value={delegationEnd}
                    onChange={(e) => setDelegationEnd(e.target.value)}
                    className="w-full p-2 border border-slate-200 rounded-lg"
                  />
                </div>
              </div>

              <div>
                <label className="block font-semibold text-slate-800 mb-1">Delegation Reason *</label>
                <textarea
                  required
                  rows={2}
                  value={delegationReason}
                  onChange={(e) => setDelegationReason(e.target.value)}
                  className="w-full p-2 border border-slate-200 rounded-lg"
                />
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-slate-100">
                <button type="button" onClick={() => setShowDelegateModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button type="submit" className="btn-primary bg-[#00205B] text-white">
                  Confirm Delegation
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Returned Collateral Release Edit & Resubmit Modal (#6C) */}
      {editingReleaseTask && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-lg w-full p-5 space-y-4 text-xs">
            <div className="flex items-center justify-between border-b border-slate-200 pb-3">
              <div>
                <h3 className="text-sm font-bold text-[#00205B]">Edit &amp; Resubmit Returned Release Request</h3>
                <p className="text-[11px] text-slate-500">
                  Task {editingReleaseTask.id} • Entity {editingReleaseId || editingReleaseTask.entityId}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setEditingReleaseTask(null)}
                className="text-slate-400 hover:text-slate-700 font-bold"
              >
                ✕
              </button>
            </div>

            {editingReleaseTask.remarks && (
              <div className="p-3 bg-amber-50 border border-amber-300 rounded-lg text-amber-950 text-[11px]">
                <strong>Return Comments:</strong> {editingReleaseTask.remarks}
              </div>
            )}

            <div className="space-y-3">
              <div>
                <label className="block font-semibold text-slate-700 mb-1">
                  Updated Release Reason <span className="text-red-500">*</span>
                </label>
                <textarea
                  rows={3}
                  value={editingReleaseReason}
                  onChange={(e) => setEditingReleaseReason(e.target.value)}
                  placeholder="Enter corrected collateral release reason..."
                  className="w-full p-2 border border-slate-300 rounded"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">
                  Supporting DMS Document Reference (Optional)
                </label>
                <input
                  type="text"
                  value={editingReleaseDmsRef}
                  onChange={(e) => setEditingReleaseDmsRef(e.target.value)}
                  placeholder="Optional DMS reference..."
                  className="w-full p-2 border border-slate-300 rounded font-mono"
                />
              </div>
            </div>

            <div className="flex justify-end gap-2 pt-3 border-t border-slate-200">
              <button
                type="button"
                onClick={() => setEditingReleaseTask(null)}
                disabled={submittingReleaseResubmit}
                className="btn-secondary"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submittingReleaseResubmit || !editingReleaseReason.trim()}
                onClick={async () => {
                  if (!editingReleaseReason.trim()) return;
                  setSubmittingReleaseResubmit(true);
                  try {
                    await cimsApi.resubmitReleaseRequest(
                      editingReleaseId || editingReleaseTask.entityId,
                      {
                        reason: editingReleaseReason.trim(),
                        dmsDocumentReference: editingReleaseDmsRef.trim() || undefined,
                      }
                    );
                    showNotice('Collateral release request updated and resubmitted for approval.');
                    setEditingReleaseTask(null);
                    if (onReload) await onReload();
                  } catch (err: any) {
                    showNotice(`Resubmit failed: ${err?.message || err}`);
                  } finally {
                    setSubmittingReleaseResubmit(false);
                  }
                }}
                className="btn-primary bg-[#00205B] hover:bg-[#0E284E] text-white font-bold disabled:opacity-50"
              >
                {submittingReleaseResubmit ? 'Resubmitting…' : 'Save & Resubmit Release'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Document Preview Modal Integration */}
      <DocumentPreviewModal
        isOpen={previewDoc !== null}
        document={previewDoc}
        onClose={() => setPreviewDoc(null)}
        onDownload={handleDocumentDownload}
        collaterals={collaterals}
      />
    </div>
  );
};
