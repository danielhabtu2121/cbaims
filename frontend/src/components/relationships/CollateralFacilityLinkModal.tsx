import { formatEtbNumber } from '../../utils/format.ts';
import { AmountInput } from '../common/AmountInput';
import React, { useState, useEffect, useMemo, useRef } from 'react';
import {
  Building2,
  CreditCard,
  AlertTriangle,
  CheckCircle,
  Link as LinkIcon,
  ShieldCheck,
  X,
  Layers,
  ArrowRight,
  ArrowLeft,
  ArrowDown,
  UserCheck,
  Users,
  FileText,
  AlertOctagon,
  Info,
  CheckSquare,
  Square,
  Scale,
  Search,
  Percent,
  Sparkles,
  Send,
  HelpCircle,
  Eye,
  Upload,
  Shield,
} from 'lucide-react';
import { cimsApi } from '../../api/cimsApi';
import {
  Customer,
  LoanAccount,
  Collateral,
  CollateralFacilityLinkDto,
  CollateralCandidateDto,
  FacilityCandidateDto,
  RelationshipRequestDto,
  RelationshipValidationResultDto,
  FacilityCollateralSummaryDto,
  UserSession,
  OwnershipDocument,
  ApprovalHierarchyConfig,
} from '../../types';
import {
  DocumentAttachmentPreviewModal,
  PendingDocumentAttachment,
} from '../documents/DocumentAttachmentPreviewModal';

interface CollateralFacilityLinkModalProps {
  isOpen: boolean;
  onClose: () => void;
  onSuccess: () => void;
  currentUser?: UserSession | null;
  mode?: 'create' | 'edit';
  existingLink?: CollateralFacilityLinkDto | null;
  preselectedCollateralId?: string;
  preselectedFacilityId?: string;
  preselectedLoanAccountId?: string;
  preselectedFacility?: LoanAccount | null;
  preselectedCollateral?: Collateral | null;
}

export const CollateralFacilityLinkModal: React.FC<CollateralFacilityLinkModalProps> = ({
  isOpen,
  onClose,
  onSuccess,
  currentUser,
  mode = 'create',
  existingLink = null,
  preselectedCollateralId,
  preselectedFacilityId,
  preselectedLoanAccountId,
  preselectedFacility,
  preselectedCollateral,
}) => {
  // Master lists
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [facilities, setFacilities] = useState<LoanAccount[]>([]);
  const [collaterals, setCollaterals] = useState<Collateral[]>([]);
  const [eligibleBackendFacilities, setEligibleBackendFacilities] = useState<LoanAccount[]>([]);
  const [candidateFacilities, setCandidateFacilities] = useState<FacilityCandidateDto[]>([]);
  const [candidateCollaterals, setCandidateCollaterals] = useState<CollateralCandidateDto[]>([]);
  const isEditingDraft =
    mode === 'edit' &&
    ['draft', 'returned'].includes(String(existingLink?.status || existingLink?.relationshipStatus || '').trim().toLowerCase());
  const [loadingInitial, setLoadingInitial] = useState<boolean>(true);
  const [loadingEligible, setLoadingEligible] = useState<boolean>(false);
  const [loadingCandidates, setLoadingCandidates] = useState<boolean>(false);

  // Form selections & inputs
  const [selectedCustomerId, setSelectedCustomerId] = useState<string>('');
  const [selectedLoanAccountId, setSelectedLoanAccountId] = useState<string>('');
  const [selectedCollateralId, setSelectedCollateralId] = useState<string>('');

  // Search filter states for dropdowns and tables
  const [collateralSearchQuery, setCollateralSearchQuery] = useState<string>('');
  const [facilitySearchQuery, setFacilitySearchQuery] = useState<string>('');
  const [facilityStatusFilter, setFacilityStatusFilter] = useState<'ALL' | 'ELIGIBLE' | 'REQUIRES_THIRD_PARTY_INFO' | 'DUPLICATE'>('ALL');
  const [collateralStatusFilter, setCollateralStatusFilter] = useState<'ALL' | 'ELIGIBLE' | 'REQUIRES_THIRD_PARTY_INFO' | 'DUPLICATE'>('ALL');

  // Facility co-collaterals summary state
  const [facilitySecuringSummary, setFacilitySecuringSummary] = useState<FacilityCollateralSummaryDto | null>(null);
  const [loadingSecuringSummary, setLoadingSecuringSummary] = useState<boolean>(false);

  // Third-party cross-customer allocation controls (§5, §9, US-04.3, US-04.4, US-04.5)
  const [allocationMode, setAllocationMode] = useState<'borrower' | 'cross_customer'>('borrower');
  const [facilityScope, setFacilityScope] = useState<'owner_only' | 'all_bank' | 'specific_borrower'>('owner_only');
  const [targetCustomerId, setTargetCustomerId] = useState<string>('');
  const [relationshipToBorrower, setRelationshipToBorrower] = useState<string>('Guarantor');
  const [pledgeAgreementRef, setPledgeAgreementRef] = useState<string>('');
  const [consentInfo, setConsentInfo] = useState<string>('');
  const [consentDocumentRef, setConsentDocumentRef] = useState<string>('');
  const [eligibleFacilitiesError, setEligibleFacilitiesError] = useState<string | null>(null);
  const [candidateCollateralsError, setCandidateCollateralsError] = useState<string | null>(null);
  const [eligibleReloadCounter, setEligibleReloadCounter] = useState<number>(0);
  const [candidateReloadCounter, setCandidateReloadCounter] = useState<number>(0);

  const [allocatedAmount, setAllocatedAmount] = useState<number>(0);
  const [linkageType, setLinkageType] = useState<string>('Primary');
  const [effectiveDate, setEffectiveDate] = useState<string>(new Date().toISOString().split('T')[0]);
  const [endDate, setEndDate] = useState<string>('');
  const [utilOrder, setUtilOrder] = useState<number>(1);
  const [reinstateOrder, setReinstateOrder] = useState<number>(1);
  const [changeReason, setChangeReason] = useState<string>('');

  // Link-level Charge Priority & Degree Structure (1st vs 2nd Degree)
  const [collateralRank, setCollateralRank] = useState<'1st' | '2nd'>('1st');
  const [isFirstDegreeInternal, setIsFirstDegreeInternal] = useState<boolean>(false);
  const [firstDegreeCollateralId, setFirstDegreeCollateralId] = useState<string>('');
  const [firstDegreeHolderName, setFirstDegreeHolderName] = useState<string>('');
  const [firstDegreeFacilityRef, setFirstDegreeFacilityRef] = useState<string>('');
  const [firstDegreeOutstandingBalance, setFirstDegreeOutstandingBalance] = useState<number | undefined>(undefined);
  const [firstDegreeBalanceAsOfDate, setFirstDegreeBalanceAsOfDate] = useState<string>('');
  const [registeredMortgageAmount, setRegisteredMortgageAmount] = useState<number | undefined>(undefined);
  const [mortgageRegistrationNumber, setMortgageRegistrationNumber] = useState<string>('');
  const [mortgageRegistrationDate, setMortgageRegistrationDate] = useState<string>('');
  const [bankNotedAsSecondMortgagee, setBankNotedAsSecondMortgagee] = useState<boolean>(false);
  const [firstDegreeConfirmationDocId, setFirstDegreeConfirmationDocId] = useState<string>('');
  const [firstDegreeExtractDocId, setFirstDegreeExtractDocId] = useState<string>('');
  const [submitWithException, setSubmitWithException] = useState<boolean>(false);
  const [showExceptionForm, setShowExceptionForm] = useState<boolean>(false);
  const [exceptionType, setExceptionType] = useState<string>('Missing Mandatory Document');
  const [exceptionFailedRequirement, setExceptionFailedRequirement] = useState<string>('Third-Party Consent and Pledge Agreement / Letter of Consent in DMS');
  const [exceptionReason, setExceptionReason] = useState<string>('');
  const [exceptionComments, setExceptionComments] = useState<string>('');
  const [exceptionTargetDate, setExceptionTargetDate] = useState<string>('');
  const [approvalConfigs, setApprovalConfigs] = useState<ApprovalHierarchyConfig[]>([]);
  const [inlineDocType, setInlineDocType] = useState<string>('Third-Party Pledge Agreement');
  const [inlineDocUploading, setInlineDocUploading] = useState<boolean>(false);
  const [docRefreshTick, setDocRefreshTick] = useState<number>(0);
  const [attachedLinkDocs, setAttachedLinkDocs] = useState<OwnershipDocument[]>([]);
  const [pendingUpload, setPendingUpload] = useState<(PendingDocumentAttachment & { docType: string }) | null>(null);
  const [previewAttachedDoc, setPreviewAttachedDoc] = useState<PendingDocumentAttachment | null>(null);

  // Guided 8-Step Wizard State (defaults to 'full' single-screen mode for streamlined linking)
  const [wizardStep, setWizardStep] = useState<number>(1);
  const [wizardViewMode, setWizardViewMode] = useState<'guided' | 'full'>('full');
  const wizardContainerRef = useRef<HTMLDivElement>(null);
  const allocationFormRef = useRef<HTMLDivElement>(null);
  const [isCandidateListCollapsed, setIsCandidateListCollapsed] = useState<boolean>(false);
  const [isFacilityListCollapsed, setIsFacilityListCollapsed] = useState<boolean>(false);

  // Pre-validation state
  const [validationResult, setValidationResult] = useState<RelationshipValidationResultDto | null>(null);
  const [validating, setValidating] = useState<boolean>(false);
  const [submitting, setSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [requiresEsgReview, setRequiresEsgReview] = useState<boolean>(false);

  const isPreselectedCollateral = Boolean(preselectedCollateralId);
  const isPreselectedFacility = Boolean(preselectedFacilityId || preselectedLoanAccountId);

  const initializedSessionKeyRef = useRef<string>('');

  // Load masters on open (guarded so re-renders never wipe in-progress selections)
  useEffect(() => {
    if (!isOpen) {
      initializedSessionKeyRef.current = '';
      setSelectedLoanAccountId('');
      setSelectedCollateralId('');
      setSelectedCustomerId('');
      setAllocatedAmount(0);
      setFacilitySearchQuery('');
      setCollateralSearchQuery('');
      setValidationResult(null);
      setErrorMsg(null);
      setConsentDocumentRef('');
      setPendingUpload(null);
      setPreviewAttachedDoc(null);
      return;
    }

    const sessionKey = `${mode}:${existingLink?.id || ''}:${preselectedCollateralId || ''}:${preselectedFacilityId || preselectedLoanAccountId || ''}`;
    if (initializedSessionKeyRef.current === sessionKey) {
      return;
    }
    initializedSessionKeyRef.current = sessionKey;

    let mounted = true;
    setLoadingInitial(true);
    setErrorMsg(null);
    setEligibleBackendFacilities([]);
    setCandidateFacilities([]);
    setCandidateCollaterals([]);
    setSelectedLoanAccountId('');
    setSelectedCollateralId('');
    setSelectedCustomerId('');
    setAllocatedAmount(0);
    setFacilitySearchQuery('');
    setCollateralSearchQuery('');
    setValidationResult(null);
    setFacilityScope('all_bank');
    setWizardStep(1);
    setRequiresEsgReview(false);
    setConsentDocumentRef('');
    setSubmitWithException(false);
    setShowExceptionForm(false);
    setExceptionType('Missing Mandatory Document');
    setExceptionFailedRequirement('Third-Party Consent and Pledge Agreement / Letter of Consent in DMS');
    setExceptionReason('');
    setExceptionComments('');
    setExceptionTargetDate('');

    Promise.all([
      cimsApi.getCustomers(),
      cimsApi.getFacilities(),
      cimsApi.getCollaterals(),
      cimsApi.getApprovalConfigs().catch(() => []),
    ])
      .then(([custRes, facRes, colRes, cfgRes]: [Customer[], LoanAccount[], Collateral[], ApprovalHierarchyConfig[]]) => {
        if (!mounted) return;
        setCustomers(custRes || []);
        setFacilities(facRes || []);
        setCollaterals(colRes || []);
        setApprovalConfigs(cfgRes || []);
        setLoadingInitial(false);

        // Pre-populate if editing
        if (mode === 'edit' && existingLink) {
          const colId = existingLink.collateralId || '';
          setSelectedCollateralId(colId);
          setSelectedCustomerId(existingLink.customerId || '');
          setSelectedLoanAccountId(existingLink.loanAccountId || '');
          setAllocatedAmount(existingLink.allocatedAmount || 0);
          setLinkageType(existingLink.linkageType || 'Primary');
          setRequiresEsgReview(Boolean(existingLink.requiresEsgReview));
          setEffectiveDate(existingLink.effectiveDate || new Date().toISOString().split('T')[0]);
          setEndDate(existingLink.endDate || '');
          setUtilOrder(existingLink.utilOrder || 1);
          setReinstateOrder(existingLink.reinstateOrder || 1);
          setChangeReason(existingLink.changeReason || '');

          const targetCol = (colRes || []).find((c) => c.id === colId || c.code === colId);
          if (targetCol && existingLink.customerId !== targetCol.customerId) {
            setAllocationMode('cross_customer');
            setFacilityScope('all_bank');
            setTargetCustomerId(existingLink.customerId || '');
          }
          if (existingLink.relationshipToBorrower) {
            setRelationshipToBorrower(existingLink.relationshipToBorrower);
          }
          if (existingLink.pledgeAgreementRef) {
            setPledgeAgreementRef(existingLink.pledgeAgreementRef);
          }
          if (existingLink.consentInfo) {
            setConsentInfo(existingLink.consentInfo);
          }
          if (existingLink.consentDocumentRef) {
            setConsentDocumentRef(existingLink.consentDocumentRef);
          }
          if (existingLink.collateralRank) {
            setCollateralRank((existingLink.collateralRank as any) || '1st');
          }
          if (existingLink.collateralRank === '2nd') {
            setIsFirstDegreeInternal(false);
            setFirstDegreeCollateralId(existingLink.firstDegreeCollateralId || '');
            setFirstDegreeHolderName(existingLink.firstDegreeHolderName || '');
            setFirstDegreeFacilityRef(existingLink.firstDegreeFacilityRef || '');
            setFirstDegreeOutstandingBalance(existingLink.firstDegreeOutstandingBalance);
            setFirstDegreeBalanceAsOfDate(existingLink.firstDegreeBalanceAsOfDate || '');
            setRegisteredMortgageAmount(existingLink.registeredMortgageAmount);
            setMortgageRegistrationNumber(existingLink.mortgageRegistrationNumber || '');
            setMortgageRegistrationDate(existingLink.mortgageRegistrationDate || '');
            setBankNotedAsSecondMortgagee(Boolean(existingLink.bankNotedAsSecondMortgagee));
            setFirstDegreeConfirmationDocId(existingLink.firstDegreeConfirmationDocId || '');
            setFirstDegreeExtractDocId(existingLink.firstDegreeExtractDocId || '');
          }
          if (existingLink.draftPayloadJson) {
            try {
              const draftMeta = JSON.parse(existingLink.draftPayloadJson);
              if (draftMeta && typeof draftMeta === 'object') {
                if (draftMeta.allocationMode) setAllocationMode(draftMeta.allocationMode);
                if (draftMeta.facilityScope) setFacilityScope(draftMeta.facilityScope);
                if (draftMeta.targetCustomerId !== undefined) setTargetCustomerId(String(draftMeta.targetCustomerId || ''));
                if (draftMeta.relationshipToBorrower) setRelationshipToBorrower(draftMeta.relationshipToBorrower);
                if (draftMeta.pledgeAgreementRef !== undefined) setPledgeAgreementRef(String(draftMeta.pledgeAgreementRef || ''));
                if (draftMeta.consentInfo !== undefined) setConsentInfo(String(draftMeta.consentInfo || ''));
                if (draftMeta.consentDocumentRef !== undefined) setConsentDocumentRef(String(draftMeta.consentDocumentRef || ''));
                if (draftMeta.collateralRank) setCollateralRank(draftMeta.collateralRank);
                if (typeof draftMeta.isFirstDegreeInternal === 'boolean') setIsFirstDegreeInternal(draftMeta.isFirstDegreeInternal);
                if (draftMeta.firstDegreeCollateralId !== undefined) setFirstDegreeCollateralId(String(draftMeta.firstDegreeCollateralId || ''));
                if (draftMeta.firstDegreeHolderName !== undefined) setFirstDegreeHolderName(String(draftMeta.firstDegreeHolderName || ''));
                if (draftMeta.firstDegreeFacilityRef !== undefined) setFirstDegreeFacilityRef(String(draftMeta.firstDegreeFacilityRef || ''));
                if (draftMeta.firstDegreeOutstandingBalance !== undefined) setFirstDegreeOutstandingBalance(Number(draftMeta.firstDegreeOutstandingBalance || 0));
                if (draftMeta.firstDegreeBalanceAsOfDate !== undefined) setFirstDegreeBalanceAsOfDate(String(draftMeta.firstDegreeBalanceAsOfDate || ''));
                if (draftMeta.registeredMortgageAmount !== undefined) setRegisteredMortgageAmount(Number(draftMeta.registeredMortgageAmount || 0));
                if (draftMeta.mortgageRegistrationNumber !== undefined) setMortgageRegistrationNumber(String(draftMeta.mortgageRegistrationNumber || ''));
                if (draftMeta.mortgageRegistrationDate !== undefined) setMortgageRegistrationDate(String(draftMeta.mortgageRegistrationDate || ''));
                if (typeof draftMeta.bankNotedAsSecondMortgagee === 'boolean') setBankNotedAsSecondMortgagee(draftMeta.bankNotedAsSecondMortgagee);
                if (draftMeta.firstDegreeConfirmationDocId !== undefined) setFirstDegreeConfirmationDocId(String(draftMeta.firstDegreeConfirmationDocId || ''));
                if (draftMeta.firstDegreeExtractDocId !== undefined) setFirstDegreeExtractDocId(String(draftMeta.firstDegreeExtractDocId || ''));
                if (typeof draftMeta.submitWithException === 'boolean') {
                  setSubmitWithException(draftMeta.submitWithException);
                  setShowExceptionForm(draftMeta.submitWithException);
                }
                if (typeof draftMeta.requiresEsgReview === 'boolean') {
                  setRequiresEsgReview(draftMeta.requiresEsgReview);
                }
                if (draftMeta.exceptionType) setExceptionType(String(draftMeta.exceptionType));
                if (draftMeta.exceptionFailedRequirement) setExceptionFailedRequirement(String(draftMeta.exceptionFailedRequirement));
                if (draftMeta.exceptionReason !== undefined) setExceptionReason(String(draftMeta.exceptionReason || ''));
                if (draftMeta.exceptionComments !== undefined) setExceptionComments(String(draftMeta.exceptionComments || ''));
                if (draftMeta.exceptionTargetDate !== undefined) setExceptionTargetDate(String(draftMeta.exceptionTargetDate || ''));
              }
            } catch {
              // Ignore malformed legacy draft metadata and use top-level columns
            }
          }
        } else if (preselectedCollateralId) {
          setSelectedCollateralId(preselectedCollateralId);
          const c = (colRes || []).find((item) => item.id === preselectedCollateralId || item.code === preselectedCollateralId);
          if (c) {
            if (c.customerId) setSelectedCustomerId(c.customerId);
            if (c.collateralRank === '2nd') {
              setCollateralRank('2nd');
              setIsFirstDegreeInternal(false);
              setFirstDegreeCollateralId(c.firstDegreeCollateralId || '');
              setFirstDegreeHolderName(c.firstDegreeHolderName || '');
              setFirstDegreeFacilityRef(c.firstDegreeFacilityRef || '');
              setFirstDegreeOutstandingBalance(c.firstDegreeOutstandingBalance);
              setFirstDegreeBalanceAsOfDate(c.firstDegreeBalanceAsOfDate || '');
              setRegisteredMortgageAmount(c.registeredMortgageAmount);
              setMortgageRegistrationNumber(c.mortgageRegistrationNumber || '');
              setMortgageRegistrationDate(c.mortgageRegistrationDate || '');
              setBankNotedAsSecondMortgagee(Boolean(c.bankNotedAsSecondMortgagee));
              setFirstDegreeConfirmationDocId(c.firstDegreeConfirmationDocId || '');
              setFirstDegreeExtractDocId(c.firstDegreeExtractDocId || '');
            }
          }
        } else if (preselectedFacilityId || preselectedLoanAccountId) {
          const fid = preselectedLoanAccountId || preselectedFacilityId || '';
          setSelectedLoanAccountId(fid);
          const f = (facRes || []).find((item) => item.id === fid || item.lineCode === fid);
          if (f && f.customerId) {
            setSelectedCustomerId(f.customerId);
          }
        }
      })
      .catch((err) => {
        console.error('Failed to load initial masters:', err);
        if (mounted) {
          setErrorMsg('Failed to load relationship master data. Please close and re-open the dialog.');
          setLoadingInitial(false);
        }
      });

    return () => {
      mounted = false;
    };
  }, [
    isOpen,
    mode,
    existingLink,
    preselectedCollateralId,
    preselectedFacilityId,
    preselectedLoanAccountId,
  ]);

  // Fetch candidate collaterals whenever facility is preselected or selected in Direction 2
  useEffect(() => {
    if (!isOpen || !isPreselectedFacility) return;

    const facId = preselectedLoanAccountId || preselectedFacilityId || selectedLoanAccountId;
    if (!facId) return;

    let active = true;
    setLoadingCandidates(true);
    setCandidateCollateralsError(null);
    const userId = currentUser?.userId || currentUser?.username || undefined;

    cimsApi
      .getEligibleCollateralsForFacility(facId, userId, true)
      .then((cands) => {
        if (active && Array.isArray(cands)) {
          setCandidateCollaterals(cands);
        }
      })
      .catch((err) => {
        console.warn('Failed to load candidate collaterals:', err);
        if (active) {
          setCandidateCollateralsError(err?.message || 'Failed to evaluate candidate collateral records for this facility.');
        }
      })
      .finally(() => {
        if (active) setLoadingCandidates(false);
      });

    return () => {
      active = false;
    };
  }, [isOpen, isPreselectedFacility, preselectedFacilityId, preselectedLoanAccountId, selectedLoanAccountId, candidateReloadCounter, currentUser?.userId, currentUser?.username]);

  // Selected collateral (supports both in-scope full records and restricted cross-branch candidates)
  const selectedCandidate = useMemo(() => {
    const cid = selectedCollateralId || preselectedCollateralId;
    if (!cid) return null;
    return candidateCollaterals.find((c) => c.id === cid || c.code === cid) || null;
  }, [candidateCollaterals, selectedCollateralId, preselectedCollateralId]);

  const selectedCollateral = useMemo(() => {
    if (preselectedCollateral) return preselectedCollateral;
    const cid = selectedCollateralId || preselectedCollateralId;
    if (!cid) return null;
    const localCol = collaterals.find((c) => c.id === cid || c.code === cid);
    if (localCol) return localCol;
    if (selectedCandidate) {
      return {
        id: selectedCandidate.id,
        code: selectedCandidate.code,
        category: selectedCandidate.category,
        type: selectedCandidate.type,
        branch: selectedCandidate.branch || '',
        valuationAmount: Number(selectedCandidate.netCollateralValue || 0),
        haircut: 0,
        status: 'Active',
        customerId: '',
      } as Collateral;
    }
    return null;
  }, [collaterals, selectedCollateralId, preselectedCollateral, preselectedCollateralId, selectedCandidate]);

  // Strict customer-isolated credit facilities
  const availableFacilities = useMemo(() => {
    if (selectedCollateralId && eligibleBackendFacilities.length > 0) {
      return eligibleBackendFacilities;
    }

    const effectiveCustId =
      allocationMode === 'cross_customer' && targetCustomerId
        ? targetCustomerId
        : selectedCustomerId;

    if (!effectiveCustId) {
      return facilities;
    }

    const target = effectiveCustId.trim().toLowerCase();
    const cust = customers.find(
      (c) =>
        (c.id && c.id.trim().toLowerCase() === target) ||
        (c.cif && c.cif.trim().toLowerCase() === target)
    );

    const validIds = new Set<string>();
    validIds.add(target);
    if (cust) {
      if (cust.id) validIds.add(cust.id.trim().toLowerCase());
      if (cust.cif) validIds.add(cust.cif.trim().toLowerCase());
    }

    return facilities.filter((f) => {
      if (!f.customerId) return false;
      const fCust = f.customerId.trim().toLowerCase();
      if (validIds.has(fCust)) return true;
      if (cust) {
        if (cust.id && cust.id.trim().toLowerCase() === fCust) return true;
        if (cust.cif && cust.cif.trim().toLowerCase() === fCust) return true;
      }
      return false;
    });
  }, [
    selectedCollateralId,
    eligibleBackendFacilities,
    allocationMode,
    targetCustomerId,
    selectedCustomerId,
    customers,
    facilities,
  ]);

  // Selected facility
  const selectedFacility = useMemo(
    () => {
      if (preselectedFacility) return preselectedFacility;
      const fid = selectedLoanAccountId || preselectedLoanAccountId || preselectedFacilityId;
      if (!fid) return null;
      const found =
        facilities.find((f) => f.id === fid || f.lineCode === fid || f.loanReference === fid) ||
        availableFacilities.find((f) => f.id === fid);
      if (found) return found;
      const foundCand = candidateFacilities.find(
        (f) => f.id === fid || f.lineCode === fid || f.loanReference === fid
      );
      if (foundCand) {
        return {
          id: foundCand.id,
          lineCode: foundCand.lineCode || foundCand.id,
          loanReference: foundCand.loanReference || foundCand.id,
          customerId: foundCand.customerId || '',
          facilityType: foundCand.facilityType,
          lineCurrency: foundCand.lineCurrency || 'ETB',
          revolvingLine: false,
          lineStartDate: '',
          lineExpiryDate: foundCand.lineExpiryDate || '',
          approvedLimit: foundCand.approvedLimit,
          outstandingBalance: foundCand.outstandingBalance,
          availableAmount: foundCand.availableAmount,
          segment: (foundCand.segment || 'CORPORATE') as any,
          branch: foundCand.branch || 'Addis Ababa Main',
          status: foundCand.status,
          source: 'CBS_SIM',
        } as LoanAccount;
      }
      return null;
    },
    [
      availableFacilities,
      candidateFacilities,
      facilities,
      selectedLoanAccountId,
      preselectedFacility,
      preselectedLoanAccountId,
      preselectedFacilityId,
    ]
  );

  // Selected customer
  const selectedCustomer = useMemo(() => {
    const custId = isPreselectedFacility
      ? selectedFacility?.customerId || selectedCustomerId
      : selectedCustomerId || selectedCollateral?.customerId;
    if (!custId) return null;
    return (
      customers.find(
        (c) =>
          c.id === custId ||
          c.cif === custId ||
          (c.name && c.name.toLowerCase() === custId.toLowerCase())
      ) || null
    );
  }, [customers, isPreselectedFacility, selectedFacility, selectedCollateral, selectedCustomerId]);

  const targetCustomer = useMemo(() => {
    if (!targetCustomerId) return null;
    return (
      customers.find(
        (c) =>
          c.id === targetCustomerId ||
          c.cif === targetCustomerId ||
          (c.name && c.name.toLowerCase() === targetCustomerId.toLowerCase())
      ) || null
    );
  }, [customers, targetCustomerId]);

  // Fetch backend eligible facilities & candidates whenever collateral, target customer, or facility scope changes (Section 35)
  useEffect(() => {
    if (!isOpen || !selectedCollateralId || isPreselectedFacility) {
      if (!isPreselectedFacility) {
        setEligibleBackendFacilities([]);
        setCandidateFacilities([]);
      }
      return;
    }

    let active = true;
    setLoadingEligible(true);
    setEligibleFacilitiesError(null);
    let targetCust: string | undefined = undefined;
    if (facilityScope === 'all_bank') {
      targetCust = 'ALL';
    } else if (facilityScope === 'specific_borrower' || allocationMode === 'cross_customer') {
      targetCust = targetCustomerId || undefined;
    }
    const userId = currentUser?.userId || currentUser?.username || undefined;

    Promise.all([
      cimsApi.getCandidateFacilitiesForCollateral(selectedCollateralId, targetCust, userId),
      cimsApi.getEligibleFacilitiesForCollateral(selectedCollateralId, targetCust, userId)
    ])
      .then(([candList, eligList]) => {
        if (active) {
          if (Array.isArray(candList)) {
            setCandidateFacilities(candList);
          }
          if (Array.isArray(eligList)) {
            setEligibleBackendFacilities(eligList);
          }
        }
      })
      .catch((err) => {
        console.warn('Failed to load candidate facilities:', err);
        if (active) {
          setEligibleFacilitiesError(err?.message || 'Failed to retrieve eligible facilities from Core Banking.');
        }
      })
      .finally(() => {
        if (active) setLoadingEligible(false);
      });

    return () => {
      active = false;
    };
  }, [
    isOpen,
    selectedCollateralId,
    facilityScope,
    facilityScope === 'specific_borrower' ? targetCustomerId : '',
    eligibleReloadCounter,
    isPreselectedFacility,
    currentUser?.userId,
    currentUser?.username,
  ]);

  // Filtered candidate facilities list (Section 35)
  const filteredCandidateFacilities = useMemo(() => {
    let list = candidateFacilities;
    if (facilityStatusFilter === 'ELIGIBLE') {
      list = list.filter((f) => f.candidateStatus === 'ELIGIBLE');
    } else if (facilityStatusFilter === 'REQUIRES_THIRD_PARTY_INFO') {
      list = list.filter((f) => f.candidateStatus === 'REQUIRES_THIRD_PARTY_INFO');
    } else if (facilityStatusFilter === 'DUPLICATE') {
      list = list.filter((f) => f.candidateStatus === 'DUPLICATE' || !f.eligible);
    }

    if (!facilitySearchQuery.trim()) return list;
    const q = facilitySearchQuery.toLowerCase().trim();
    return list.filter((f) => {
      const ref = (f.loanReference || '').toLowerCase();
      const code = (f.lineCode || '').toLowerCase();
      const id = (f.id || '').toLowerCase();
      const type = (f.facilityType || '').toLowerCase();
      const acc = (f.accountNumber || '').toLowerCase();
      const bName = (f.borrowerName || '').toLowerCase();
      const bCif = (f.borrowerCif || '').toLowerCase();
      return (
        ref.includes(q) ||
        code.includes(q) ||
        id.includes(q) ||
        type.includes(q) ||
        acc.includes(q) ||
        bName.includes(q) ||
        bCif.includes(q)
      );
    });
  }, [candidateFacilities, facilityStatusFilter, facilitySearchQuery]);


  // Third-party legal ownership and borrower identity resolution (Relationship-Specific)
  const isThirdParty = useMemo(() => {
    if (validationResult?.thirdParty !== undefined) return validationResult.thirdParty;
    if (selectedCollateral && String(selectedCollateral.ownerType || '').toLowerCase().includes('third')) {
      return true;
    }
    if (selectedCollateral && selectedFacility) {
      const colCust = (selectedCollateral.customerId || '').trim().toLowerCase();
      const facCust = (selectedFacility.customerId || '').trim().toLowerCase();
      if (colCust && facCust && colCust === facCust) return false;
      const facCustomer = customers.find(c => c.id === selectedFacility.customerId || c.cif === selectedFacility.customerId);
      const facCustomerName = (facCustomer?.name || '').trim().toLowerCase();
      const ownerMatches = (selectedCollateral.owners || []).some((o) => {
        const oName = (o.name || '').trim().toLowerCase();
        return oName && (oName === facCust || (facCustomerName && oName === facCustomerName));
      });
      if (ownerMatches) return false;
      return Boolean(colCust && facCust && colCust !== facCust);
    }
    return false;
  }, [validationResult, selectedCollateral, selectedFacility, customers]);

  const legalOwnerNameDisplay = useMemo(() => {
    return (
      validationResult?.legalOwnerName ||
      selectedCollateral?.owners?.map((o) => o.name).filter(Boolean).join(', ') ||
      selectedCustomer?.name ||
      'Collateral Owner'
    );
  }, [validationResult, selectedCollateral, selectedCustomer]);

  const legalOwnerCifDisplay = useMemo(() => {
    return (
      validationResult?.legalOwnerCif ||
      selectedCollateral?.customerId ||
      selectedCustomer?.cif ||
      ''
    );
  }, [validationResult, selectedCollateral, selectedCustomer]);

  const borrowerNameDisplay = useMemo(() => {
    if (validationResult?.borrowerName) return validationResult.borrowerName;
    if (targetCustomer) return targetCustomer.name;
    const facCust = customers.find(
      (c) =>
        c.id === selectedFacility?.customerId ||
        c.cif === selectedFacility?.customerId
    );
    return facCust?.name || selectedFacility?.customerId || 'Borrower';
  }, [validationResult, targetCustomer, customers, selectedFacility]);

  const borrowerCifDisplay = useMemo(() => {
    return (
      validationResult?.borrowerCif ||
      targetCustomer?.cif ||
      selectedFacility?.customerId ||
      ''
    );
  }, [validationResult, targetCustomer, selectedFacility]);

  // Customer isolated collaterals (for generic fallback mode)
  const availableCollaterals = useMemo(() => {
    if (!selectedCustomerId) return collaterals;
    const target = selectedCustomerId.trim().toLowerCase();
    const cust = customers.find(
      (c) =>
        (c.id && c.id.trim().toLowerCase() === target) ||
        (c.cif && c.cif.trim().toLowerCase() === target)
    );
    const validIds = new Set<string>();
    validIds.add(target);
    if (cust) {
      if (cust.id) validIds.add(cust.id.trim().toLowerCase());
      if (cust.cif) validIds.add(cust.cif.trim().toLowerCase());
    }
    return collaterals.filter((c) => {
      if (!c.customerId) return false;
      return validIds.has(c.customerId.trim().toLowerCase());
    });
  }, [collaterals, selectedCustomerId, customers]);

  // Fetch co-collaterals securing the selected facility
  useEffect(() => {
    const facId = selectedFacility?.id || selectedLoanAccountId;
    if (!facId) {
      setFacilitySecuringSummary(null);
      return;
    }
    let active = true;
    setLoadingSecuringSummary(true);
    cimsApi
      .getFacilitySecuringCollaterals(facId)
      .then((res) => {
        if (active) setFacilitySecuringSummary(res);
      })
      .catch((err) => {
        console.warn('Could not load facility securing collaterals:', err);
      })
      .finally(() => {
        if (active) setLoadingSecuringSummary(false);
      });
    return () => {
      active = false;
    };
  }, [selectedFacility?.id, selectedLoanAccountId]);

  // Derived financial computations
  const netCollateralValue = useMemo(() => {
    if (!selectedCollateral) return 0;
    const valuation = Number(selectedCollateral.valuationAmount || 0);
    const haircut = Number(selectedCollateral.haircut ?? 20);
    return Math.round(valuation * (1 - haircut / 100) * 100) / 100;
  }, [selectedCollateral]);

  // Existing other collaterals pledged to this facility (co-collaterals)
  const existingCoCollaterals = useMemo(() => {
    if (!facilitySecuringSummary?.securingCollaterals) return [];
    return facilitySecuringSummary.securingCollaterals.filter((sc) => {
      if (mode === 'edit' && existingLink && (sc.id === existingLink.id || sc.collateralId === existingLink.collateralId)) {
        return false;
      }
      if (selectedCollateralId && (sc.collateralId === selectedCollateralId || sc.collateralCode === selectedCollateralId)) {
        return false;
      }
      return true;
    });
  }, [facilitySecuringSummary, existingLink, mode, selectedCollateralId]);

  // Total allocated to this facility by other existing collaterals
  const priorAllocatedToFacility = useMemo(() => {
    return existingCoCollaterals.reduce((sum, sc) => sum + Number(sc.allocatedAmount || 0), 0);
  }, [existingCoCollaterals]);

  const facilityAlreadyHasPrimary = useMemo(() => {
    return existingCoCollaterals.some((sc) => {
      const st = String(sc.status || '').toLowerCase();
      const isLive = !st || st === 'active' || st.includes('pending');
      return isLive && String(sc.linkageType || '').trim().toLowerCase() === 'primary';
    });
  }, [existingCoCollaterals]);

  useEffect(() => {
    if (facilityAlreadyHasPrimary && linkageType === 'Primary') {
      setLinkageType('Secondary');
    }
  }, [facilityAlreadyHasPrimary, linkageType]);

  // Facility outstanding exposure
  const facilityOutstandingExposure = useMemo(() => {
    return Number(selectedFacility?.outstandingBalance ?? selectedFacility?.approvedLimit ?? 0);
  }, [selectedFacility]);

  // Deficit remaining to reach 100% facility coverage
  const remainingNeededFor100PctCoverage = useMemo(() => {
    return Math.max(0, Math.round((facilityOutstandingExposure - priorAllocatedToFacility) * 100) / 100);
  }, [facilityOutstandingExposure, priorAllocatedToFacility]);

  // Total facility allocated security (prior co-collaterals + proposed allocation)
  const totalFacilityAllocatedWithProposed = useMemo(() => {
    return priorAllocatedToFacility + Number(allocatedAmount || 0);
  }, [priorAllocatedToFacility, allocatedAmount]);

  // Total facility coverage percentage
  const totalFacilityCoveragePct = useMemo(() => {
    if (facilityOutstandingExposure <= 0) return 0;
    return Math.round((totalFacilityAllocatedWithProposed / facilityOutstandingExposure) * 10000) / 100;
  }, [totalFacilityAllocatedWithProposed, facilityOutstandingExposure]);

  // Does total facility coverage exceed 100%?
  const isFacilityCoverageOver100 = useMemo(() => {
    return totalFacilityCoveragePct > 100.01;
  }, [totalFacilityCoveragePct]);

  const priorChargeDeduction = useMemo(() => {
    if (collateralRank !== '2nd') return 0;
    return Number(firstDegreeOutstandingBalance || 0);
  }, [collateralRank, firstDegreeOutstandingBalance]);

  // Rank-Aware Available Collateral Capacity (Rule 2.5)
  const availableCollateralCapacity = useMemo(() => {
    if (!selectedCollateral) return 0;
    const existingAlloc = mode === 'edit' && existingLink ? Number(existingLink.allocatedAmount || 0) : 0;
    const curAlloc = validationResult?.currentActiveAllocations ?? Number(selectedCollateral.currentAllocation || 0);
    const baseAlloc = Math.max(0, curAlloc - existingAlloc);
    const rankCeiling = collateralRank === '2nd'
      ? Math.max(0, netCollateralValue - priorChargeDeduction)
      : netCollateralValue;
    return Math.max(0, Math.round((rankCeiling - baseAlloc) * 100) / 100);
  }, [selectedCollateral, existingLink, mode, validationResult, netCollateralValue, collateralRank, priorChargeDeduction]);

  // Recommended 100% allocation
  const recommended100PctAllocation = useMemo(() => {
    return Math.min(availableCollateralCapacity, remainingNeededFor100PctCoverage);
  }, [availableCollateralCapacity, remainingNeededFor100PctCoverage]);

  const collateralAllocationPct = useMemo(() => {
    if (netCollateralValue <= 0 || allocatedAmount <= 0) return 0;
    return Math.round((allocatedAmount / netCollateralValue) * 10000) / 100;
  }, [allocatedAmount, netCollateralValue]);

  const currentOtherAllocations = useMemo(() => {
    if (!selectedCollateral) return 0;
    const existingAlloc = mode === 'edit' && existingLink ? Number(existingLink.allocatedAmount || 0) : 0;
    const curAlloc = validationResult?.currentActiveAllocations ?? Number(selectedCollateral.currentAllocation || 0);
    return Math.max(0, curAlloc - existingAlloc);
  }, [selectedCollateral, existingLink, mode, validationResult]);

  const projectedCollateralAllocationPct = useMemo(() => {
    if (netCollateralValue <= 0) return 0;
    const projected = currentOtherAllocations + Number(allocatedAmount || 0);
    if (projected <= 0) return 0;
    return Math.round((projected / netCollateralValue) * 10000) / 100;
  }, [currentOtherAllocations, allocatedAmount, netCollateralValue]);

  const isOver100PctCollateral = useMemo(() => {
    const rankCeiling = collateralRank === '2nd'
      ? Math.max(0, netCollateralValue - priorChargeDeduction)
      : netCollateralValue;
    return Number(allocatedAmount || 0) > 0 && (currentOtherAllocations + Number(allocatedAmount || 0)) > (rankCeiling + 0.01);
  }, [collateralRank, netCollateralValue, priorChargeDeduction, currentOtherAllocations, allocatedAmount]);

  const effectiveExceptionType = useMemo(() => {
    if (!submitWithException) return undefined;
    if (isOver100PctCollateral && (!exceptionType || exceptionType === 'Missing Mandatory Document')) {
      return 'Capacity Overflow';
    }
    return exceptionType || 'Missing Mandatory Document';
  }, [submitWithException, isOver100PctCollateral, exceptionType]);

  const remainingCapacity = useMemo(() => {
    if (!selectedCollateral) return 0;
    const existingAlloc = existingLink ? Number(existingLink.allocatedAmount || 0) : 0;
    const currentAlloc = Number(selectedCollateral.currentAllocation || 0);
    const baseAllocated = Math.max(0, currentAlloc - existingAlloc);
    const rankCeiling = collateralRank === '2nd'
      ? Math.max(0, netCollateralValue - priorChargeDeduction)
      : netCollateralValue;
    return Math.max(0, Math.round((rankCeiling - baseAllocated - allocatedAmount) * 100) / 100);
  }, [selectedCollateral, existingLink, netCollateralValue, allocatedAmount, collateralRank, priorChargeDeduction]);

  const isSecondDegreeCeilingExceeded = useMemo(() => {
    if (collateralRank !== '2nd') return false;
    const rankCeiling = Math.max(0, netCollateralValue - priorChargeDeduction);
    const existingAlloc = existingLink ? Number(existingLink.allocatedAmount || 0) : 0;
    const currentAlloc = Number(selectedCollateral?.currentAllocation || 0);
    const otherAlloc = Math.max(0, currentAlloc - existingAlloc);
    return (otherAlloc + allocatedAmount) > rankCeiling;
  }, [collateralRank, netCollateralValue, priorChargeDeduction, existingLink, selectedCollateral, allocatedAmount]);

  // Filtered candidate collaterals (for facility-first mode)
  const filteredCandidateCollaterals = useMemo(() => {
    let list = candidateCollaterals;
    if (collateralStatusFilter === 'ELIGIBLE') {
      list = list.filter((c) => c.eligible && !c.thirdParty);
    } else if (collateralStatusFilter === 'REQUIRES_THIRD_PARTY_INFO') {
      list = list.filter((c) => c.thirdParty || c.candidateStatus === 'REQUIRES_THIRD_PARTY_INFO');
    } else if (collateralStatusFilter === 'DUPLICATE') {
      list = list.filter((c) => c.alreadyLinked || !c.eligible);
    }

    if (!collateralSearchQuery.trim()) return list;
    const q = collateralSearchQuery.toLowerCase().trim();
    return list.filter((cand) => {
      const code = (cand.code || '').toLowerCase();
      const id = (cand.id || '').toLowerCase();
      const type = (cand.type || '').toLowerCase();
      const cat = (cand.category || '').toLowerCase();
      const owner = (cand.legalOwnerNames || cand.customerName || '').toLowerCase();
      const rel = (cand.ownerRelationship || '').toLowerCase();
      return code.includes(q) || id.includes(q) || type.includes(q) || cat.includes(q) || owner.includes(q) || rel.includes(q);
    });
  }, [candidateCollaterals, collateralStatusFilter, collateralSearchQuery]);

  const handleSelectCollateral = (candId: string) => {
    setSelectedCollateralId(candId);
    const found = candidateCollaterals.find((c) => c.id === candId || c.code === candId);
    const fullCol = collaterals.find((c) => c.id === candId || c.code === candId);
    if (fullCol?.collateralRank === '2nd') {
      setCollateralRank('2nd');
      setIsFirstDegreeInternal(false);
      setFirstDegreeCollateralId(fullCol.firstDegreeCollateralId || '');
      setFirstDegreeHolderName(fullCol.firstDegreeHolderName || '');
      setFirstDegreeFacilityRef(fullCol.firstDegreeFacilityRef || '');
      setFirstDegreeOutstandingBalance(fullCol.firstDegreeOutstandingBalance);
      setFirstDegreeBalanceAsOfDate(fullCol.firstDegreeBalanceAsOfDate || '');
      setRegisteredMortgageAmount(fullCol.registeredMortgageAmount);
      setMortgageRegistrationNumber(fullCol.mortgageRegistrationNumber || '');
      setMortgageRegistrationDate(fullCol.mortgageRegistrationDate || '');
      setBankNotedAsSecondMortgagee(Boolean(fullCol.bankNotedAsSecondMortgagee));
      setFirstDegreeConfirmationDocId(fullCol.firstDegreeConfirmationDocId || '');
      setFirstDegreeExtractDocId(fullCol.firstDegreeExtractDocId || '');
    }
    if (found && found.eligible) {
      const facBalance = selectedFacility?.outstandingBalance ?? 0;
      const defAlloc = recommended100PctAllocation > 0 ? recommended100PctAllocation : Math.min(
        found.availableCapacity,
        facBalance > 0 ? facBalance : found.availableCapacity
      );
      if (allocatedAmount <= 0) {
        setAllocatedAmount(defAlloc > 0 ? defAlloc : found.availableCapacity);
      }
    }
    setWizardStep(1);
    setTimeout(() => {
      wizardContainerRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }, 100);
  };

  const handleSelectFacility = (facId: string) => {
    setSelectedLoanAccountId(facId);
    const foundCand = candidateFacilities.find((f) => f.id === facId || f.lineCode === facId || f.loanReference === facId);
    const fullFac = facilities.find((f) => f.id === facId || f.lineCode === facId || f.loanReference === facId);
    const effFac = fullFac || (foundCand ? {
      id: foundCand.id,
      lineCode: foundCand.lineCode || foundCand.id,
      loanReference: foundCand.loanReference || foundCand.id,
      customerId: foundCand.customerId || '',
      facilityType: foundCand.facilityType,
      lineCurrency: foundCand.lineCurrency || 'ETB',
      revolvingLine: false,
      lineStartDate: '',
      lineExpiryDate: foundCand.lineExpiryDate || '',
      approvedLimit: foundCand.approvedLimit,
      outstandingBalance: foundCand.outstandingBalance,
      availableAmount: foundCand.availableAmount,
      segment: (foundCand.segment || 'CORPORATE') as any,
      branch: foundCand.branch || 'Addis Ababa Main',
      status: foundCand.status,
      source: 'CBS_SIM',
    } as LoanAccount : null);

    if (foundCand && foundCand.thirdParty) {
      setAllocationMode('cross_customer');
      if (foundCand.customerId) {
        setTargetCustomerId(foundCand.customerId);
      }
    } else if (effFac && selectedCollateral && effFac.customerId !== selectedCollateral.customerId) {
      setAllocationMode('cross_customer');
      setTargetCustomerId(effFac.customerId);
    } else {
      setAllocationMode('borrower');
    }

    if (effFac) {
      const defAlloc = recommended100PctAllocation > 0 ? recommended100PctAllocation : Math.min(
        availableCollateralCapacity,
        effFac.outstandingBalance > 0 ? effFac.outstandingBalance : availableCollateralCapacity
      );
      if (allocatedAmount <= 0 && defAlloc > 0) {
        setAllocatedAmount(defAlloc);
      }
    }

    setWizardStep(1);
    setTimeout(() => {
      wizardContainerRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }, 100);
  };

  // Auto-validate whenever selections or amount change
  useEffect(() => {
    if (!selectedCollateralId || !selectedLoanAccountId || allocatedAmount <= 0) {
      setValidationResult(null);
      return;
    }

    const payload: RelationshipRequestDto = {
      id: mode === 'edit' && existingLink ? existingLink.id : undefined,
      collateralId: selectedCollateralId,
      loanAccountId: selectedLoanAccountId,
      facilityId: selectedFacility?.id,
      allocatedAmount: Number(allocatedAmount),
      linkageType,
      utilOrder,
      reinstateOrder,
      effectiveDate,
      endDate: endDate || undefined,
      changeReason: changeReason || (mode === 'create' ? 'Initial relationship validation' : 'Allocation adjustment'),
      borrowerCustomerId: selectedFacility?.customerId || (allocationMode === 'cross_customer' ? targetCustomerId : undefined),
      relationshipToBorrower: allocationMode === 'cross_customer' || isThirdParty ? (relationshipToBorrower || 'Guarantor') : undefined,
      pledgeAgreementRef: allocationMode === 'cross_customer' || isThirdParty ? (pledgeAgreementRef || undefined) : undefined,
      consentInfo: allocationMode === 'cross_customer' || isThirdParty ? (consentInfo || undefined) : undefined,
      consentDocumentRef: consentDocumentRef || undefined,
      thirdPartyPledge: allocationMode === 'cross_customer' || isThirdParty,
      relationshipContext: isThirdParty ? 'Third-party' : 'Borrower-owned',
      finalSubmission: false,
      collateralRank,
      isFirstDegreeInternal: collateralRank === '2nd' ? isFirstDegreeInternal : undefined,
      firstDegreeCollateralId: (collateralRank === '2nd' && isFirstDegreeInternal) ? firstDegreeCollateralId : undefined,
      firstDegreeHolderName: (collateralRank === '2nd' && !isFirstDegreeInternal) ? firstDegreeHolderName : (collateralRank === '2nd' ? 'Dashen Bank S.C.' : undefined),
      firstDegreeFacilityRef: collateralRank === '2nd' ? firstDegreeFacilityRef : undefined,
      firstDegreeOutstandingBalance: collateralRank === '2nd' ? firstDegreeOutstandingBalance : undefined,
      firstDegreeBalanceAsOfDate: collateralRank === '2nd' ? firstDegreeBalanceAsOfDate : undefined,
      registeredMortgageAmount: collateralRank === '2nd' ? registeredMortgageAmount : undefined,
      mortgageRegistrationNumber: collateralRank === '2nd' ? mortgageRegistrationNumber : undefined,
      mortgageRegistrationDate: collateralRank === '2nd' ? mortgageRegistrationDate : undefined,
      bankNotedAsSecondMortgagee: collateralRank === '2nd' ? bankNotedAsSecondMortgagee : undefined,
      firstDegreeConfirmationDocId: collateralRank === '2nd' ? firstDegreeConfirmationDocId : undefined,
      firstDegreeExtractDocId: collateralRank === '2nd' ? firstDegreeExtractDocId : undefined,
      submitWithException,
      exceptionType: effectiveExceptionType,
      exceptionReason: submitWithException ? exceptionReason : undefined,
      exceptionComments: submitWithException ? exceptionComments : undefined,
      exceptionTargetDate: submitWithException ? exceptionTargetDate : undefined,
      requiresEsgReview,
    };

    let active = true;
    setValidating(true);

    const timer = setTimeout(() => {
      cimsApi
        .validateCollateralFacilityLink(payload)
        .then((res) => {
          if (active) setValidationResult(res);
        })
        .catch((err) => {
          console.warn('Pre-validation failed:', err);
        })
        .finally(() => {
          if (active) setValidating(false);
        });
    }, 250);

    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [
    selectedCollateralId,
    selectedLoanAccountId,
    allocatedAmount,
    linkageType,
    utilOrder,
    reinstateOrder,
    effectiveDate,
    endDate,
    changeReason,
    allocationMode,
    targetCustomerId,
    relationshipToBorrower,
    pledgeAgreementRef,
    consentInfo,
    mode,
    existingLink,
    selectedFacility?.id,
    selectedFacility?.customerId,
    isThirdParty,
    collateralRank,
    isFirstDegreeInternal,
    firstDegreeCollateralId,
    firstDegreeHolderName,
    firstDegreeFacilityRef,
    firstDegreeOutstandingBalance,
    firstDegreeBalanceAsOfDate,
    registeredMortgageAmount,
    mortgageRegistrationNumber,
    mortgageRegistrationDate,
    bankNotedAsSecondMortgagee,
    firstDegreeConfirmationDocId,
    firstDegreeExtractDocId,
    submitWithException,
    exceptionType,
    exceptionReason,
    consentDocumentRef,
    docRefreshTick,
  ]);

  // Fetch attached DMS documents for selected collateral / draft link
  useEffect(() => {
    if (!isOpen || !selectedCollateralId) {
      setAttachedLinkDocs([]);
      return;
    }
    let active = true;
    const targetCol = collaterals.find((c) => c.id === selectedCollateralId || c.code === selectedCollateralId);
    const colIds = new Set(
      [selectedCollateralId, targetCol?.id, targetCol?.code, existingLink?.id].filter(Boolean) as string[]
    );
    cimsApi
      .getDocuments()
      .then((docs) => {
        if (!active || !Array.isArray(docs)) return;
        const matching = docs.filter(
          (d) =>
            (d.collateralId && colIds.has(d.collateralId)) ||
            (d.entityId && colIds.has(d.entityId)) ||
            (consentDocumentRef && d.id === consentDocumentRef)
        );
        setAttachedLinkDocs(matching);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [isOpen, selectedCollateralId, collaterals, existingLink?.id, consentDocumentRef, docRefreshTick]);

  const adminExceptionTypes = useMemo(() => {
    const defaults = [
      'Missing Mandatory Document',
      'Third-Party Pledge Waiver',
      'Valuation Delay',
      'Capacity Overflow',
      'Unapproved Insurer',
      'Underinsured Collateral',
    ];
    const configured = (approvalConfigs || [])
      .filter((cfg) => (cfg.workflowKind || '').toUpperCase() === 'EXCEPTION')
      .map((cfg) => cfg.exceptionType || cfg.transactionType || cfg.workflowName)
      .filter((v): v is string => Boolean(v && v.trim() && !['EXCEPTION', 'APPROVE_EXCEPTION', 'CimsException', 'Exception Request'].includes(v.trim())));
    return Array.from(new Set([...defaults, ...configured]));
  }, [approvalConfigs]);

  const hasVerifiedThirdPartyDoc = useMemo(() => {
    if (validationResult?.attachedDocumentId || validationResult?.attachedDocumentName) return true;
    if (consentDocumentRef) return true;
    return attachedLinkDocs.some((d) => {
      const txt = `${d.type || ''} ${d.name || ''} ${d.fileName || ''}`.toLowerCase();
      return txt.includes('pledge') || txt.includes('consent') || txt.includes('third-party') || txt.includes('third party') || txt.includes('tripartite') || txt.includes('board resolution');
    });
  }, [validationResult, consentDocumentRef, attachedLinkDocs]);

  const handleInlineDocSelect = (file: File, explicitDocType?: string) => {
    const targetCol = selectedCollateral || collaterals.find((c) => c.id === selectedCollateralId || c.code === selectedCollateralId);
    if (!targetCol?.id) {
      setErrorMsg('Please select a collateral asset before attaching a document.');
      return;
    }
    setErrorMsg(null);
    const chosenType = (explicitDocType || inlineDocType || 'Third-Party Pledge Agreement').trim();
    const reader = new FileReader();
    reader.onload = () => {
      const raw = String(reader.result || '');
      const base64 = raw.includes(',') ? raw.split(',')[1] : raw;
      setPendingUpload({
        fileName: file.name,
        fileSize: file.size,
        fileContent: base64,
        mimeType: file.type || 'application/pdf',
        requirementName: chosenType,
        docType: chosenType,
      });
    };
    reader.onerror = () => setErrorMsg('Could not read the selected file for preview.');
    reader.readAsDataURL(file);
  };

  const confirmPendingLinkDocUpload = async () => {
    if (!pendingUpload) return;
    const targetCol = selectedCollateral || collaterals.find((c) => c.id === selectedCollateralId || c.code === selectedCollateralId);
    if (!targetCol?.id) return;
    setInlineDocUploading(true);
    setErrorMsg(null);
    try {
      const uploaded = await cimsApi.uploadDocument(
        'Collateral',
        targetCol.id,
        pendingUpload.fileName,
        pendingUpload.docType || 'Third-Party Pledge Agreement',
        undefined,
        currentUser?.userId || currentUser?.username || 'CRO_OFFICER',
        {
          fileName: pendingUpload.fileName,
          fileSize: pendingUpload.fileSize,
          contentType: pendingUpload.mimeType || 'application/pdf',
          fileContent: pendingUpload.fileContent,
        }
      );
      if (uploaded?.id) {
        setConsentDocumentRef(uploaded.id);
      }
      setPendingUpload(null);
      setDocRefreshTick((t) => t + 1);
    } catch (err: any) {
      setErrorMsg(err?.message || 'Failed to upload missing document.');
    } finally {
      setInlineDocUploading(false);
    }
  };

  const handleSaveDraft = async () => {
    setErrorMsg(null);
    if (!selectedCollateralId || !selectedLoanAccountId) {
      setErrorMsg('Select both a collateral and a facility before saving a draft.');
      return;
    }
    const targetCol = selectedCollateral || collaterals.find((c) => c.id === selectedCollateralId || c.code === selectedCollateralId);
    const payload: RelationshipRequestDto = {
      id: mode === 'edit' && existingLink ? existingLink.id : undefined,
      collateralId: targetCol?.id || selectedCollateralId,
      loanAccountId: selectedLoanAccountId,
      facilityId: selectedFacility?.id,
      allocatedAmount: Number(allocatedAmount || 0),
      linkageType,
      utilOrder: Number(utilOrder),
      reinstateOrder: Number(reinstateOrder),
      effectiveDate,
      endDate: endDate || undefined,
      changeReason: changeReason || 'Saved as Draft',
      source: 'CIMS',
      status: 'Draft',
      isDraft: true,
      finalSubmission: false,
      requiresEsgReview,
      draftPayloadJson: JSON.stringify({
        allocationMode,
        facilityScope,
        targetCustomerId,
        requiresEsgReview,
        relationshipToBorrower: isThirdParty ? (relationshipToBorrower || 'Guarantor') : undefined,
        pledgeAgreementRef: isThirdParty ? (pledgeAgreementRef || undefined) : undefined,
        consentInfo: isThirdParty ? (consentInfo || undefined) : undefined,
        consentDocumentRef: consentDocumentRef || undefined,
        collateralRank,
        isFirstDegreeInternal: collateralRank === '2nd' ? isFirstDegreeInternal : undefined,
        firstDegreeCollateralId: (collateralRank === '2nd' && isFirstDegreeInternal) ? firstDegreeCollateralId : undefined,
        firstDegreeHolderName: (collateralRank === '2nd' && !isFirstDegreeInternal) ? firstDegreeHolderName : undefined,
        firstDegreeFacilityRef: collateralRank === '2nd' ? firstDegreeFacilityRef : undefined,
        firstDegreeOutstandingBalance: collateralRank === '2nd' ? firstDegreeOutstandingBalance : undefined,
        firstDegreeBalanceAsOfDate: collateralRank === '2nd' ? firstDegreeBalanceAsOfDate : undefined,
        registeredMortgageAmount: collateralRank === '2nd' ? registeredMortgageAmount : undefined,
        mortgageRegistrationNumber: collateralRank === '2nd' ? mortgageRegistrationNumber : undefined,
        mortgageRegistrationDate: collateralRank === '2nd' ? mortgageRegistrationDate : undefined,
        bankNotedAsSecondMortgagee: collateralRank === '2nd' ? bankNotedAsSecondMortgagee : undefined,
        firstDegreeConfirmationDocId: collateralRank === '2nd' ? firstDegreeConfirmationDocId : undefined,
        firstDegreeExtractDocId: collateralRank === '2nd' ? firstDegreeExtractDocId : undefined,
        submitWithException,
        exceptionType: submitWithException ? exceptionType : undefined,
        exceptionFailedRequirement: submitWithException ? exceptionFailedRequirement : undefined,
        exceptionReason: submitWithException ? exceptionReason : undefined,
        exceptionComments: submitWithException ? exceptionComments : undefined,
        exceptionTargetDate: submitWithException ? exceptionTargetDate : undefined,
      }),
      borrowerCustomerId: selectedFacility?.customerId,
      relationshipToBorrower: isThirdParty ? (relationshipToBorrower || 'Guarantor') : undefined,
      pledgeAgreementRef: isThirdParty ? (pledgeAgreementRef || undefined) : undefined,
      consentInfo: isThirdParty ? (consentInfo || undefined) : undefined,
      consentDocumentRef: consentDocumentRef || undefined,
      thirdPartyPledge: isThirdParty,
      relationshipContext: isThirdParty ? 'Third-party' : 'Borrower-owned',
      collateralRank,
    };
    setSubmitting(true);
    const userId = currentUser?.userId || currentUser?.username || 'CRO_OFFICER';
    try {
      if (mode === 'edit' && existingLink?.id) {
        await cimsApi.updateCollateralFacilityLink(existingLink.id, payload, userId);
      } else {
        await cimsApi.createCollateralFacilityLink(payload, userId);
      }
      setSubmitting(false);
      onSuccess();
      onClose();
    } catch (err: any) {
      setSubmitting(false);
      setErrorMsg(err?.message || 'Failed to save draft relationship.');
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);

    if (!selectedCollateralId) {
      setErrorMsg('Please select a valid collateral asset.');
      return;
    }
    if (!selectedLoanAccountId) {
      setErrorMsg('Please select an eligible credit facility.');
      return;
    }
    if (allocatedAmount <= 0) {
      setErrorMsg('Allocated collateral amount must be greater than zero.');
      return;
    }
    if (isThirdParty && !hasVerifiedThirdPartyDoc && !submitWithException) {
      setErrorMsg('Third-Party Documentation Rule Violation: Please attach a Third-Party Pledge Agreement / Letter of Consent in DMS, or submit via Exception Path with business justification.');
      return;
    }
    if (isOver100PctCollateral && !submitWithException) {
      const rankCeiling = collateralRank === '2nd' ? Math.max(0, netCollateralValue - priorChargeDeduction) : netCollateralValue;
      const excess = (currentOtherAllocations + Number(allocatedAmount || 0)) - rankCeiling;
      setErrorMsg(`Allocation Capacity Rule Violation: Projected allocation (${projectedCollateralAllocationPct.toFixed(1)}% of NSV, excess ETB ${formatEtbNumber(excess)}) exceeds 100% capacity (ETB ${formatEtbNumber(rankCeiling)}). Reduce allocation or choose "Request >100% Exception (RM / BRMGR)".`);
      setShowExceptionForm(true);
      setExceptionType('Capacity Overflow');
      setExceptionFailedRequirement('Collateral Allocation Capacity (<= 100% of NSV)');
      return;
    }
    if (submitWithException && !exceptionReason.trim()) {
      setErrorMsg('Exception Justification Rule Violation: Business justification / reason is mandatory when submitting via Exception Path.');
      return;
    }
    if (mode === 'edit' && !isEditingDraft && !changeReason.trim()) {
      setErrorMsg('Audit Trail Rule Violation: Please specify a Change Reason for modifying this facility-collateral relationship.');
      return;
    }

    const targetCol = selectedCollateral || collaterals.find((c) => c.id === selectedCollateralId || c.code === selectedCollateralId);

    const payload: RelationshipRequestDto = {
      id: mode === 'edit' && existingLink ? existingLink.id : undefined,
      collateralId: targetCol?.id || selectedCollateralId,
      loanAccountId: selectedLoanAccountId,
      facilityId: selectedFacility?.id,
      allocatedAmount: Number(allocatedAmount),
      linkageType,
      utilOrder: Number(utilOrder),
      reinstateOrder: Number(reinstateOrder),
      effectiveDate,
      endDate: endDate || undefined,
      changeReason: changeReason || (mode === 'create' ? 'Initial relationship linkage' : 'Allocation maintenance'),
      source: 'CIMS',
      borrowerCustomerId: selectedFacility?.customerId || (allocationMode === 'cross_customer' ? targetCustomerId : undefined),
      relationshipToBorrower: allocationMode === 'cross_customer' || isThirdParty ? (relationshipToBorrower || 'Guarantor') : undefined,
      pledgeAgreementRef: allocationMode === 'cross_customer' || isThirdParty ? (pledgeAgreementRef || undefined) : undefined,
      consentInfo: allocationMode === 'cross_customer' || isThirdParty ? (consentInfo || undefined) : undefined,
      consentDocumentRef: consentDocumentRef || validationResult?.attachedDocumentId || undefined,
      thirdPartyPledge: allocationMode === 'cross_customer' || isThirdParty,
      relationshipContext: isThirdParty ? 'Third-party' : 'Borrower-owned',
      finalSubmission: true,
      isDraft: false,
      draftPayloadJson: undefined,
      collateralRank,
      isFirstDegreeInternal: collateralRank === '2nd' ? isFirstDegreeInternal : undefined,
      firstDegreeCollateralId: (collateralRank === '2nd' && isFirstDegreeInternal) ? firstDegreeCollateralId : undefined,
      firstDegreeHolderName: (collateralRank === '2nd' && !isFirstDegreeInternal) ? firstDegreeHolderName : (collateralRank === '2nd' ? 'Dashen Bank S.C.' : undefined),
      firstDegreeFacilityRef: collateralRank === '2nd' ? firstDegreeFacilityRef : undefined,
      firstDegreeOutstandingBalance: collateralRank === '2nd' ? firstDegreeOutstandingBalance : undefined,
      firstDegreeBalanceAsOfDate: collateralRank === '2nd' ? firstDegreeBalanceAsOfDate : undefined,
      registeredMortgageAmount: collateralRank === '2nd' ? registeredMortgageAmount : undefined,
      mortgageRegistrationNumber: collateralRank === '2nd' ? mortgageRegistrationNumber : undefined,
      mortgageRegistrationDate: collateralRank === '2nd' ? mortgageRegistrationDate : undefined,
      bankNotedAsSecondMortgagee: collateralRank === '2nd' ? bankNotedAsSecondMortgagee : undefined,
      firstDegreeConfirmationDocId: collateralRank === '2nd' ? firstDegreeConfirmationDocId : undefined,
      firstDegreeExtractDocId: collateralRank === '2nd' ? firstDegreeExtractDocId : undefined,
      submitWithException,
      exceptionType: effectiveExceptionType,
      exceptionReason: submitWithException ? exceptionReason : undefined,
      exceptionComments: submitWithException ? exceptionComments : undefined,
      exceptionTargetDate: submitWithException ? exceptionTargetDate : undefined,
      requiresEsgReview,
    };

    setSubmitting(true);
    const userId = currentUser?.userId || currentUser?.username || 'CRO_OFFICER';

    try {
      if (mode === 'edit' && existingLink?.id) {
        await cimsApi.updateCollateralFacilityLink(existingLink.id, payload, userId);
      } else {
        await cimsApi.createCollateralFacilityLink(payload, userId);
      }
      setSubmitting(false);
      onSuccess();
      onClose();
    } catch (err: any) {
      setSubmitting(false);
      setErrorMsg(err.message || 'Failed to submit relationship link.');
    }
  };

  const getStepTitle = (step: number) => {
    switch (step) {
      case 1: return 'Relationship Context';
      case 2: return 'Security Degree & Priority';
      case 3: return 'Third-Party Arrangement';
      case 4: return 'Senior Charge Details';
      case 5: return 'Financial Allocation & Limits';
      case 6: return 'Documents & DMS Evidence';
      case 7: return 'Pre-Validation';
      case 8: return 'Final Review & Submit';
      default: return 'Linkage Wizard';
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-sm animate-fadeIn">
      <div className="relative w-full max-w-4xl max-h-[94vh] bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 rounded-2xl shadow-2xl flex flex-col overflow-hidden text-xs">
        {/* Header */}
        <div className="px-6 py-4 border-b border-slate-100 dark:border-slate-800 bg-[#102E4A] text-white flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-white/10 text-white flex items-center justify-center text-lg font-bold border border-white/20">
              <LinkIcon className="w-5 h-5 text-blue-300" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h3 className="text-base font-bold text-white">
                  {mode === 'edit'
                    ? 'Maintain Loan–Collateral Relationship'
                    : isPreselectedFacility
                      ? 'Link Collateral Asset to Credit Facility'
                      : isPreselectedCollateral
                        ? 'Link Credit Facility to Collateral Asset'
                        : 'Create Loan–Collateral Relationship'}
                </h3>
                <span className="text-[10px] px-2 py-0.5 rounded-full font-bold bg-blue-500/20 text-blue-200 border border-blue-400/30">
                  {isPreselectedFacility ? 'Direction 2: Facility → Collateral' : 'Direction 1: Collateral → Facility'}
                </span>
              </div>
              <p className="text-xs text-blue-200/80 mt-0.5">
                {isPreselectedFacility && selectedFacility
                  ? `Pledging security for ${selectedFacility.facilityType} (${selectedFacility.loanReference}) belonging to ${selectedCustomer?.name || selectedFacility.customerId}`
                  : selectedCollateral
                    ? `Linking collateral ${selectedCollateral.code} (${selectedCollateral.type || selectedCollateral.category}) to authorized credit facilities`
                    : 'Link collateral with live exposure & document checks'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1 rounded-lg text-slate-300 hover:text-white hover:bg-white/10 transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Content Body */}
        <form
          onSubmit={handleSubmit}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && (e.target as HTMLElement)?.tagName === 'INPUT') {
              e.preventDefault();
            }
          }}
          className="flex-1 overflow-y-auto p-6 space-y-5"
        >
          {errorMsg && (
            <div className="p-3 bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-800 rounded-xl text-red-700 dark:text-red-300 text-xs flex items-center gap-2">
              <AlertTriangle className="w-4 h-4 text-red-600 shrink-0" />
              <span>{errorMsg}</span>
            </div>
          )}

          {loadingInitial ? (
            <div className="py-12 text-center text-xs text-slate-500">
              <div className="w-6 h-6 border-2 border-blue-600 border-t-transparent rounded-full animate-spin mx-auto mb-2" />
              Loading master relationships, facilities, and active collateral portfolio...
            </div>
          ) : (
            <>
              {/* ============================================================== */}
              {/* ENTRY POINT 1: FACILITY-FIRST VIEW (Direction 2: Facility -> Col) */}
              {/* ============================================================== */}
              {isPreselectedFacility && selectedFacility && (
                <div className="space-y-4">
                  {/* FACILITY MASTER CARD */}
                  <div className="p-4 bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 rounded-xl space-y-3">
                    <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700/60 pb-2">
                      <div className="flex items-center gap-2">
                        <CreditCard className="w-4 h-4 text-blue-600" />
                        <span className="text-xs font-bold text-slate-800 dark:text-slate-200 uppercase tracking-wider">
                          Target Credit Facility Master Details
                        </span>
                        <span className="text-[10px] px-2 py-0.5 rounded-full font-bold bg-blue-100 text-blue-800 dark:bg-blue-900/50 dark:text-blue-300">
                          {selectedFacility.facilityType}
                        </span>
                      </div>
                      <div className="flex items-center gap-2 font-mono text-xs">
                        <span className="text-slate-500">Line Code:</span>
                        <span className="px-2 py-0.5 rounded font-bold bg-slate-200 dark:bg-slate-700 text-slate-900 dark:text-white">
                          {selectedFacility.lineCode || selectedFacility.id}
                        </span>
                      </div>
                    </div>

                    <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
                      <div>
                        <span className="text-slate-500 block text-[11px]">Primary Borrower:</span>
                        <strong className="text-slate-900 dark:text-white">
                          {selectedCustomer?.name || selectedFacility.customerId}{' '}
                          {selectedCustomer?.cif ? `(${selectedCustomer.cif})` : ''}
                        </strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Loan Reference:</span>
                        <strong className="font-mono text-slate-900 dark:text-white">{selectedFacility.loanReference}</strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Operating Branch / Segment:</span>
                        <strong className="text-slate-900 dark:text-white">
                          {selectedFacility.branch} • {selectedFacility.segment}
                        </strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Facility Currency:</span>
                        <strong className="text-blue-700 dark:text-blue-400 font-semibold">{selectedFacility.lineCurrency || 'ETB'}</strong>
                      </div>

                      <div>
                        <span className="text-slate-500 block text-[11px]">Approved Limit:</span>
                        <strong className="text-slate-900 dark:text-white font-bold tabular-nums">
                          ETB {formatEtbNumber(Number(selectedFacility.approvedLimit || 0))}
                        </strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Outstanding Balance (Exposure):</span>
                        <strong className="text-amber-800 dark:text-amber-400 font-bold tabular-nums">
                          ETB {formatEtbNumber(Number(selectedFacility.outstandingBalance || 0))}
                        </strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Pledged Collateral Contribution:</span>
                        <strong className="text-emerald-700 dark:text-emerald-400 font-bold tabular-nums">
                          ETB {formatEtbNumber(Number(selectedFacility.collateralContribution || 0))}
                        </strong>
                      </div>
                      <div>
                        <span className="text-slate-500 block text-[11px]">Collateral Coverage %:</span>
                        <strong className="text-indigo-700 dark:text-indigo-400 font-bold">
                          {Number(selectedFacility.collateralPct || 0).toFixed(1)}%
                        </strong>
                      </div>
                    </div>
                  </div>

                  {/* CO-COLLATERALS ALREADY SECURING THIS LOAN FACILITY */}
                  {existingCoCollaterals.length > 0 && (
                    <div className="p-3.5 rounded-xl bg-indigo-50/60 dark:bg-indigo-950/40 border border-indigo-200 dark:border-indigo-800 space-y-2.5">
                      <div className="flex items-center justify-between">
                        <span className="text-xs font-bold text-indigo-950 dark:text-indigo-200 uppercase tracking-wider flex items-center gap-1.5">
                          <ShieldCheck className="w-4 h-4 text-indigo-600" />
                          Existing Securities Pledged to this Facility ({existingCoCollaterals.length} Co-Collaterals)
                        </span>
                        <span className="text-[11px] font-semibold text-indigo-700 dark:text-indigo-300">
                          Current Secured: ETB {formatEtbNumber(priorAllocatedToFacility)} ({((priorAllocatedToFacility / (facilityOutstandingExposure || 1)) * 100).toFixed(1)}% Coverage)
                        </span>
                      </div>
                      <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-2 text-xs">
                        {existingCoCollaterals.map((cc) => (
                          <div key={cc.id} className="p-2 bg-white dark:bg-slate-800 rounded-lg border border-indigo-100 dark:border-indigo-900/60 flex items-center justify-between shadow-2xs">
                            <div>
                              <div className="font-bold text-[#102E4A] dark:text-blue-300 font-mono text-[11px]">
                                {cc.collateralCode || cc.collateralId}
                              </div>
                              <div className="text-[10px] text-slate-500">
                                {cc.collateralType || 'Asset'} • {cc.linkageType || 'Primary'}
                              </div>
                            </div>
                            <div className="text-right">
                              <div className="font-bold tabular-nums text-slate-900 dark:text-white text-[11px]">
                                ETB {formatEtbNumber(Number(cc.allocatedAmount || 0))}
                              </div>
                              <div className="text-[10px] text-emerald-600 dark:text-emerald-400 font-medium">
                                {cc.facilityCoveragePct ? `${cc.facilityCoveragePct.toFixed(1)}% Loan Cov` : 'Active'}
                              </div>
                            </div>
                          </div>
                        ))}
                      </div>
                      <div className="text-[11px] text-indigo-800 dark:text-indigo-300 flex items-center justify-between pt-1 border-t border-indigo-100 dark:border-indigo-900/40">
                        <span>Deficit to Exactly 100% Loan Coverage:</span>
                        <strong className="font-mono text-indigo-900 dark:text-white">
                          ETB {formatEtbNumber(remainingNeededFor100PctCoverage)}
                        </strong>
                      </div>
                    </div>
                  )}

                  {/* CANDIDATE COLLATERALS TABLE */}
                  <div className="p-4 rounded-xl bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 space-y-3">
                    <div className="flex items-center justify-between">
                      <div>
                        <label className="text-xs font-bold text-slate-700 dark:text-slate-300 uppercase tracking-wider block">
                          Step 1: Select Collateral Asset to Pledge
                        </label>
                        <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                          Borrower-owned assets, plus third-party assets with valid pledge prerequisites
                        </p>
                      </div>
                      <span className="text-[11px] px-2.5 py-0.5 rounded-full font-semibold bg-blue-100 text-blue-800 dark:bg-blue-900/50 dark:text-blue-300">
                        {filteredCandidateCollaterals.length} of {candidateCollaterals.length} Candidate Assets
                      </span>
                    </div>

                    {/* Filter Pills & Search */}
                    <div className="flex items-center gap-1.5 p-1 bg-slate-100 dark:bg-slate-800 rounded-lg text-[11px] flex-wrap">
                      <span className="text-slate-500 px-1 font-medium">Filter:</span>
                      <button
                        type="button"
                        onClick={() => setCollateralStatusFilter('ALL')}
                        className={`px-2 py-0.5 rounded font-medium transition-colors ${collateralStatusFilter === 'ALL'
                            ? 'bg-white dark:bg-slate-700 text-slate-900 dark:text-white shadow-xs font-bold'
                            : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                          }`}
                      >
                        All ({candidateCollaterals.length})
                      </button>
                      <button
                        type="button"
                        onClick={() => setCollateralStatusFilter('ELIGIBLE')}
                        className={`px-2 py-0.5 rounded font-medium transition-colors ${collateralStatusFilter === 'ELIGIBLE'
                            ? 'bg-emerald-600 text-white shadow-xs font-bold'
                            : 'text-emerald-700 dark:text-emerald-400 hover:text-emerald-800'
                          }`}
                      >
                        Borrower-Owned ({candidateCollaterals.filter((c) => c.eligible && !c.thirdParty).length})
                      </button>
                      <button
                        type="button"
                        onClick={() => setCollateralStatusFilter('REQUIRES_THIRD_PARTY_INFO')}
                        className={`px-2 py-0.5 rounded font-medium transition-colors ${collateralStatusFilter === 'REQUIRES_THIRD_PARTY_INFO'
                            ? 'bg-amber-600 text-white shadow-xs font-bold'
                            : 'text-amber-700 dark:text-amber-400 hover:text-amber-800'
                          }`}
                      >
                        Third-Party ({candidateCollaterals.filter((c) => c.thirdParty || c.candidateStatus === 'REQUIRES_THIRD_PARTY_INFO').length})
                      </button>
                      <button
                        type="button"
                        onClick={() => setCollateralStatusFilter('DUPLICATE')}
                        className={`px-2 py-0.5 rounded font-medium transition-colors ${collateralStatusFilter === 'DUPLICATE'
                            ? 'bg-slate-700 text-white shadow-xs font-bold'
                            : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                          }`}
                      >
                        Already Linked / Ineligible ({candidateCollaterals.filter((c) => c.alreadyLinked || !c.eligible).length})
                      </button>
                    </div>

                    {/* Search & Quick Dropdown */}
                    <div className="grid grid-cols-1 md:grid-cols-2 gap-2 pt-1">
                      <div className="relative">
                        <Search className="absolute left-3 top-2.5 w-4 h-4 text-slate-400" />
                        <input
                          type="text"
                          value={collateralSearchQuery}
                          onChange={(e) => setCollateralSearchQuery(e.target.value)}
                          placeholder="Search candidate collaterals by code, type, category, or legal owner..."
                          className="w-full pl-9 pr-8 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white placeholder-slate-400"
                        />
                        {collateralSearchQuery && (
                          <button
                            type="button"
                            onClick={() => setCollateralSearchQuery('')}
                            className="absolute right-2.5 top-2.5 text-slate-400 hover:text-slate-600 dark:hover:text-slate-200"
                          >
                            <X className="w-3.5 h-3.5" />
                          </button>
                        )}
                      </div>

                      <select
                        value={selectedCollateralId}
                        onChange={(e) => {
                          const cid = e.target.value;
                          if (cid) handleSelectCollateral(cid);
                          else setSelectedCollateralId('');
                        }}
                        className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-medium"
                      >
                        <option value="">-- Quick Dropdown: Select Candidate Collateral ({filteredCandidateCollaterals.length}) --</option>
                        {filteredCandidateCollaterals.map((cand) => {
                          const isFullyAllocated = cand.candidateStatus === 'FULLY_ALLOCATED' || Number(cand.availableCapacity || 0) <= 0.01;
                          return (
                            <option key={cand.id} value={cand.id} disabled={!cand.eligible}>
                              {cand.crossBranchRestricted
                                ? `${cand.code} — ${cand.type || cand.category} | Branch: ${cand.branch || 'Other Branch'} | ${isFullyAllocated ? 'FULLY ALLOCATED (0 ETB avail)' : `Avail: ETB ${formatEtbNumber(Number(cand.availableCapacity || 0))}`}`
                                : `${cand.code} — ${cand.type || cand.category} | Owner: ${cand.legalOwnerNames || cand.customerName} | ${isFullyAllocated ? 'FULLY ALLOCATED (0 ETB avail)' : `Avail: ETB ${formatEtbNumber(Number(cand.availableCapacity || 0))}`} ${!cand.eligible && !isFullyAllocated ? `(${cand.ineligibilityReason || 'Ineligible'})` : ''}`}
                            </option>
                          );
                        })}
                      </select>
                    </div>

                    {/* Selected Candidate Quick Action Banner */}
                    {selectedCollateral && (
                      <div className="p-3 bg-gradient-to-r from-blue-50 via-indigo-50 to-slate-50 dark:from-blue-950/40 dark:via-indigo-950/40 dark:to-slate-900 border-2 border-blue-400 dark:border-blue-600 rounded-xl flex flex-wrap items-center justify-between gap-3 shadow-xs">
                        <div className="flex items-center gap-2.5">
                          <div className="w-8 h-8 rounded-lg bg-blue-600 text-white flex items-center justify-center font-bold text-sm shrink-0 shadow-xs">
                            <CheckCircle className="w-4 h-4" />
                          </div>
                          <div>
                            <div className="flex items-center gap-2 flex-wrap">
                              <span className="text-xs font-bold text-slate-900 dark:text-white">
                                Selected Collateral: <strong className="font-mono text-blue-700 dark:text-blue-300">{selectedCollateral.code}</strong>
                              </span>
                              <span className="text-[10px] px-2 py-0.5 rounded font-semibold bg-blue-100 text-blue-800 dark:bg-blue-900/60 dark:text-blue-200">
                                {selectedCollateral.type || selectedCollateral.category}
                              </span>
                            </div>
                            <div className="text-[11px] text-slate-600 dark:text-slate-400 mt-0.5 flex flex-wrap gap-x-3 gap-y-0.5">
                              {selectedCandidate?.crossBranchRestricted ? (
                                <>
                                  <span>Registered Branch: <strong>{selectedCollateral.branch || selectedCandidate.branch || 'Other Branch'}</strong></span>
                                  <span>Available Value: <strong className="text-emerald-700 dark:text-emerald-400">ETB {formatEtbNumber(availableCollateralCapacity)}</strong></span>
                                  <span className="text-amber-700 font-semibold">Cross-Branch Restricted View</span>
                                </>
                              ) : (
                                <>
                                  <span>Owner: <strong>{selectedCollateral.owners?.[0]?.name || selectedCustomer?.name || 'Borrower'}</strong></span>
                                  <span>NSV: <strong>ETB {formatEtbNumber(netCollateralValue)}</strong></span>
                                  <span>Avail: <strong className="text-emerald-700 dark:text-emerald-400">ETB {formatEtbNumber(availableCollateralCapacity)}</strong></span>
                                </>
                              )}
                            </div>
                          </div>
                        </div>
                        <div className="flex items-center gap-2">
                          <button
                            type="button"
                            onClick={() => setIsCandidateListCollapsed(!isCandidateListCollapsed)}
                            className="px-2.5 py-1 text-xs font-semibold rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-700 transition-colors"
                          >
                            {isCandidateListCollapsed ? `Show Candidates (${candidateCollaterals.length})` : 'Collapse Table'}
                          </button>
                          <button
                            type="button"
                            onClick={() => wizardContainerRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })}
                            className="px-3.5 py-1.5 bg-blue-600 hover:bg-blue-700 text-white text-xs font-bold rounded-lg shadow-sm flex items-center gap-1.5 transition-all"
                          >
                            <span>Open Linkage Wizard ↓</span>
                            <ArrowDown className="w-3.5 h-3.5" />
                          </button>
                        </div>
                      </div>
                    )}

                    {loadingCandidates ? (
                      <div className="p-6 text-center text-xs text-slate-500">
                        <div className="w-5 h-5 border-2 border-blue-600 border-t-transparent rounded-full animate-spin mx-auto mb-2" />
                        Evaluating collateral eligibility, ownership rules, and capacity limits...
                      </div>
                    ) : candidateCollateralsError ? (
                      <div className="p-4 bg-rose-50 dark:bg-rose-950/40 border border-rose-200 dark:border-rose-800 rounded-lg text-rose-900 dark:text-rose-300 text-xs flex items-center justify-between gap-3">
                        <div className="flex items-start gap-2">
                          <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
                          <div>
                            <strong>Collateral Eligibility Evaluation Failed:</strong> {candidateCollateralsError}
                          </div>
                        </div>
                        <button
                          type="button"
                          onClick={() => setCandidateReloadCounter((c) => c + 1)}
                          className="px-3 py-1.5 text-xs font-semibold text-rose-700 bg-rose-100 hover:bg-rose-200 dark:bg-rose-900/60 dark:text-rose-200 rounded border border-rose-300 dark:border-rose-700 transition-colors shrink-0 ml-3"
                        >
                          Retry Evaluation
                        </button>
                      </div>
                    ) : candidateCollaterals.length === 0 ? (
                      <div className="p-4 bg-amber-50 dark:bg-amber-950/40 border border-amber-200 dark:border-amber-800 rounded-lg text-amber-900 dark:text-amber-300 text-xs flex items-start gap-2">
                        <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                        <div>
                          <strong>No Candidate Collateral Records Found:</strong> No active collateral assets are registered
                          for borrower <strong>{selectedCustomer?.name || selectedFacility.customerId}</strong> or authorized third-party pledgors.
                        </div>
                      </div>
                    ) : isCandidateListCollapsed && selectedCollateral ? null : (
                      <div className="overflow-x-auto max-h-60 overflow-y-auto border border-slate-200 dark:border-slate-700 rounded-xl bg-white dark:bg-slate-900 scrollbar-thin">
                        <table className="w-full text-left text-xs">
                          <thead className="bg-[#EFF5FB] dark:bg-slate-800/80 border-b border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 font-semibold sticky top-0 z-10">
                            <tr>
                              <th className="p-2.5">Collateral Asset</th>
                              <th className="p-2.5">Category &amp; Type</th>
                              <th className="p-2.5">Legal Owner &amp; Relationship</th>
                              <th className="p-2.5 text-right">Net Value (NSV)</th>
                              <th className="p-2.5 text-right">Available Capacity</th>
                              <th className="p-2.5 text-center">Eligibility Status</th>
                              <th className="p-2.5 text-right">Action</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                            {filteredCandidateCollaterals.map((cand) => {
                              const isSelected = selectedCollateralId === cand.id || selectedCollateralId === cand.code;
                              return (
                                <tr
                                  key={cand.id}
                                  className={`transition-colors ${isSelected
                                      ? 'bg-blue-50 dark:bg-blue-950/40 border-l-4 border-blue-600'
                                      : cand.eligible
                                        ? 'hover:bg-slate-50 dark:hover:bg-slate-800/50 cursor-pointer'
                                        : 'opacity-70 bg-slate-50/50 dark:bg-slate-900/50'
                                    }`}
                                  onClick={() => {
                                    if (cand.eligible) handleSelectCollateral(cand.id);
                                  }}
                                >
                                  <td className="p-2.5 font-semibold">
                                    <div className="flex items-center gap-1.5 font-mono text-[#102E4A] dark:text-blue-300">
                                      <Building2 className="w-3.5 h-3.5 text-blue-600 shrink-0" />
                                      <span>{cand.code}</span>
                                    </div>
                                    <div className="text-[10px] text-slate-400 font-mono">{cand.id}</div>
                                  </td>
                                  <td className="p-2.5">
                                    <div className="font-medium text-slate-900 dark:text-white">{cand.type || cand.category}</div>
                                    <div className="text-[10px] text-slate-500">{cand.category}</div>
                                  </td>
                                  <td className="p-2.5">
                                    {cand.crossBranchRestricted ? (
                                      <div className="space-y-0.5">
                                        <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-amber-100 text-amber-900">
                                          Cross-Branch: {cand.branch || 'Other Branch'}
                                        </span>
                                        <div className="text-[10px] text-slate-400">Restricted details masked</div>
                                      </div>
                                    ) : (
                                      <>
                                        <div className="font-medium text-slate-900 dark:text-white">
                                          {cand.legalOwnerNames || cand.customerName || 'Borrower'}
                                        </div>
                                        <div className="flex items-center gap-1 mt-0.5">
                                          <span
                                            className={`px-1.5 py-0.2 rounded text-[10px] font-bold ${cand.thirdParty
                                                ? 'bg-amber-100 text-amber-800 dark:bg-amber-900/60 dark:text-amber-300'
                                                : 'bg-emerald-100 text-emerald-800 dark:bg-emerald-900/60 dark:text-emerald-300'
                                              }`}
                                          >
                                            {cand.thirdParty
                                              ? `Third-Party: ${cand.ownerRelationship || 'Guarantor'}`
                                              : 'Borrower-Owned'}
                                          </span>
                                        </div>
                                      </>
                                    )}
                                  </td>
                                  <td className="p-2.5 text-right tabular-nums font-semibold text-slate-900 dark:text-white">
                                    {cand.crossBranchRestricted ? '—' : `ETB ${formatEtbNumber(Number(cand.netCollateralValue || 0))}`}
                                  </td>
                                  <td className="p-2.5 text-right tabular-nums font-bold text-emerald-700 dark:text-emerald-400">
                                    ETB {formatEtbNumber(Number(cand.availableCapacity || 0))}
                                  </td>
                                  <td className="p-2.5 text-center">
                                    {cand.alreadyLinked ? (
                                      <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-purple-100 text-purple-800 dark:bg-purple-900/50 dark:text-purple-300">
                                        Already Linked
                                      </span>
                                    ) : cand.eligible ? (
                                      <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-100 text-emerald-800 dark:bg-emerald-900/50 dark:text-emerald-300 flex items-center justify-center gap-1 mx-auto w-fit">
                                        <CheckCircle className="w-3 h-3" /> Eligible
                                      </span>
                                    ) : (cand.candidateStatus === 'CAPACITY_EXCEEDED' || cand.candidateStatus === 'FULLY_ALLOCATED' || Number(cand.availableCapacity || 0) <= 0.01) ? (
                                      <span
                                        className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-amber-100 text-amber-900 dark:bg-amber-900/50 dark:text-amber-300 inline-block"
                                        title={cand.ineligibilityReason || 'Collateral allocation capacity reached'}
                                      >
                                        Capacity Reached
                                      </span>
                                    ) : (
                                      <span
                                        className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-red-100 text-red-800 dark:bg-red-900/50 dark:text-red-300 inline-block"
                                        title={cand.ineligibilityReason}
                                      >
                                        Ineligible
                                      </span>
                                    )}
                                  </td>
                                  <td className="p-2.5 text-right">
                                    <button
                                      type="button"
                                      onClick={(e) => {
                                        e.stopPropagation();
                                        handleSelectCollateral(cand.id);
                                      }}
                                      disabled={!cand.eligible}
                                      className={`px-3 py-1 text-xs font-bold rounded-lg transition-colors ${isSelected
                                          ? 'bg-emerald-600 text-white shadow-xs'
                                          : cand.eligible
                                            ? 'bg-blue-600 hover:bg-blue-700 text-white shadow-xs'
                                            : 'bg-slate-200 dark:bg-slate-800 text-slate-400 cursor-not-allowed'
                                        }`}
                                    >
                                      {isSelected
                                        ? '✓ Selected'
                                        : cand.eligible
                                          ? 'Select'
                                          : (cand.candidateStatus === 'CAPACITY_EXCEEDED' || cand.candidateStatus === 'FULLY_ALLOCATED' || Number(cand.availableCapacity || 0) <= 0.01)
                                            ? 'Capacity Reached'
                                            : 'Ineligible'}
                                    </button>
                                  </td>
                                </tr>
                              );
                            })}
                          </tbody>
                        </table>
                      </div>
                    )}
                  </div>
                </div>
              )}

              {/* ============================================================== */}
              {/* ENTRY POINT 2: COLLATERAL-FIRST VIEW (Direction 1: Col -> Fac) */}
              {/* ============================================================== */}
              {!isPreselectedFacility && (
                <div className="space-y-4">
                  {/* Generic Customer/Collateral Selector if none preselected */}
                  {!isPreselectedCollateral && (
                    <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                      <div className="p-4 rounded-xl bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 space-y-2">
                        <label className="text-xs font-bold text-slate-700 dark:text-slate-300 uppercase tracking-wider block">
                          Step 1: Primary Borrower / Customer
                        </label>
                        <select
                          value={selectedCustomerId}
                          onChange={(e) => {
                            setSelectedCustomerId(e.target.value);
                            setSelectedLoanAccountId('');
                            setSelectedCollateralId('');
                          }}
                          className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-medium"
                        >
                          <option value="">-- Select Customer --</option>
                          {customers.map((c) => (
                            <option key={c.id} value={c.id}>
                              {c.name} ({c.cif}) — {c.segment}
                            </option>
                          ))}
                        </select>
                      </div>

                      <div className="p-4 rounded-xl bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 space-y-2">
                        <label className="text-xs font-bold text-slate-700 dark:text-slate-300 uppercase tracking-wider block">
                          Step 2: Pledged Collateral Asset
                        </label>
                        <select
                          value={selectedCollateralId}
                          onChange={(e) => setSelectedCollateralId(e.target.value)}
                          disabled={!selectedCustomerId}
                          className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-medium disabled:opacity-50"
                        >
                          <option value="">-- Select Collateral --</option>
                          {availableCollaterals.map((c) => (
                            <option key={c.id} value={c.id}>
                              {c.code} — {c.type || c.category} ({c.ownerType || 'Borrower-owned'}) — Val: ETB{' '}
                              {formatEtbNumber(c.valuationAmount || 0)}
                            </option>
                          ))}
                        </select>
                      </div>
                    </div>
                  )}

                  {/* COLLATERAL MASTER RECORD DETAILS CARD */}
                  {selectedCollateral && (
                    <div className="p-4 bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 rounded-xl space-y-3">
                      <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700/60 pb-2">
                        <div className="flex items-center gap-2">
                          <Building2 className="w-4 h-4 text-blue-600" />
                          <span className="text-xs font-bold text-slate-800 dark:text-slate-200 uppercase tracking-wider">
                            Collateral Master Record Details
                          </span>
                          <span
                            className={`text-[10px] px-2 py-0.5 rounded-full font-bold ${selectedCollateral.ownerType === 'Third-party-owned'
                                ? 'bg-amber-100 text-amber-800 dark:bg-amber-900/60 dark:text-amber-300'
                                : 'bg-emerald-100 text-emerald-800 dark:bg-emerald-900/60 dark:text-emerald-300'
                              }`}
                          >
                            {selectedCollateral.ownerType || 'Borrower-owned'}
                          </span>
                        </div>
                        <div className="flex items-center gap-2 font-mono text-xs">
                          <span className="text-slate-500">Master Asset:</span>
                          <span className="px-2 py-0.5 rounded font-bold bg-blue-100 dark:bg-blue-900/50 text-blue-800 dark:text-blue-300">
                            {selectedCollateral.code}
                          </span>
                        </div>
                      </div>

                      <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
                        <div>
                          <span className="text-slate-500 block text-[11px]">Collateral ID / Code:</span>
                          <strong className="font-mono text-slate-900 dark:text-white">{selectedCollateral.code}</strong>
                          <span className="block text-[10px] text-slate-400 font-mono">({selectedCollateral.id})</span>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Registered Primary Debtor:</span>
                          <strong className="text-slate-900 dark:text-white">
                            {selectedCustomer?.name || selectedCollateral.customerId}{' '}
                            {selectedCustomer?.cif ? `(${selectedCustomer.cif})` : ''}
                          </strong>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Category / Type:</span>
                          <strong className="text-slate-900 dark:text-white">
                            {selectedCollateral.category} • {selectedCollateral.type}
                          </strong>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Legal Owner(s):</span>
                          <strong className="text-slate-900 dark:text-white">
                            {selectedCollateral.owners?.map((o) => o.name).filter(Boolean).join(', ') ||
                              selectedCustomer?.name ||
                              'Registered Debtor'}
                          </strong>
                        </div>

                        <div>
                          <span className="text-slate-500 block text-[11px]">Market Valuation:</span>
                          <strong className="text-slate-900 dark:text-white font-bold tabular-nums">
                            ETB {formatEtbNumber(Number(selectedCollateral.valuationAmount || 0))}
                          </strong>
                          <span className="block text-[10px] text-slate-400">Haircut: {selectedCollateral.haircut ?? 20}%</span>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Net Security Value (NSV):</span>
                          <strong className="text-emerald-700 dark:text-emerald-400 font-bold tabular-nums">
                            ETB {formatEtbNumber(netCollateralValue)}
                          </strong>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Currently Allocated:</span>
                          <strong className="text-blue-700 dark:text-blue-400 font-bold tabular-nums">
                            ETB {formatEtbNumber((selectedCollateral.currentAllocation || 0))}
                          </strong>
                        </div>
                        <div>
                          <span className="text-slate-500 block text-[11px]">Available Capacity:</span>
                          <strong className="text-indigo-700 dark:text-indigo-400 font-bold tabular-nums">
                            ETB {formatEtbNumber(Math.max(0, netCollateralValue - (selectedCollateral.currentAllocation || 0)))}
                          </strong>
                        </div>
                      </div>
                    </div>
                  )}

                  {/* CAPACITY REACHED BANNER (Collateral -> Loan) */}
                  {selectedCollateral && availableCollateralCapacity <= 0.01 && (
                    <div className="p-4 rounded-xl bg-amber-50 dark:bg-amber-950/40 border border-amber-300 dark:border-amber-800 text-amber-900 dark:text-amber-200 flex items-start gap-3 text-xs">
                      <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
                      <div>
                        <strong className="block text-sm font-bold">Capacity Reached — Cannot Allocate Additional Loan</strong>
                        <p className="mt-1">
                          This collateral has already allocated <strong>100%</strong> of its net security capacity (<strong>ETB {formatEtbNumber(availableCollateralCapacity)}</strong> remaining). Release or reduce an existing facility allocation before linking another loan.
                        </p>
                      </div>
                    </div>
                  )}

                  {/* CANDIDATE FACILITIES TABLE (Section 35) */}
                  {selectedCollateral && availableCollateralCapacity > 0.01 && (
                    <div className="p-4 rounded-xl bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 space-y-3">
                      <div className="flex items-center justify-between">
                        <div>
                          <label className="text-xs font-bold text-slate-700 dark:text-slate-300 uppercase tracking-wider block">
                            Candidate Credit Facilities (Section 35)
                          </label>
                          <span className="text-[11px] text-slate-500 dark:text-slate-400">
                            Search and select an eligible loan facility to secure with this collateral asset
                          </span>
                        </div>
                        <span className="text-[11px] px-2.5 py-0.5 rounded-full font-semibold bg-blue-100 text-blue-800 dark:bg-blue-900/50 dark:text-blue-300">
                          {filteredCandidateFacilities.length} of {candidateFacilities.length} Candidate Facilities
                        </span>
                      </div>

                      {/* Filter Pills & Scope Selector */}
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        {/* Scope Selector */}
                        <div className="flex items-center gap-1.5 p-1 bg-slate-100 dark:bg-slate-800 rounded-lg text-[11px]">
                          <span className="text-slate-500 font-medium px-1">Scope:</span>
                          <button
                            type="button"
                            onClick={() => {
                              setFacilityScope('owner_only');
                              setAllocationMode('borrower');
                              setTargetCustomerId('');
                              setSelectedLoanAccountId('');
                            }}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityScope === 'owner_only'
                                ? 'bg-white dark:bg-slate-700 text-slate-900 dark:text-white shadow-xs font-bold'
                                : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                              }`}
                          >
                            Owner's Loans
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setFacilityScope('all_bank');
                              setAllocationMode('cross_customer');
                              setSelectedLoanAccountId('');
                            }}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityScope === 'all_bank'
                                ? 'bg-blue-600 text-white shadow-xs font-bold'
                                : 'text-slate-600 dark:text-slate-400 hover:text-blue-600'
                              }`}
                          >
                            ★ Branch Loans (Borrower &amp; Third-Party)
                          </button>
                        </div>

                        {/* Status Filter Tabs */}
                        <div className="flex items-center gap-1 p-1 bg-slate-100 dark:bg-slate-800 rounded-lg text-[11px]">
                          <button
                            type="button"
                            onClick={() => setFacilityStatusFilter('ALL')}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityStatusFilter === 'ALL'
                                ? 'bg-white dark:bg-slate-700 text-slate-900 dark:text-white shadow-xs font-bold'
                                : 'text-slate-600 dark:text-slate-400'
                              }`}
                          >
                            All ({candidateFacilities.length})
                          </button>
                          <button
                            type="button"
                            onClick={() => setFacilityStatusFilter('ELIGIBLE')}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityStatusFilter === 'ELIGIBLE'
                                ? 'bg-emerald-600 text-white shadow-xs font-bold'
                                : 'text-emerald-700 dark:text-emerald-400 hover:text-emerald-800'
                              }`}
                          >
                            Eligible ({candidateFacilities.filter((f) => f.candidateStatus === 'ELIGIBLE').length})
                          </button>
                          <button
                            type="button"
                            onClick={() => setFacilityStatusFilter('REQUIRES_THIRD_PARTY_INFO')}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityStatusFilter === 'REQUIRES_THIRD_PARTY_INFO'
                                ? 'bg-amber-600 text-white shadow-xs font-bold'
                                : 'text-amber-700 dark:text-amber-400 hover:text-amber-800'
                              }`}
                          >
                            Requires 3rd-Party ({candidateFacilities.filter((f) => f.candidateStatus === 'REQUIRES_THIRD_PARTY_INFO').length})
                          </button>
                          <button
                            type="button"
                            onClick={() => setFacilityStatusFilter('DUPLICATE')}
                            className={`px-2 py-0.5 rounded font-medium transition-colors ${facilityStatusFilter === 'DUPLICATE'
                                ? 'bg-slate-700 text-white shadow-xs font-bold'
                                : 'text-slate-600 dark:text-slate-400'
                              }`}
                          >
                            Duplicate/Ineligible ({candidateFacilities.filter((f) => f.candidateStatus === 'DUPLICATE' || !f.eligible).length})
                          </button>
                        </div>
                      </div>

                      {/* Search Input & Quick Dropdown */}
                      <div className="grid grid-cols-1 md:grid-cols-2 gap-2 pt-1">
                        <div className="relative">
                          <Search className="absolute left-3 top-2.5 w-4 h-4 text-slate-400" />
                          <input
                            type="text"
                            value={facilitySearchQuery}
                            onChange={(e) => setFacilitySearchQuery(e.target.value)}
                            placeholder="Search facilities by loan reference, line code, type, borrower name or CIF..."
                            className="w-full pl-9 pr-8 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white placeholder-slate-400"
                          />
                          {facilitySearchQuery && (
                            <button
                              type="button"
                              onClick={() => setFacilitySearchQuery('')}
                              className="absolute right-2.5 top-2.5 text-slate-400 hover:text-slate-600 dark:hover:text-slate-200"
                            >
                              <X className="w-3.5 h-3.5" />
                            </button>
                          )}
                        </div>

                        <select
                          value={selectedLoanAccountId}
                          onChange={(e) => {
                            const fid = e.target.value;
                            if (fid) handleSelectFacility(fid);
                            else setSelectedLoanAccountId('');
                          }}
                          className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-medium"
                        >
                          <option value="">-- Quick Dropdown: Select Candidate Facility ({filteredCandidateFacilities.length}) --</option>
                          {filteredCandidateFacilities.map((cand) => (
                            <option key={cand.id} value={cand.id} disabled={!cand.eligible}>
                              {cand.loanReference || cand.lineCode || cand.id} — {cand.facilityType} | Borrower: {cand.borrowerName || cand.customerId} | Out: ETB {formatEtbNumber(Number(cand.outstandingBalance || 0))} {!cand.eligible ? `(${cand.ineligibilityReason || 'Ineligible'})` : cand.thirdParty ? '[Requires 3rd-Party Info]' : ''}
                            </option>
                          ))}
                        </select>
                      </div>

                      {/* Selected Facility Banner */}
                      {selectedFacility && (
                        <div className="p-3 bg-gradient-to-r from-blue-50 via-indigo-50 to-slate-50 dark:from-blue-950/40 dark:via-indigo-950/40 dark:to-slate-900 border-2 border-blue-400 dark:border-blue-600 rounded-xl flex flex-wrap items-center justify-between gap-3 shadow-xs">
                          <div className="flex items-center gap-2.5">
                            <div className="w-8 h-8 rounded-lg bg-blue-600 text-white flex items-center justify-center font-bold text-sm shrink-0 shadow-xs">
                              <CheckCircle className="w-4 h-4" />
                            </div>
                            <div>
                              <div className="flex items-center gap-2 flex-wrap">
                                <span className="text-xs font-bold text-slate-900 dark:text-white">
                                  Selected Facility: <strong className="font-mono text-blue-700 dark:text-blue-300">{selectedFacility.loanReference || selectedFacility.lineCode}</strong>
                                </span>
                                <span className="text-[10px] px-2 py-0.5 rounded font-semibold bg-blue-100 text-blue-800 dark:bg-blue-900/60 dark:text-blue-200">
                                  {selectedFacility.facilityType}
                                </span>
                              </div>
                              <div className="text-[11px] text-slate-600 dark:text-slate-400 mt-0.5 flex flex-wrap gap-x-3 gap-y-0.5">
                                <span>Borrower: <strong>{borrowerNameDisplay}</strong></span>
                                <span>Outstanding: <strong>ETB {formatEtbNumber(Number(selectedFacility.outstandingBalance || 0))}</strong></span>
                                <span>Approved Limit: <strong>ETB {formatEtbNumber(Number(selectedFacility.approvedLimit || 0))}</strong></span>
                              </div>
                            </div>
                          </div>
                          <div className="flex items-center gap-2">
                            <button
                              type="button"
                              onClick={() => setIsFacilityListCollapsed(!isFacilityListCollapsed)}
                              className="px-2.5 py-1 text-xs font-semibold rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-700 transition-colors"
                            >
                              {isFacilityListCollapsed ? `Show Facilities (${candidateFacilities.length})` : 'Collapse Table'}
                            </button>
                            <button
                              type="button"
                              onClick={() => wizardContainerRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })}
                              className="px-3.5 py-1.5 bg-blue-600 hover:bg-blue-700 text-white text-xs font-bold rounded-lg shadow-sm flex items-center gap-1.5 transition-all"
                            >
                              <span>Open Linkage Wizard ↓</span>
                              <ArrowDown className="w-3.5 h-3.5" />
                            </button>
                          </div>
                        </div>
                      )}

                      {/* Candidate Facilities Table (Section 35) */}
                      {loadingEligible && candidateFacilities.length === 0 ? (
                        <div className="p-6 text-center text-xs text-slate-500">
                          <div className="w-5 h-5 border-2 border-blue-600 border-t-transparent rounded-full animate-spin mx-auto mb-2" />
                          Querying Core Banking credit facilities and evaluating candidate eligibility...
                        </div>
                      ) : eligibleFacilitiesError ? (
                        <div className="p-4 bg-rose-50 dark:bg-rose-950/40 border border-rose-200 dark:border-rose-800 rounded-lg text-rose-900 dark:text-rose-300 text-xs flex items-center justify-between gap-3">
                          <div className="flex items-start gap-2">
                            <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
                            <div>
                              <strong>Candidate Facility Evaluation Failed:</strong> {eligibleFacilitiesError}
                            </div>
                          </div>
                          <button
                            type="button"
                            onClick={() => setEligibleReloadCounter((c) => c + 1)}
                            className="px-3 py-1.5 text-xs font-semibold text-rose-700 bg-rose-100 hover:bg-rose-200 dark:bg-rose-900/60 dark:text-rose-200 rounded border border-rose-300 dark:border-rose-700 transition-colors shrink-0 ml-3"
                          >
                            Retry Evaluation
                          </button>
                        </div>
                      ) : candidateFacilities.length === 0 ? (
                        <div className="p-4 bg-amber-50 dark:bg-amber-950/40 border border-amber-200 dark:border-amber-800 rounded-lg text-amber-900 dark:text-amber-300 text-xs flex items-start gap-2">
                          <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                          <div>
                            <strong>No Candidate Facilities Found:</strong> There are no credit facilities matching the selected criteria.
                          </div>
                        </div>
                      ) : isFacilityListCollapsed && selectedFacility ? null : (
                        <div className="overflow-x-auto max-h-72 overflow-y-auto border border-slate-200 dark:border-slate-700 rounded-xl bg-white dark:bg-slate-900 scrollbar-thin">
                          <table className="w-full text-left text-xs">
                            <thead className="bg-[#EFF5FB] dark:bg-slate-800/80 border-b border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 font-semibold sticky top-0 z-10">
                              <tr>
                                <th className="p-2.5">Facility / Line Code</th>
                                <th className="p-2.5">Borrower (Name &amp; CIF)</th>
                                <th className="p-2.5">Type &amp; Balance</th>
                                <th className="p-2.5 text-center">Existing Collaterals</th>
                                <th className="p-2.5 text-center">Status &amp; Eligibility</th>
                                <th className="p-2.5 text-right">Action</th>
                              </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                              {filteredCandidateFacilities.map((cand) => {
                                const isSelected = selectedLoanAccountId === cand.id || selectedLoanAccountId === cand.lineCode || selectedLoanAccountId === cand.loanReference;
                                const isEligible = cand.eligible;
                                return (
                                  <tr
                                    key={cand.id}
                                    className={`transition-colors ${isSelected
                                        ? 'bg-blue-50 dark:bg-blue-950/40 border-l-4 border-blue-600'
                                        : isEligible
                                          ? 'hover:bg-slate-50 dark:hover:bg-slate-800/50 cursor-pointer'
                                          : 'opacity-70 bg-slate-50/50 dark:bg-slate-900/50'
                                      }`}
                                    onClick={() => {
                                      if (isEligible) handleSelectFacility(cand.id);
                                    }}
                                  >
                                    <td className="p-2.5 font-semibold">
                                      <div className="flex items-center gap-1.5 font-mono text-[#102E4A] dark:text-blue-300">
                                        <CreditCard className="w-3.5 h-3.5 text-blue-600 shrink-0" />
                                        <span>{cand.loanReference || cand.lineCode || cand.id}</span>
                                      </div>
                                      <div className="text-[10px] text-slate-400 font-mono">
                                        Line: {cand.lineCode || cand.id} • {cand.branch || 'Addis Ababa Main'}
                                      </div>
                                    </td>
                                    <td className="p-2.5">
                                      <div className="font-medium text-slate-900 dark:text-white">
                                        {cand.borrowerName || cand.customerId}
                                      </div>
                                      <div className="text-[10px] text-slate-500 font-mono">
                                        CIF: {cand.borrowerCif || cand.customerId}
                                      </div>
                                    </td>
                                    <td className="p-2.5">
                                      <div className="font-semibold text-slate-900 dark:text-white">
                                        ETB {formatEtbNumber(Number(cand.outstandingBalance || 0))}
                                      </div>
                                      <div className="text-[10px] text-slate-500">
                                        {cand.facilityType} • Limit: ETB {formatEtbNumber(Number(cand.approvedLimit || 0))}
                                      </div>
                                    </td>
                                    <td className="p-2.5 text-center">
                                      {cand.linkedCollateralCount > 0 ? (
                                        <span
                                          className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-indigo-100 text-indigo-800 dark:bg-indigo-900/50 dark:text-indigo-300"
                                          title={cand.linkedCollateralCodes?.join(', ')}
                                        >
                                          {cand.linkedCollateralCount} Co-Securities
                                        </span>
                                      ) : (
                                        <span className="text-[10px] text-slate-400">0 Collaterals</span>
                                      )}
                                    </td>
                                    <td className="p-2.5 text-center">
                                      {cand.candidateStatus === 'DUPLICATE' ? (
                                        <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-purple-100 text-purple-800 dark:bg-purple-900/50 dark:text-purple-300">
                                          Already Linked
                                        </span>
                                      ) : cand.candidateStatus === 'REQUIRES_THIRD_PARTY_INFO' ? (
                                        <span
                                          className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-amber-100 text-amber-800 dark:bg-amber-900/50 dark:text-amber-300 flex items-center justify-center gap-1 mx-auto w-fit"
                                          title="Pledging this collateral asset for a different borrower requires third-party pledge information in Step 3"
                                        >
                                          <Users className="w-3 h-3" /> Requires 3rd-Party Info
                                        </span>
                                      ) : cand.candidateStatus === 'ELIGIBLE' ? (
                                        <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-emerald-100 text-emerald-800 dark:bg-emerald-900/50 dark:text-emerald-300 flex items-center justify-center gap-1 mx-auto w-fit">
                                          <CheckCircle className="w-3 h-3" /> Eligible
                                        </span>
                                      ) : cand.candidateStatus === 'CAPACITY_EXCEEDED' ? (
                                        <span
                                          className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-red-100 text-red-800 dark:bg-red-900/50 dark:text-red-300 inline-block"
                                          title={cand.ineligibilityReason}
                                        >
                                          Capacity Exceeded
                                        </span>
                                      ) : (
                                        <span
                                          className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-rose-100 text-rose-800 dark:bg-rose-900/50 dark:text-rose-300 inline-block"
                                          title={cand.ineligibilityReason}
                                        >
                                          Ineligible Status ({cand.status})
                                        </span>
                                      )}
                                      {cand.ineligibilityReason && !isEligible && (
                                        <div className="text-[9px] text-red-500 mt-0.5 max-w-[140px] truncate mx-auto" title={cand.ineligibilityReason}>
                                          {cand.ineligibilityReason}
                                        </div>
                                      )}
                                    </td>
                                    <td className="p-2.5 text-right">
                                      <button
                                        type="button"
                                        onClick={(e) => {
                                          e.stopPropagation();
                                          handleSelectFacility(cand.id);
                                        }}
                                        disabled={!isEligible}
                                        className={`px-3 py-1 text-xs font-bold rounded-lg transition-colors ${isSelected
                                            ? 'bg-emerald-600 text-white shadow-xs'
                                            : isEligible
                                              ? 'bg-blue-600 hover:bg-blue-700 text-white shadow-xs'
                                              : 'bg-slate-200 dark:bg-slate-800 text-slate-400 cursor-not-allowed'
                                          }`}
                                      >
                                        {isSelected ? '✓ Selected' : isEligible ? 'Select' : 'Ineligible'}
                                      </button>
                                    </td>
                                  </tr>
                                );
                              })}
                            </tbody>
                          </table>
                        </div>
                      )}
                    </div>
                  )}
                </div>
              )}

              {/* ============================================================== */}
              {/* GUIDED 8-STEP LINKAGE WIZARD (Displayed when both are selected) */}
              {/* ============================================================== */}
              {selectedCollateral && selectedFacility && (
                <div ref={wizardContainerRef} className="space-y-4 pt-2">
                  {/* Single-screen streamlined linkage form (no 8-step stepper) */}

                  {/* STEP 1: RELATIONSHIP CONTEXT (collapsed — context already shown in header cards) */}

                  {/* STEP 2: SECURITY DEGREE & CHARGE PRIORITY */}
                  {/* Charge rank is already determined by the collateral's registered degree; no manual Primary/Secondary selection needed. */}

                  {/* STEP 3: THIRD-PARTY ARRANGEMENT */}
                  {(wizardViewMode === 'full' || wizardStep === 3) && (
                    <div className="p-4 rounded-xl bg-amber-50/50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 space-y-3">
                      <div className="flex items-center justify-between border-b border-amber-200/80 dark:border-amber-800/80 pb-2">
                        <span className="text-xs font-bold text-amber-900 dark:text-amber-300 uppercase tracking-wider flex items-center gap-1.5">
                          <Users className="w-4 h-4 text-amber-600" />
                          Step 3: Third-Party Collateral Context &amp; Legal Relationship
                        </span>
                        <span
                          className={`text-[10px] px-2 py-0.5 rounded-full font-bold ${isThirdParty
                              ? 'bg-amber-200 text-amber-900 dark:bg-amber-800 dark:text-amber-100'
                              : 'bg-emerald-100 text-emerald-800 dark:bg-emerald-900 dark:text-emerald-200'
                            }`}
                        >
                          {isThirdParty ? 'THIRD-PARTY PLEDGE' : 'BORROWER-OWNED (N/A)'}
                        </span>
                      </div>

                      {!isThirdParty ? (
                        <div className="p-3 bg-white dark:bg-slate-800 rounded-lg border border-emerald-200 dark:border-emerald-800 text-xs text-slate-700 dark:text-slate-300 flex items-center gap-2">
                          <CheckCircle className="w-4 h-4 text-emerald-600 shrink-0" />
                          <span>Direct Borrower-Owned Security: Legal asset owner matches credit facility borrower (<strong>{borrowerNameDisplay}</strong>). Third-party pledge documentation is not required.</span>
                        </div>
                      ) : (
                        <div className="space-y-3">
                          {/* Third-Party Notification Banner */}
                          <div className="p-3 bg-amber-100/70 dark:bg-amber-900/40 border border-amber-300 dark:border-amber-700 rounded-xl text-xs text-amber-900 dark:text-amber-200 space-y-1">
                            <div className="flex items-center gap-2 font-bold text-xs text-amber-950 dark:text-amber-100 uppercase tracking-wide">
                              <Info className="w-4 h-4 text-amber-600 shrink-0" />
                              <span>Third-Party Collateral Pledge Workflow</span>
                            </div>
                            <p>
                              This collateral is owned by <strong>{legalOwnerNameDisplay}</strong>{legalOwnerCifDisplay ? ` (CIF: ${legalOwnerCifDisplay})` : ''}. The selected facility belongs to <strong>{borrowerNameDisplay}</strong>{borrowerCifDisplay ? ` (CIF: ${borrowerCifDisplay})` : ''}. This linkage will therefore be treated as a third-party collateral pledge. <strong>The collateral's registered ownership will remain unchanged.</strong>
                            </p>
                          </div>

                          {/* Read-Only Ownership & Borrower Context Cards */}
                          <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                            <div className="p-3 bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 space-y-1">
                              <span className="text-[10px] font-bold text-slate-500 uppercase tracking-wider block">Collateral Legal Owner (Read-Only)</span>
                              <div className="font-semibold text-slate-900 dark:text-white">{legalOwnerNameDisplay}</div>
                              <div className="text-[11px] text-slate-500 font-mono">CIF / ID: {legalOwnerCifDisplay || '—'}</div>
                              <div className="text-[10px] text-emerald-600 dark:text-emerald-400 font-medium">Source: Existing collateral registration (Unchanged)</div>
                            </div>
                            <div className="p-3 bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 space-y-1">
                              <span className="text-[10px] font-bold text-slate-500 uppercase tracking-wider block">Facility Borrower (Read-Only)</span>
                              <div className="font-semibold text-slate-900 dark:text-white">{borrowerNameDisplay}</div>
                              <div className="text-[11px] text-slate-500 font-mono">CIF / ID: {borrowerCifDisplay || selectedFacility?.customerId || '—'}</div>
                              <div className="text-[10px] text-blue-600 dark:text-blue-400 font-medium">Source: Selected loan facility ({selectedFacility?.loanReference || selectedFacility?.lineCode})</div>
                            </div>
                          </div>

                          <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                            <div>
                              <label className="text-xs font-bold text-amber-900 dark:text-amber-300 uppercase tracking-wider block mb-1">
                                Legal Relationship to Borrower * (US-04.4)
                              </label>
                              <select
                                value={relationshipToBorrower}
                                onChange={(e) => setRelationshipToBorrower(e.target.value)}
                                className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-amber-300 dark:border-amber-700 focus:ring-2 focus:ring-amber-500 text-slate-900 dark:text-white font-medium"
                              >
                                <option value="Shareholder">Shareholder</option>
                                <option value="Parent Company">Parent Company</option>
                                <option value="Director">Director</option>
                                <option value="Guarantor">Guarantor</option>
                                <option value="Spouse">Spouse</option>
                                <option value="Family Member">Family Member</option>
                                <option value="Business Partner">Business Partner</option>
                                <option value="Other">Other</option>
                              </select>
                            </div>

                            <div>
                              <label className="text-xs font-bold text-amber-900 dark:text-amber-300 uppercase tracking-wider block mb-1">
                                Formal Pledge Agreement Reference *
                              </label>
                              <input
                                type="text"
                                placeholder="e.g. PLG-AGR-2024-001"
                                value={pledgeAgreementRef}
                                onChange={(e) => setPledgeAgreementRef(e.target.value)}
                                className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-amber-300 dark:border-amber-700 focus:ring-2 focus:ring-amber-500 text-slate-900 dark:text-white font-mono"
                              />
                            </div>

                            <div className="md:col-span-2">
                              <label className="text-xs font-bold text-amber-900 dark:text-amber-300 uppercase tracking-wider block mb-1">
                                Written Consent &amp; Verification Notes
                              </label>
                              <input
                                type="text"
                                placeholder="e.g. Written Consent on file / Board resolution signed"
                                value={consentInfo}
                                onChange={(e) => setConsentInfo(e.target.value)}
                                className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-amber-300 dark:border-amber-700 focus:ring-2 focus:ring-amber-500 text-slate-900 dark:text-white"
                              />
                            </div>
                          </div>

                          <div className="p-3 bg-white dark:bg-slate-800 border border-amber-200 dark:border-amber-700 rounded-lg text-xs space-y-2.5">
                            <div className="flex items-center justify-between gap-2 flex-wrap">
                              <span className="text-amber-900 dark:text-amber-300 font-semibold">
                                Attach Third-Party Pledge / Consent Document (Preview Before Upload)
                              </span>
                              <div className="flex items-center gap-2">
                                <span className="text-[10px] px-2 py-0.5 rounded font-extrabold bg-amber-100 text-amber-800 dark:bg-amber-900/60 dark:text-amber-200">
                                  REQUIRED FOR 3RD-PARTY
                                </span>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setShowExceptionForm((v) => !v);
                                    setSubmitWithException(true);
                                  }}
                                  className="text-[10px] px-2 py-0.5 rounded font-bold bg-amber-600 hover:bg-amber-700 text-white flex items-center gap-1"
                                >
                                  <Shield className="w-3 h-3" />
                                  Submit with Exception
                                </button>
                              </div>
                            </div>
                            <div className="flex flex-wrap items-center gap-2">
                              <select
                                value={inlineDocType}
                                onChange={(e) => setInlineDocType(e.target.value)}
                                className="px-2.5 py-1.5 rounded-lg border border-amber-300 bg-white dark:bg-slate-900 text-xs flex-1 min-w-[220px]"
                              >
                                <option value="Third-Party Pledge Agreement">Third-Party Pledge Agreement</option>
                                <option value="Third-Party Consent / Letter of Consent">Third-Party Consent / Letter of Consent</option>
                                <option value="Board Resolution">Board Resolution</option>
                                <option value="Cross-Pledge Contract">Cross-Pledge Contract</option>
                                <option value="Mandatory Supporting Document">Other Supporting Document</option>
                              </select>
                              <label className="px-3 py-1.5 rounded-lg bg-[#1F4E7A] hover:bg-[#163A5C] text-white font-semibold cursor-pointer inline-flex items-center gap-1.5">
                                <Upload className="w-3.5 h-3.5" />
                                {inlineDocUploading ? 'Uploading...' : 'Preview & Upload Pledge Doc'}
                                <input
                                  type="file"
                                  className="hidden"
                                  disabled={inlineDocUploading}
                                  onChange={(e) => {
                                    const f = e.target.files?.[0];
                                    e.target.value = '';
                                    if (f) handleInlineDocSelect(f, inlineDocType);
                                  }}
                                />
                              </label>
                            </div>

                            {attachedLinkDocs.length > 0 && (
                              <div className="space-y-1.5 pt-1 border-t border-amber-100">
                                <div className="text-[11px] font-bold text-slate-700 dark:text-slate-300">
                                  Attached DMS Documents ({attachedLinkDocs.length}):
                                </div>
                                {attachedLinkDocs.map((doc) => (
                                  <div
                                    key={doc.id}
                                    className="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded bg-emerald-50/70 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800"
                                  >
                                    <div className="min-w-0 flex items-center gap-2">
                                      <CheckCircle className="w-3.5 h-3.5 text-emerald-600 shrink-0" />
                                      <div className="truncate">
                                        <span className="font-semibold text-slate-900 dark:text-white">
                                          {doc.fileName || doc.name}
                                        </span>
                                        <span className="ml-2 text-[10px] text-slate-500">
                                          ({doc.type || 'DMS Document'})
                                        </span>
                                      </div>
                                    </div>
                                    <button
                                      type="button"
                                      onClick={() =>
                                        setPreviewAttachedDoc({
                                          documentId: doc.id,
                                          fileName: doc.fileName || doc.name,
                                          fileSize: doc.fileSize || 0,
                                          fileContent: doc.fileContent || '',
                                          mimeType: doc.contentType || 'application/pdf',
                                          requirementName: doc.type || doc.name,
                                        })
                                      }
                                      className="px-2 py-0.5 rounded border border-blue-300 bg-white text-[#00205B] font-semibold text-[11px] hover:bg-blue-50 flex items-center gap-1 shrink-0"
                                    >
                                      <Eye className="w-3 h-3" />
                                      Preview
                                    </button>
                                  </div>
                                ))}
                              </div>
                            )}
                          </div>
                        </div>
                      )}
                    </div>
                  )}

                  {/* STEP 4: FIRST-DEGREE INFORMATION (ONLY SHOWN FOR 2ND-DEGREE COLLATERALS) */}
                  {(wizardViewMode === 'full' || wizardStep === 4) && collateralRank === '2nd' && (
                    <div className="p-4 rounded-xl bg-purple-50/50 dark:bg-purple-950/30 border border-purple-200 dark:border-purple-800 space-y-3">
                      <div className="flex items-center justify-between border-b border-purple-200/80 dark:border-purple-800/80 pb-2">
                        <span className="text-xs font-bold text-purple-900 dark:text-purple-300 uppercase tracking-wider flex items-center gap-1.5">
                          <Layers className="w-4 h-4 text-purple-600" />
                          Step 4: Prior 1st-Degree Senior Charge Information
                        </span>
                        <span
                          className={`text-[10px] px-2 py-0.5 rounded-full font-bold ${collateralRank === '2nd'
                              ? 'bg-purple-200 text-purple-900 dark:bg-purple-800 dark:text-purple-100'
                              : 'bg-blue-100 text-blue-800 dark:bg-blue-900 dark:text-blue-200'
                            }`}
                        >
                          {collateralRank === '2nd' ? '2ND-DEGREE CHARGE' : '1ST-DEGREE (N/A)'}
                        </span>
                      </div>

                      {collateralRank !== '2nd' ? (
                        <div className="p-3 bg-white dark:bg-slate-800 rounded-lg border border-blue-200 dark:border-blue-800 text-xs text-slate-700 dark:text-slate-300 flex items-center gap-2">
                          <CheckCircle className="w-4 h-4 text-blue-600 shrink-0" />
                          <span>Senior 1st-Degree Security: Dashen Bank holds senior first-ranking charge over this collateral. No senior charge deductions apply.</span>
                        </div>
                      ) : (
                        <div className="space-y-3 text-xs">
                          <div className="pb-1.5 border-b border-purple-100 dark:border-purple-800">
                            <span className="text-[11px] font-bold text-purple-900 dark:text-purple-300 uppercase tracking-wide">
                              Existing 1st-Degree Institution / Prior Claim Details
                            </span>
                          </div>

                            <div className="space-y-2.5">
                              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    1st-Degree Holder Name *
                                  </label>
                                  <input
                                    type="text"
                                    placeholder="e.g. External Financial Institution"
                                    value={firstDegreeHolderName}
                                    onChange={(e) => setFirstDegreeHolderName(e.target.value)}
                                    className="w-full p-1.5 border border-slate-300 dark:border-slate-600 rounded bg-white dark:bg-slate-700 text-slate-900 dark:text-white"
                                  />
                                </div>
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    Facility Reference *
                                  </label>
                                  <input
                                    type="text"
                                    placeholder="e.g. EXT-LN-2024-001"
                                    value={firstDegreeFacilityRef}
                                    onChange={(e) => setFirstDegreeFacilityRef(e.target.value)}
                                    className="w-full p-1.5 border border-slate-300 dark:border-slate-600 rounded bg-white dark:bg-slate-700 text-slate-900 dark:text-white font-mono"
                                  />
                                </div>
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    1st-Degree Outstanding Balance (ETB) *
                                  </label>
                                  <AmountInput
                                    value={firstDegreeOutstandingBalance}
                                    onChange={(val) => setFirstDegreeOutstandingBalance(val)}
                                    placeholder="Enter amount"
                                    required
                                    className="py-1 px-2 text-xs"
                                  />
                                </div>
                              </div>

                              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    Cadastral / Mortgage Reg No *
                                  </label>
                                  <input
                                    type="text"
                                    placeholder="e.g. CAD-MORT-88192"
                                    value={mortgageRegistrationNumber}
                                    onChange={(e) => setMortgageRegistrationNumber(e.target.value)}
                                    className="w-full p-1.5 border border-slate-300 dark:border-slate-600 rounded bg-white dark:bg-slate-700 text-slate-900 dark:text-white font-mono"
                                  />
                                </div>
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    Registered Mortgage Amount (ETB)
                                  </label>
                                  <AmountInput
                                    value={registeredMortgageAmount}
                                    onChange={(val) => setRegisteredMortgageAmount(val)}
                                    placeholder="Enter amount"
                                    className="py-1 px-2 text-xs"
                                  />
                                </div>
                                <div>
                                  <label className="block text-[10px] font-semibold text-slate-700 dark:text-slate-300 mb-0.5">
                                    Balance As-Of Date
                                  </label>
                                  <input
                                    type="date"
                                    value={firstDegreeBalanceAsOfDate}
                                    onChange={(e) => setFirstDegreeBalanceAsOfDate(e.target.value)}
                                    className="w-full p-1.5 border border-slate-300 dark:border-slate-600 rounded bg-white dark:bg-slate-700 text-slate-900 dark:text-white"
                                  />
                                </div>
                              </div>

                              <div className="flex items-center gap-2 pt-1">
                                <input
                                  type="checkbox"
                                  id="modalBankNotedStep"
                                  checked={bankNotedAsSecondMortgagee}
                                  onChange={(e) => setBankNotedAsSecondMortgagee(e.target.checked)}
                                  className="rounded text-indigo-600"
                                />
                                <label htmlFor="modalBankNotedStep" className="text-xs text-slate-700 dark:text-slate-300 cursor-pointer">
                                  Bank officially noted as Second Mortgagee on Cadastral Registry
                                </label>
                              </div>
                            </div>

                          {/* Rule 2.5 Ceiling Banner */}
                          <div className={`p-2.5 rounded-lg border text-xs ${isSecondDegreeCeilingExceeded
                              ? 'bg-amber-50 dark:bg-amber-950/40 border-amber-300 dark:border-amber-800 text-amber-900 dark:text-amber-200'
                              : 'bg-purple-50 dark:bg-purple-950/40 border-purple-200 dark:border-purple-800 text-purple-900 dark:text-purple-200'
                            }`}>
                            <div className="flex items-center justify-between font-bold pb-1 border-b border-black/10">
                              <span>Rule 2.5: 2nd-Degree Available Security Assessment</span>
                              <span className="font-mono">
                                Max Capacity Ceiling: ETB {formatEtbNumber(Math.max(0, netCollateralValue - priorChargeDeduction))}
                              </span>
                            </div>
                            <div className="grid grid-cols-3 gap-2 pt-1 text-[11px]">
                              <div>
                                <span className="text-slate-500 block text-[10px]">Net Collateral Value:</span>
                                <strong>ETB {formatEtbNumber(netCollateralValue)}</strong>
                              </div>
                              <div>
                                <span className="text-slate-500 block text-[10px]">Less 1st-Degree Debt:</span>
                                <strong className="text-red-600">- ETB {formatEtbNumber(priorChargeDeduction)}</strong>
                              </div>
                              <div>
                                <span className="text-slate-500 block text-[10px]">Net Available for 2nd Degree:</span>
                                <strong className="text-emerald-700 dark:text-emerald-400 font-mono">
                                  ETB {formatEtbNumber(availableCollateralCapacity)}
                                </strong>
                              </div>
                            </div>
                          </div>
                        </div>
                      )}
                    </div>
                  )}

                  {/* STEP 5: FINANCIAL CAPACITY & ALLOCATION PARAMETERS */}
                  {(wizardViewMode === 'full' || wizardStep === 5) && (
                    <div ref={allocationFormRef} className="p-4 rounded-xl bg-slate-50 dark:bg-slate-800/40 border border-slate-200 dark:border-slate-800 space-y-4">
                      <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700/60 pb-2">
                        <span className="text-xs font-bold text-slate-700 dark:text-slate-300 uppercase tracking-wider flex items-center gap-1.5">
                          <Layers className="w-4 h-4 text-blue-600" />
                          Step 5: Collateral Capacity, Allocation Limits &amp; Parameters
                        </span>
                        <span className="text-[11px] text-slate-500">
                          {selectedCollateral.code} ↔ {selectedFacility.loanReference || selectedFacility.lineCode}
                        </span>
                      </div>

                      {/* 4-CARD FINANCIAL METRICS GRID */}
                      <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
                        <div className="p-3 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-lg">
                          <span className="text-[10px] uppercase font-semibold text-slate-500 block">
                            Net Collateral Value (NSV)
                          </span>
                          <strong className="text-sm font-bold text-emerald-700 dark:text-emerald-400 tabular-nums block">
                            ETB {formatEtbNumber(netCollateralValue)}
                          </strong>
                          <span className="text-[10px] text-slate-400">
                            Haircut: {selectedCollateral.haircut ?? 20}%
                          </span>
                        </div>

                        <div className="p-3 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-lg">
                          <span className="text-[10px] uppercase font-semibold text-slate-500 block">
                            Active Allocations
                          </span>
                          <strong className="text-sm font-bold text-slate-900 dark:text-white tabular-nums block">
                            ETB {formatEtbNumber((validationResult?.currentActiveAllocations ?? selectedCollateral.currentAllocation ?? 0))}
                          </strong>
                          <span className="text-[10px] text-slate-400">Prior facility pledges</span>
                        </div>

                        <div className="p-3 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-lg">
                          <span className="text-[10px] uppercase font-semibold text-slate-500 block">
                            Available Capacity
                          </span>
                          <strong className="text-sm font-bold text-blue-700 dark:text-blue-400 tabular-nums block">
                            ETB {formatEtbNumber(availableCollateralCapacity)}
                          </strong>
                          <span className="text-[10px] text-slate-400">
                            {collateralRank === '2nd' ? '2nd-degree ceiling' : 'NSV ceiling'}
                          </span>
                        </div>

                        <div className="p-3 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-lg">
                          <span className="text-[10px] uppercase font-semibold text-slate-500 block">
                            Projected Remaining
                          </span>
                          <strong
                            className={`text-sm font-bold tabular-nums block ${remainingCapacity > 0 ? 'text-emerald-700 dark:text-emerald-400' : 'text-amber-600'
                              }`}
                          >
                            ETB {formatEtbNumber(remainingCapacity)}
                          </strong>
                          <span className="text-[10px] text-slate-400">After proposed allocation</span>
                        </div>
                      </div>

                      {/* ALLOCATION OVERFLOW WARNING BANNER */}
                      {validationResult?.excessAllocationAmount && validationResult.excessAllocationAmount > 0 ? (
                        <div className="p-3 bg-red-50 dark:bg-red-950/40 border border-red-300 dark:border-red-800 rounded-xl text-xs text-red-800 dark:text-red-300 flex items-start gap-2.5">
                          <AlertOctagon className="w-5 h-5 text-red-600 shrink-0 mt-0.5" />
                          <div>
                            <div className="font-bold uppercase tracking-wider text-[11px]">
                              Allocation Capacity Overflow Detected
                            </div>
                            <p className="mt-0.5">
                              Proposed allocation of <strong>ETB {formatEtbNumber(allocatedAmount)}</strong> results in total allocations exceeding Net Security Value by{' '}
                              <strong>ETB {formatEtbNumber(validationResult.excessAllocationAmount)} excess</strong>.
                            </p>
                          </div>
                        </div>
                      ) : null}

                      {/* FORM INPUTS */}
                      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 pt-1">
                        <div className="sm:col-span-2 space-y-2">
                          <div className="flex items-center justify-between">
                            <label className="text-xs font-semibold text-slate-700 dark:text-slate-300">
                              Allocated Security Amount (ETB) *
                            </label>
                            {/* QUICK PRESET PILLS */}
                            <div className="flex items-center gap-1.5 flex-wrap">
                              <button
                                type="button"
                                onClick={() => setAllocatedAmount(recommended100PctAllocation)}
                                className="px-2 py-0.5 text-[10px] font-bold rounded-md bg-blue-50 text-blue-700 hover:bg-blue-100 dark:bg-blue-900/60 dark:text-blue-200 border border-blue-200 dark:border-blue-800"
                              >
                                🎯 100% Loan Coverage
                              </button>
                              <button
                                type="button"
                                onClick={() => setAllocatedAmount(availableCollateralCapacity)}
                                className="px-2 py-0.5 text-[10px] font-bold rounded-md bg-emerald-50 text-emerald-700 hover:bg-emerald-100 dark:bg-emerald-900/60 dark:text-emerald-200 border border-emerald-200 dark:border-emerald-800"
                              >
                                🛡️ Max Capacity
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  const half = Math.min(
                                    availableCollateralCapacity,
                                    Math.round(facilityOutstandingExposure * 0.5 * 100) / 100
                                  );
                                  setAllocatedAmount(half);
                                }}
                                className="px-2 py-0.5 text-[10px] font-bold rounded-md bg-slate-100 text-slate-700 hover:bg-slate-200 dark:bg-slate-700 dark:text-slate-200 border border-slate-200 dark:border-slate-600"
                              >
                                50% Loan
                              </button>
                            </div>
                          </div>

                          <div className="relative">
                            <input
                              type="number"
                              step="0.01"
                              min="0.01"
                              value={allocatedAmount !== undefined && allocatedAmount !== null ? allocatedAmount : ''}
                              onChange={(e) => setAllocatedAmount(e.target.value === '' ? ('' as any) : Number(e.target.value))}
                              placeholder="e.g. 5000000.00"
                              className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-mono font-bold"
                              required
                            />
                            <button
                              type="button"
                              onClick={() => setAllocatedAmount(availableCollateralCapacity)}
                              className="absolute right-2 top-1.5 px-2 py-0.5 text-[10px] font-bold rounded bg-blue-100 hover:bg-blue-200 text-blue-800 dark:bg-blue-900 dark:text-blue-300"
                            >
                              Max Cap
                            </button>
                          </div>

                          {/* DUAL LIVE METERS */}
                          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 pt-1 text-[11px]">
                            {/* 1. COLLATERAL ALLOCATION METER */}
                            <div className="p-2 bg-white dark:bg-slate-800 rounded-lg border border-slate-200 dark:border-slate-700 space-y-1">
                              <div className="flex items-center justify-between">
                                <span className="text-slate-500 font-medium">Collateral Allocated:</span>
                                <strong className={`font-mono ${projectedCollateralAllocationPct > 100 || collateralAllocationPct > 100 ? 'text-red-600' : 'text-slate-900 dark:text-white'}`}>
                                  {projectedCollateralAllocationPct.toFixed(1)}% total ({collateralAllocationPct.toFixed(1)}% this link)
                                </strong>
                              </div>
                              <div className="w-full bg-slate-200 dark:bg-slate-700 h-1.5 rounded-full overflow-hidden">
                                <div
                                  className={`h-full transition-all duration-300 ${projectedCollateralAllocationPct > 100 || collateralAllocationPct > 100
                                      ? 'bg-red-600'
                                      : projectedCollateralAllocationPct > 80
                                        ? 'bg-amber-500'
                                        : 'bg-blue-600'
                                    }`}
                                  style={{ width: `${Math.min(100, projectedCollateralAllocationPct || collateralAllocationPct)}%` }}
                                />
                              </div>
                              <div className="text-[10px] text-slate-400">
                                This link ETB {formatEtbNumber(allocatedAmount)} | Total ETB {formatEtbNumber(currentOtherAllocations + Number(allocatedAmount || 0))} of ETB {formatEtbNumber(netCollateralValue)}
                              </div>
                            </div>

                            {/* 2. FACILITY COVERAGE METER */}
                            <div className="p-2 bg-white dark:bg-slate-800 rounded-lg border border-slate-200 dark:border-slate-700 space-y-1">
                              <div className="flex items-center justify-between">
                                <span className="text-slate-500 font-medium">Loan Coverage:</span>
                                <strong
                                  className={`font-mono ${totalFacilityCoveragePct >= 100
                                      ? 'text-emerald-700 dark:text-emerald-400'
                                      : 'text-amber-600'
                                    }`}
                                >
                                  {totalFacilityCoveragePct.toFixed(1)}% of Balance
                                </strong>
                              </div>
                              <div className="w-full bg-slate-200 dark:bg-slate-700 h-1.5 rounded-full overflow-hidden">
                                <div
                                  className={`h-full transition-all duration-300 ${totalFacilityCoveragePct >= 100
                                      ? 'bg-emerald-500'
                                      : 'bg-amber-500'
                                    }`}
                                  style={{ width: `${Math.min(100, totalFacilityCoveragePct)}%` }}
                                />
                              </div>
                              <div className="text-[10px] text-slate-400">
                                Total Secured: ETB {formatEtbNumber(totalFacilityAllocatedWithProposed)} of ETB {formatEtbNumber(facilityOutstandingExposure)}
                              </div>
                            </div>
                          </div>

                          {/* COVERAGE OVER-100% ALERT & 1-CLICK AUTO-CAP */}
                          {isOver100PctCollateral && (
                            <div className="p-2.5 bg-red-50 dark:bg-red-950/30 border border-red-300 dark:border-red-800 rounded-lg text-xs text-red-950 dark:text-red-200 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                              <div className="flex items-start gap-1.5">
                                <AlertTriangle className="w-4 h-4 text-red-600 shrink-0 mt-0.5" />
                                <div>
                                  <div className="font-bold text-[11px]">
                                    Over-100% Collateral Allocation ({projectedCollateralAllocationPct.toFixed(1)}% of NSV Capacity)
                                  </div>
                                  <span className="text-[10px] text-red-800 dark:text-red-300">
                                    Exceeds available collateral capacity (ETB {formatEtbNumber(availableCollateralCapacity)} remaining). Reduce amount to 100% or submit a <strong>Capacity Overflow Exception</strong> for <strong>RM or BRMGR</strong> approval.
                                  </span>
                                </div>
                              </div>
                              <div className="flex items-center gap-1.5 shrink-0 flex-wrap">
                                <button
                                  type="button"
                                  onClick={() => setAllocatedAmount(availableCollateralCapacity)}
                                  className="px-2.5 py-1 bg-slate-700 hover:bg-slate-800 text-white rounded-md font-bold text-[11px] transition-colors"
                                >
                                  Cap to Available
                                </button>
                                <button
                                  type="button"
                                  onClick={() => {
                                    setShowExceptionForm(true);
                                    setSubmitWithException(true);
                                    setExceptionType('Capacity Overflow');
                                    setExceptionFailedRequirement('Collateral Allocation Capacity (<= 100% of NSV)');
                                    if (wizardViewMode === 'guided') {
                                      setWizardStep(6);
                                    }
                                  }}
                                  className="px-2.5 py-1 bg-amber-600 hover:bg-amber-700 text-white rounded-md font-bold text-[11px] transition-colors"
                                >
                                  Request &gt;100% Exception (RM / BRMGR)
                                </button>
                              </div>
                            </div>
                          )}

                          {isFacilityCoverageOver100 && (
                            <div className="p-2.5 bg-amber-50 dark:bg-amber-950/40 border border-amber-300 dark:border-amber-800 rounded-lg text-xs text-amber-900 dark:text-amber-200 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                              <div className="flex items-start gap-1.5">
                                <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                                <div>
                                  <div className="font-bold text-[11px]">
                                    Facility Collateral Coverage Exceeds 100% ({totalFacilityCoveragePct.toFixed(1)}%)
                                  </div>
                                  <span className="text-[10px] text-amber-800 dark:text-amber-300">
                                    Total secured exceeds the loan balance by ETB {formatEtbNumber((totalFacilityAllocatedWithProposed - facilityOutstandingExposure))}.
                                  </span>
                                </div>
                              </div>
                              <button
                                type="button"
                                onClick={() => setAllocatedAmount(recommended100PctAllocation)}
                                className="shrink-0 px-2.5 py-1 bg-amber-600 hover:bg-amber-700 text-white rounded-md font-bold text-[11px] transition-colors"
                              >
                                Auto-Cap to 100% (ETB {formatEtbNumber(recommended100PctAllocation)})
                              </button>
                            </div>
                          )}
                        </div>

                        <div>
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            Security Rank (From Collateral Registration)
                          </label>
                          <div className="w-full px-3 py-2 text-xs rounded-xl bg-slate-50 dark:bg-slate-800/70 border border-slate-200 dark:border-slate-700 text-slate-800 dark:text-slate-200 font-semibold flex items-center justify-between">
                            <span>
                              {collateralRank === '2nd'
                                ? '2nd Degree (External 1st-Degree Claim)'
                                : '1st Degree (Dashen Bank)'}
                            </span>
                            <span className={`text-[10px] px-2 py-0.5 rounded font-bold ${
                              collateralRank === '2nd'
                                ? 'bg-amber-100 text-amber-800'
                                : 'bg-emerald-100 text-emerald-800'
                            }`}>
                              Auto-Inherited
                            </span>
                          </div>
                        </div>

                        <div>
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            Linkage Relationship *
                          </label>
                          <select
                            value={facilityAlreadyHasPrimary ? 'Secondary' : linkageType}
                            onChange={(e) => {
                              const nextType = e.target.value;
                              if (facilityAlreadyHasPrimary && nextType === 'Primary') {
                                setLinkageType('Secondary');
                                return;
                              }
                              setLinkageType(nextType);
                            }}
                            className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white font-semibold"
                          >
                            <option value="Primary" disabled={facilityAlreadyHasPrimary}>
                              Primary {facilityAlreadyHasPrimary ? '(Unavailable — facility already has a Primary collateral)' : ''}
                            </option>
                            <option value="Secondary">Secondary</option>
                          </select>
                          {facilityAlreadyHasPrimary && (
                            <p className="text-[10px] text-amber-700 dark:text-amber-400 font-semibold mt-1">
                              This facility already has a Primary collateral linkage; additional linkages must be Secondary.
                            </p>
                          )}
                        </div>

                        <div>
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            Effective Date *
                          </label>
                          <input
                            type="date"
                            value={effectiveDate}
                            onChange={(e) => setEffectiveDate(e.target.value)}
                            className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white"
                            required
                          />
                        </div>

                        <div>
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            End Date (Optional)
                          </label>
                          <input
                            type="date"
                            value={endDate}
                            onChange={(e) => setEndDate(e.target.value)}
                            className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white"
                          />
                        </div>

                        <div>
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            Utilization Order
                          </label>
                          <input
                            type="number"
                            min="1"
                            value={utilOrder !== undefined && utilOrder !== null ? utilOrder : ''}
                            onChange={(e) => setUtilOrder(e.target.value === '' ? ('' as any) : Number(e.target.value))}
                            className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white"
                          />
                        </div>

                        <div className="sm:col-span-3">
                          <label className="text-xs font-semibold text-slate-700 dark:text-slate-300 block mb-1">
                            Change Reason / Audit Justification {mode === 'edit' && !isEditingDraft && '*'}
                          </label>
                          <textarea
                            rows={2}
                            value={changeReason}
                            onChange={(e) => setChangeReason(e.target.value)}
                            placeholder={
                              mode === 'edit' && !isEditingDraft
                                ? 'Mandatory: Explain the reason for adjusting the collateral allocation or relationship terms.'
                                : 'Optional justification note for relationship link auditing.'
                            }
                            className="w-full px-3 py-2 text-xs rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 focus:ring-2 focus:ring-blue-500 text-slate-900 dark:text-white"
                            required={mode === 'edit' && !isEditingDraft}
                          />
                        </div>
                      </div>
                    </div>
                  )}

                  {/* STEP 6 & 7: ATTACHED DOCUMENTS, MISSING MANDATORY DOCUMENTS & EXCEPTION WORKFLOW */}
                  {(wizardViewMode === 'full' || wizardStep >= 6) && (
                    <div className="space-y-3">
                      {attachedLinkDocs.length > 0 && (
                        <div className="p-3.5 rounded-xl border border-emerald-200 bg-emerald-50/50 space-y-2">
                          <div className="flex items-center justify-between text-xs font-bold text-emerald-900">
                            <span className="flex items-center gap-1.5">
                              <FileText className="w-4 h-4 text-emerald-600" />
                              Attached DMS Supporting Documents ({attachedLinkDocs.length})
                            </span>
                            {validationResult?.attachedDocumentName && (
                              <span className="text-[10px] px-2 py-0.5 rounded-full bg-emerald-100 text-emerald-800">
                                Verified: {validationResult.attachedDocumentName}
                              </span>
                            )}
                          </div>
                          <div className="space-y-1.5">
                            {attachedLinkDocs.map((doc) => (
                              <div key={doc.id} className="flex items-center justify-between gap-2 px-3 py-1.5 rounded-lg bg-white border border-emerald-200 text-xs">
                                <div className="min-w-0 truncate">
                                  <span className="font-semibold text-slate-900">{doc.fileName || doc.name}</span>
                                  <span className="ml-2 text-[10px] text-slate-500">({doc.type || 'Document'} · {doc.verificationStatus || doc.status || 'Active'})</span>
                                </div>
                                <button
                                  type="button"
                                  onClick={() =>
                                    setPreviewAttachedDoc({
                                      documentId: doc.id,
                                      fileName: doc.fileName || doc.name,
                                      fileSize: doc.fileSize || 0,
                                      fileContent: doc.fileContent || '',
                                      mimeType: doc.contentType || 'application/pdf',
                                      requirementName: doc.type || doc.name,
                                    })
                                  }
                                  className="px-2.5 py-1 rounded border border-blue-300 text-[#00205B] font-semibold text-[11px] hover:bg-blue-50 flex items-center gap-1 shrink-0"
                                >
                                  <Eye className="w-3 h-3" />
                                  Preview
                                </button>
                              </div>
                            ))}
                          </div>
                        </div>
                      )}

                      {(isThirdParty || isOver100PctCollateral || (validationResult && !validationResult.canProceed) || showExceptionForm || submitWithException) && (
                        <div className="p-4 rounded-xl border border-amber-300 bg-amber-50/70 space-y-3">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <div className="text-xs font-bold text-amber-900 flex items-center gap-1.5">
                              <AlertTriangle className="w-4 h-4 text-amber-600" />
                              {validationResult && !validationResult.canProceed
                                ? (validationResult.blockingMessages?.join(' ') || validationResult.summaryMessage || 'Required document missing — attach document or submit with an Exception.')
                                : 'Third-Party Pledge & Supporting Documents (DMS)'}
                            </div>
                            <button
                              type="button"
                              onClick={() => {
                                const next = !showExceptionForm;
                                setShowExceptionForm(next);
                                if (!next) setSubmitWithException(false);
                              }}
                              className="px-2.5 py-1 rounded-lg text-[11px] font-bold bg-amber-600 hover:bg-amber-700 text-white"
                            >
                              {showExceptionForm ? 'Hide Exception Form' : 'Submit with Exception'}
                            </button>
                          </div>

                          <div className="flex flex-wrap items-center gap-2 text-xs">
                            <select
                              value={inlineDocType}
                              onChange={(e) => setInlineDocType(e.target.value)}
                              className="px-2.5 py-1.5 rounded-lg border border-amber-300 bg-white text-xs flex-1 min-w-[200px]"
                            >
                              <option value="Third-Party Pledge Agreement">Third-Party Pledge Agreement</option>
                              <option value="Third-Party Consent / Letter of Consent">Third-Party Consent / Letter of Consent</option>
                              <option value="Board Resolution">Board Resolution</option>
                              <option value="Mandatory Supporting Document">Mandatory Supporting Document</option>
                            </select>
                            <label className="px-3 py-1.5 rounded-lg bg-[#1F4E7A] hover:bg-[#163A5C] text-white font-semibold cursor-pointer inline-flex items-center gap-1.5">
                              <Upload className="w-3.5 h-3.5" />
                              {inlineDocUploading ? 'Uploading...' : 'Preview & Upload Document'}
                              <input
                                type="file"
                                className="hidden"
                                disabled={inlineDocUploading}
                                onChange={(e) => {
                                  const f = e.target.files?.[0];
                                  e.target.value = '';
                                  if (f) handleInlineDocSelect(f, inlineDocType);
                                }}
                              />
                            </label>
                          </div>

                          {showExceptionForm && (
                            <div className="p-3.5 rounded-lg bg-white border border-amber-200 space-y-3 text-xs">
                              <div className="font-bold text-[#00205B] flex items-center gap-1.5 border-b border-slate-100 pb-1.5">
                                <Shield className="w-4 h-4 text-amber-600" />
                                Exception Request &amp; Management (Routed to Configured Exception Approvers)
                              </div>
                              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                                <div>
                                  <label className="block font-semibold text-slate-700 mb-1">Exception Type *</label>
                                  <select
                                    value={exceptionType}
                                    onChange={(e) => {
                                      setExceptionType(e.target.value);
                                      setSubmitWithException(true);
                                    }}
                                    className="w-full px-2.5 py-1.5 rounded border border-slate-300 text-xs font-semibold"
                                  >
                                    {adminExceptionTypes.map((opt) => (
                                      <option key={opt} value={opt}>{opt}</option>
                                    ))}
                                  </select>
                                </div>
                                <div>
                                  <label className="block font-semibold text-slate-700 mb-1">Target Requirement</label>
                                  <input
                                    type="text"
                                    value={exceptionFailedRequirement}
                                    onChange={(e) => setExceptionFailedRequirement(e.target.value)}
                                    placeholder="e.g. Third-Party Consent / Pledge Agreement"
                                    className="w-full px-2.5 py-1.5 rounded border border-slate-300 text-xs"
                                  />
                                </div>
                              </div>
                              <div>
                                <label className="block font-semibold text-slate-700 mb-1">Business Justification / Reason *</label>
                                <textarea
                                  rows={2}
                                  value={exceptionReason}
                                  onChange={(e) => {
                                    setExceptionReason(e.target.value);
                                    if (e.target.value.trim()) setSubmitWithException(true);
                                  }}
                                  placeholder={
                                    isOver100PctCollateral || exceptionType.toLowerCase().includes('capacity')
                                      ? 'Explain the commercial justification for exceeding 100% NSV collateral capacity (routed to RM or BRMGR)...'
                                      : 'Explain why this facility link should enter Exception Approval before attaching the missing document...'
                                  }
                                  className="w-full px-2.5 py-1.5 rounded border border-slate-300 text-xs"
                                />
                              </div>
                              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                                <div>
                                  <label className="block font-semibold text-slate-700 mb-1">Risk Mitigation Comments</label>
                                  <input
                                    type="text"
                                    value={exceptionComments}
                                    onChange={(e) => setExceptionComments(e.target.value)}
                                    placeholder="Undertaking details or mitigation remarks"
                                    className="w-full px-2.5 py-1.5 rounded border border-slate-300 text-xs"
                                  />
                                </div>
                                <div>
                                  <label className="block font-semibold text-slate-700 mb-1">Target Resolution Date</label>
                                  <input
                                    type="date"
                                    value={exceptionTargetDate}
                                    onChange={(e) => setExceptionTargetDate(e.target.value)}
                                    className="w-full px-2.5 py-1.5 rounded border border-slate-300 text-xs"
                                  />
                                </div>
                              </div>
                              <label className="flex items-center gap-2 text-[11px] font-semibold text-amber-900">
                                <input
                                  type="checkbox"
                                  checked={submitWithException}
                                  onChange={(e) => setSubmitWithException(e.target.checked)}
                                />
                                Route link to Exception Approval Workflow before normal activation
                              </label>
                            </div>
                          )}
                        </div>
                      )}
                    </div>
                  )}

                  {/* STEP 8: FINAL REVIEW & SUBMIT FOR MAKER-CHECKER (hidden in streamlined view; submit is in footer) */}
                </div>
              )}
            </>
          )}

          {selectedCollateral && selectedFacility && (
            <div className="p-3 bg-[#F8FAFC] dark:bg-slate-800/60 border border-[#E2E8F0] dark:border-slate-700 rounded-xl">
              <label className="flex items-start gap-2.5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={requiresEsgReview}
                  onChange={(e) => setRequiresEsgReview(e.target.checked)}
                  className="mt-0.5 h-4 w-4 rounded border-slate-300 text-[#00205B] focus:ring-[#00205B]"
                />
                <div className="text-xs">
                  <span className="font-bold text-slate-900 dark:text-white">Requires ESG Risk Review</span>
                  <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                    Select this option if this transaction requires ESG review by the Risk Department.
                  </p>
                </div>
              </label>
            </div>
          )}

          {/* Stepper Navigation Footer & Action Buttons */}
          <div className="pt-4 border-t border-slate-100 dark:border-slate-800 flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                disabled={submitting}
                className="px-3.5 py-2 text-xs font-semibold rounded-xl bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-300 hover:bg-slate-200 dark:hover:bg-slate-700 transition-colors"
              >
                Cancel
              </button>

              {selectedCollateral && selectedFacility && wizardViewMode === 'guided' && (
                <button
                  type="button"
                  onClick={() => setWizardStep((s) => Math.max(1, s - 1))}
                  disabled={wizardStep === 1 || submitting}
                  className="px-3 py-2 text-xs font-semibold rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-300 hover:bg-slate-50 disabled:opacity-40 transition-colors flex items-center gap-1.5"
                >
                  <ArrowLeft className="w-3.5 h-3.5" />
                  Previous
                </button>
              )}
            </div>

            <div className="flex items-center gap-2">
              {(mode !== 'edit' || isEditingDraft) && selectedLoanAccountId && selectedCollateralId && (
                <button
                  type="button"
                  onClick={handleSaveDraft}
                  disabled={submitting || loadingInitial}
                  className="px-4 py-2 text-xs font-bold rounded-xl border border-slate-300 bg-slate-100 hover:bg-slate-200 text-slate-800 transition-colors disabled:opacity-50"
                >
                  Save Draft
                </button>
              )}
              {selectedCollateral && selectedFacility && wizardViewMode === 'guided' && wizardStep < 8 ? (
                <button
                  type="button"
                  onClick={() => setWizardStep((s) => Math.min(8, s + 1))}
                  className="px-4 py-2 text-xs font-bold rounded-xl bg-blue-600 hover:bg-blue-700 text-white shadow-md flex items-center gap-1.5 transition-colors"
                >
                  <span>Next Step ({wizardStep + 1} of 8)</span>
                  <ArrowRight className="w-3.5 h-3.5" />
                </button>
              ) : (
                <button
                  type="submit"
                  disabled={
                    submitting ||
                    loadingInitial ||
                    !selectedLoanAccountId ||
                    !selectedCollateralId ||
                    allocatedAmount <= 0
                  }
                  className="px-5 py-2 text-xs font-bold rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white shadow-md shadow-emerald-500/20 flex items-center gap-2 transition-colors disabled:opacity-50"
                >
                  {submitting && <div className="w-3.5 h-3.5 border-2 border-white border-t-transparent rounded-full animate-spin" />}
                  <Send className="w-3.5 h-3.5" />
                  {isEditingDraft
                    ? 'Submit Draft for Checker Authorization'
                    : mode === 'edit'
                      ? 'Update Relationship'
                      : 'Submit for Checker Authorization'}
                </button>
              )}
            </div>
          </div>
        </form>

        <DocumentAttachmentPreviewModal
          attachment={pendingUpload || previewAttachedDoc}
          onCancel={() => {
            setPendingUpload(null);
            setPreviewAttachedDoc(null);
          }}
          onConfirm={pendingUpload ? confirmPendingLinkDocUpload : undefined}
          confirmDisabled={inlineDocUploading}
          confirmLabel={inlineDocUploading ? 'Uploading...' : 'Confirm & Upload to DMS'}
        />
      </div>
    </div>
  );
};
