import { showNotice, confirmAction } from '../../utils/feedback';
import { AmountInput } from '../common/AmountInput';
import { formatEtbNumber } from '../../utils/format.ts';
import { isApprovedRecord, isNonDraftRecord } from '../../utils/recordStatus.ts';
import React, { useState, useEffect, useRef, useMemo } from 'react';
import {
  FileCheck,
  Plus,
  Eye,
  Edit,
  Save,
  RotateCw,
  AlertTriangle,
  FilePlus,
  CheckCircle,
  XCircle,
  FileText,
  Clock,
  Shield,
  ShieldCheck,
  RefreshCw,
  Ban,
  Archive,
  Play,
  Layers,
  Send,
  Upload,
  UploadCloud,
  Paperclip,
  Trash2,
  Search,
  User,
  Building2,
  Calendar,
  CreditCard,
  FileBadge,
  History,
  GitCommit,
  ArrowUpRight,
  Download,
  X,
} from 'lucide-react';
import {
  InsurancePolicy,
  PolicyEndorsement,
  Collateral,
  Customer,
  ApprovedInsurer,
  OwnershipDocument,
  UserSession,
  SystemParameter,
  ExposureAdequacySummary,
  LoanAccount,
  CollateralTaxonomy,
  InsuranceComplianceDto,
  StructuredPolicyHistoryItem,
  ValidationCheckItemDto,
  PolicyPreValidationResultDto,
  EntryTimeExceptionRequest,
  MandatoryDocumentRule,
} from '../../types';
import { DataGrid, ColumnDef } from '../layout/DataGrid';
import { StatusChip } from '../layout/StatusChip';
import {
  findMatchingTaxonomy,
  getDynamicCollateralTypes,
  resolveCollateralFieldProfile,
} from '../../utils/collateralFieldProfiles';
import { CircularProgress } from '../layout/CircularProgress';
import { cimsApi } from '../../api/cimsApi';
import { DocumentPreviewModal } from '../documents/DocumentPreviewModal';
import {
  DocumentAttachmentPreviewModal,
  PendingDocumentAttachment,
  SUPPORTED_ATTACHMENT_EXTENSIONS,
} from '../documents/DocumentAttachmentPreviewModal';
import { canMutate, isReadOnlyUser } from '../../auth/session';

interface WizardDocItem {
  id: string;
  persistedDocId?: string;
  name: string;
  type: string;
  expiryDate: string;
  remarks: string;
  fileName?: string;
  fileSize?: string;
  fileSizeNum?: number;
  contentType?: string;
  fileContent?: string;
  isMandatory?: boolean;
}

interface DocumentAttachmentZoneProps {
  title: string;
  description?: string;
  defaultDocType: string;
  documents: WizardDocItem[];
  onChange: (docs: WizardDocItem[]) => void;
  onPreviewDocument?: (doc: WizardDocItem) => void;
  required?: boolean;
  maxFiles?: number;
}

const DocumentAttachmentZone: React.FC<DocumentAttachmentZoneProps> = ({
  title,
  description = 'Attach supporting evidence, schedules, or approval memos (all document types supported, no file size limit)',
  defaultDocType,
  documents,
  onChange,
  onPreviewDocument,
  required = false,
  maxFiles = 3,
}) => {
  const [isDragging, setIsDragging] = useState(false);
  const reactId = React.useId();
  const inputId = `file-input-${defaultDocType.replace(/\s+/g, '-').toLowerCase()}-${reactId}`;

  const handleFiles = async (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0) return;
    const availableSlots = Math.max(0, maxFiles - documents.length);
    if (availableSlots === 0) return;
    const filesToRead = Array.from(fileList).slice(0, availableSlots);
    const added = await Promise.all(
      filesToRead.map(
        (file) =>
          new Promise<WizardDocItem>((resolve) => {
            const reader = new FileReader();
            reader.onload = () => {
              resolve({
                id: `DOC-${Date.now()}-${Math.floor(Math.random() * 10000)}`,
                name: file.name.replace(/\.[^/.]+$/, ''),
                type: defaultDocType,
                expiryDate: '',
                remarks: '',
                fileName: file.name,
                fileSize: (file.size / (1024 * 1024)).toFixed(2) + ' MB',
                fileSizeNum: file.size,
                contentType: file.type || 'application/pdf',
                fileContent: reader.result as string,
                isMandatory: required,
              });
            };
            reader.readAsDataURL(file);
          })
      )
    );
    onChange([...documents, ...added]);
  };

  const removeDoc = (id: string) => {
    onChange(documents.filter((d) => d.id !== id));
  };

  return (
    <div className="space-y-2">
      <div className="flex items-center justify-between">
        <label className="block font-semibold text-[#101828] text-xs flex items-center gap-1.5">
          <Paperclip className="w-3.5 h-3.5 text-[#00205B]" />
          {title} {required && <span className="text-red-600">*</span>}
        </label>
        <span className="text-[10px] text-[#5B6472]">
          {documents.length} of {maxFiles} files attached
        </span>
      </div>

      {/* Drag & Drop Upload Zone */}
      {documents.length < maxFiles && (
        <div
          onDragOver={(e) => {
            e.preventDefault();
            setIsDragging(true);
          }}
          onDragLeave={() => setIsDragging(false)}
          onDrop={(e) => {
            e.preventDefault();
            setIsDragging(false);
            handleFiles(e.dataTransfer.files);
          }}
          className={`border-2 border-dashed rounded-xl p-3.5 text-center transition-all cursor-pointer ${isDragging
            ? 'border-[#00205B] bg-slate-100'
            : 'border-slate-300 bg-slate-50 hover:bg-slate-100/70 hover:border-[#00205B]/60'
            }`}
          onClick={() => {
            const el = document.getElementById(inputId);
            if (el) el.click();
          }}
        >
          <input
            id={inputId}
            type="file"
            className="hidden"
            multiple={maxFiles > 1}
            onChange={(e) => handleFiles(e.target.files)}
          />
          <div className="flex flex-col items-center justify-center gap-1">
            <div className="w-8 h-8 rounded-full bg-blue-100 flex items-center justify-center text-[#00205B] mb-0.5">
              <UploadCloud className="w-4 h-4" />
            </div>
            <div className="text-xs font-bold text-[#00205B]">
              Click to browse or drag &amp; drop document
            </div>
            <div className="text-[10px] text-[#5B6472]">{description}</div>
          </div>
        </div>
      )}

      {/* Attached Files List */}
      {documents.length > 0 && (
        <div className="space-y-1.5 mt-2">
          {documents.map((doc) => {
            const isPdf = doc.fileName?.toLowerCase().endsWith('.pdf') || doc.contentType?.includes('pdf');
            const isImg = doc.fileName?.match(/\.(jpg|jpeg|png|tif|tiff)$/i) || doc.contentType?.includes('image');

            return (
              <div
                key={doc.id}
                className="flex items-center justify-between p-2.5 bg-white border border-[#CBD5E1] rounded-lg shadow-2xs hover:border-[#94A3B8] transition-colors"
              >
                <div className="flex items-center gap-2.5 min-w-0">
                  <div
                    className={`w-7 h-7 rounded flex items-center justify-center text-[10px] font-black shrink-0 ${isPdf
                      ? 'bg-rose-100 text-rose-700'
                      : isImg
                        ? 'bg-purple-100 text-purple-700'
                        : 'bg-blue-100 text-blue-700'
                      }`}
                  >
                    {isPdf ? 'PDF' : isImg ? 'IMG' : 'DOC'}
                  </div>
                  <div className="min-w-0">
                    <div className="text-xs font-bold text-[#101828] truncate max-w-[220px]" title={doc.fileName}>
                      {doc.fileName || doc.name}
                    </div>
                    <div className="text-[10px] text-[#5B6472] flex items-center gap-1.5">
                      <span>{doc.fileSize}</span>
                      <span>•</span>
                      <span className="text-emerald-700 font-semibold flex items-center gap-0.5">
                        <CheckCircle className="w-3 h-3 text-emerald-600" /> Ready to Attach
                      </span>
                    </div>
                  </div>
                </div>

                <div className="flex items-center gap-1">
                  {onPreviewDocument && (
                    <button
                      type="button"
                      onClick={() => onPreviewDocument(doc)}
                      className="p-1 text-slate-500 hover:text-[#00205B] transition-colors rounded"
                      title="Preview file"
                    >
                      <Eye className="w-3.5 h-3.5" />
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => removeDoc(doc.id)}
                    className="p-1 text-slate-400 hover:text-rose-600 transition-colors rounded"
                    title="Remove file"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
};

interface PolicyManagerProps {
  policies: InsurancePolicy[];
  endorsements: PolicyEndorsement[];
  collaterals: Collateral[];
  customers: Customer[];
  insurers: ApprovedInsurer[];
  documents: OwnershipDocument[];
  systemParameters?: SystemParameter[];
  taxonomies?: CollateralTaxonomy[];
  mandatoryDocRules?: MandatoryDocumentRule[];
  currentUser: UserSession;
  initialPolicyId?: string | null;
  initialDraftPolicy?: InsurancePolicy | null;
  initialRegisterCollateralId?: string | null;
  onClearDraftPolicy?: () => void;
  onClearRegisterCollateral?: () => void;
  onDraftSaved?: () => Promise<void> | void;
  onNavigate?: (page: string, params?: Record<string, any>) => void;
  onCreatePolicyDraft: (policy: Partial<InsurancePolicy>, documents?: any[], isDraft?: boolean) => Promise<void>;
  onSubmitPolicy: (policyId: string) => Promise<void>;
  onAmendPolicy: (policyId: string, policy: Partial<InsurancePolicy>, reason: string, documents?: any[]) => Promise<void>;
  onRenewPolicy: (policyId: string, newAmount: number, newPremium: number, newExpiryDate: string, documents?: any[], policyNumber?: string, newEffectiveDate?: string, insurerId?: string, insurerName?: string) => Promise<void>;
  onEndorsePolicy?: (policyId: string, endorsementNo: string, description: string, effectiveDate?: string, documentId?: string, documents?: any[]) => Promise<void>;
  onReplacePolicy?: (policyId: string, replacement: any, reason: string, documents?: any[]) => Promise<void>;
  onCancelPolicy?: (policyId: string, reason: string, documents?: any[]) => Promise<void>;
  onClosePolicy?: (policyId: string, reason: string, documents?: any[]) => Promise<void>;
  onReopenPolicy?: (policyId: string, reason: string, documents?: any[]) => Promise<void>;
  onResolveOverdueCase?: (policyId: string, resolutionType: string, resolutionNotes: string, documents?: any[]) => Promise<void>;
  onReload?: () => Promise<void>;
}

export const PolicyManager: React.FC<PolicyManagerProps> = ({
  policies,
  endorsements,
  collaterals,
  customers,
  insurers,
  documents,
  systemParameters = [],
  taxonomies = [],
  mandatoryDocRules = [],
  currentUser,
  initialPolicyId,
  initialDraftPolicy = null,
  initialRegisterCollateralId = null,
  onClearDraftPolicy,
  onClearRegisterCollateral,
  onDraftSaved,
  onNavigate,
  onCreatePolicyDraft,
  onSubmitPolicy,
  onAmendPolicy,
  onRenewPolicy,
  onEndorsePolicy,
  onReplacePolicy,
  onCancelPolicy,
  onClosePolicy,
  onReopenPolicy,
  onResolveOverdueCase,
  onReload,
}) => {
  const today = new Date();
  const isoDate = (d: Date) => d.toISOString().slice(0, 10);
  const addDaysIso = (dateStr: string, days: number): string => {
    const [y, m, d] = String(dateStr || '').slice(0, 10).split('-').map(Number);
    if (!y || !m || !d) return dateStr;
    return new Date(Date.UTC(y, m - 1, d) + days * 86400000).toISOString().slice(0, 10);
  };
  const getPolicyDurationDays = (eff?: string, exp?: string): number | null => {
    if (!eff || !exp) return null;
    const [ey, em, ed] = String(eff).slice(0, 10).split('-').map(Number);
    const [xy, xm, xd] = String(exp).slice(0, 10).split('-').map(Number);
    if (!ey || !em || !ed || !xy || !xm || !xd) return null;
    return Math.round((Date.UTC(xy, xm - 1, xd) - Date.UTC(ey, em - 1, ed)) / 86400000);
  };
  const MAX_POLICY_COVERAGE_DAYS = 364;
  const defaultEffectiveDate = isoDate(today);
  const defaultExpiryDate = addDaysIso(defaultEffectiveDate, MAX_POLICY_COVERAGE_DAYS);

  const [selectedPolicy, setSelectedPolicy] = useState<InsurancePolicy | null>(null);
  const [showDetailModal, setShowDetailModal] = useState(false);

  useEffect(() => {
    if (!showDetailModal) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && document.querySelectorAll('.fixed.inset-0').length === 1) {
        setShowDetailModal(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [showDetailModal]);
  const [activeDetailTab, setActiveDetailTab] = useState<'financials' | 'endorsements' | 'documents' | 'history'>('financials');
  const handledInitialPolicyIdRef = useRef<string | null>(null);

  useEffect(() => {
    if (selectedPolicy) {
      const updated = policies.find((p) => p.id === selectedPolicy.id);
      if (updated && updated !== selectedPolicy) {
        setSelectedPolicy(updated);
      }
    }
  }, [policies, selectedPolicy?.id]);

  useEffect(() => {
    if (initialPolicyId && policies.length > 0 && handledInitialPolicyIdRef.current !== initialPolicyId) {
      const found = policies.find(
        (p) => p.id === initialPolicyId || p.policyNumber === initialPolicyId
      );
      if (found) {
        handledInitialPolicyIdRef.current = initialPolicyId;
        setSelectedPolicy(found);
        setShowDetailModal(true);
        loadPolicyHistory(found.id);
        loadDetailCompliance(found);
      }
    }
  }, [initialPolicyId, policies]);

  const [showWizardModal, setShowWizardModal] = useState(false);
  const [showAmendModal, setShowAmendModal] = useState(false);
  const [showRenewModal, setShowRenewModal] = useState(false);
  const [showEndorseModal, setShowEndorseModal] = useState(false);
  const [showReplaceModal, setShowReplaceModal] = useState(false);
  const [showCancelModal, setShowCancelModal] = useState(false);
  const [showCloseModal, setShowCloseModal] = useState(false);
  const [showReopenModal, setShowReopenModal] = useState(false);
  const [showResolveCaseModal, setShowResolveCaseModal] = useState(false);
  const [resolutionType, setResolutionType] = useState('MANUAL_RESOLUTION');
  const [resolutionNotes, setResolutionNotes] = useState('');
  const [resolveDocuments, setResolveDocuments] = useState<WizardDocItem[]>([]);
  const [resolveSubmitting, setResolveSubmitting] = useState(false);
  const [showUploadDocModal, setShowUploadDocModal] = useState(false);
  const [showAllocationsModal, setShowAllocationsModal] = useState(false);
  const [allocModalItems, setAllocModalItems] = useState<{ collateralId: string; allocatedInsuredAmount: number }[]>([]);
  const [allocAddCollateralId, setAllocAddCollateralId] = useState('');
  const [allocAddAmount, setAllocAddAmount] = useState<number>(0);
  const [allocSubmitting, setAllocSubmitting] = useState(false);
  const [allocError, setAllocError] = useState<string | null>(null);

  const [reopenReason, setReopenReason] = useState('Reopened for active facility coverage');
  const [reopenSubmitting, setReopenSubmitting] = useState(false);
  const [policyHistoryData, setPolicyHistoryData] = useState<any>(null);
  const [loadingHistory, setLoadingHistory] = useState(false);
  const [detailCompliance, setDetailCompliance] = useState<InsuranceComplianceDto | null>(null);
  const [loadingDetailCompliance, setLoadingDetailCompliance] = useState(false);

  const loadPolicyHistory = async (policyId: string) => {
    setLoadingHistory(true);
    try {
      const data = await cimsApi.getPolicyHistory(policyId);
      setPolicyHistoryData(data);
    } catch (e) {
      console.warn('Unable to load policy history', e);
    } finally {
      setLoadingHistory(false);
    }
  };

  const loadDetailCompliance = async (policy: InsurancePolicy) => {
    if (!policy.collateralId) return;
    setLoadingDetailCompliance(true);
    try {
      const comp = await cimsApi.evaluatePolicyCompliance(policy.collateralId, policy, policy.loanAccountId);
      setDetailCompliance(comp);
    } catch (e) {
      console.warn('Unable to evaluate policy compliance', e);
    } finally {
      setLoadingDetailCompliance(false);
    }
  };

  // =========================================================================
  // Guided Insurance Registration Wizard State (3 Steps)
  // =========================================================================
  const [wizardStep, setWizardStep] = useState<1 | 2 | 3>(1);
  const [requiresEsgReview, setRequiresEsgReview] = useState<boolean>(false);
  const [wizardCustomerId, setWizardCustomerId] = useState('');
  const [customerSearchQuery, setCustomerSearchQuery] = useState('');
  const [collateralSearchQuery, setCollateralSearchQuery] = useState('');
  const [wizardColTypeFilter, setWizardColTypeFilter] = useState('');
  const [wizardColId, setWizardColId] = useState('');
  const [wizardCollateralAllocations, setWizardCollateralAllocations] = useState<Record<string, number>>({});
  const [wizardExposure, setWizardExposure] = useState<ExposureAdequacySummary | null>(null);
  const [wizardAdequacy, setWizardAdequacy] = useState<any | null>(null);
  const [modalAdequacy, setModalAdequacy] = useState<any | null>(null);
  const [loadingWizardExposure, setLoadingWizardExposure] = useState(false);
  const [wizardCompliance, setWizardCompliance] = useState<InsuranceComplianceDto | null>(null);
  const [loadingCompliance, setLoadingCompliance] = useState(false);
  const [wizardSubmitting, setWizardSubmitting] = useState(false);
  const [savingDraft, setSavingDraft] = useState(false);
  const [editingDraftPolicyId, setEditingDraftPolicyId] = useState<string>('');
  const [eligibleCollateralsFromApi, setEligibleCollateralsFromApi] = useState<Collateral[] | null>(null);
  const [pendingSlotUpload, setPendingSlotUpload] = useState<{
    slotIndex: number;
    addNewSlot?: boolean;
    fileName: string;
    fileSize: number;
    fileContent: string;
    mimeType: string;
    requirementName?: string;
  } | null>(null);
  const [previewPolicyDoc, setPreviewPolicyDoc] = useState<PendingDocumentAttachment | null>(null);
  const [policyDocUploadError, setPolicyDocUploadError] = useState('');
  const [slotDuplicateNotices, setSlotDuplicateNotices] = useState<Record<string, string>>({});

  useEffect(() => {
    if (!showWizardModal && !showAllocationsModal) return;
    let active = true;
    cimsApi.getApprovedCollateralsForInsurance()
      .then((list) => {
        if (active && Array.isArray(list)) {
          setEligibleCollateralsFromApi(list.filter((c) => isApprovedRecord(c) && c.status !== 'Released'));
        }
      })
      .catch(() => {
        if (active) setEligibleCollateralsFromApi(null);
      });
    return () => { active = false; };
  }, [showWizardModal, showAllocationsModal]);

  const defaultCurrency = systemParameters.find((p) => p.paramKey === 'default_currency')?.paramValue || 'ETB';

  const activeApprovedInsurers = (insurers || []).filter((i) => i.active !== false);

  const [wizardPolicy, setWizardPolicy] = useState<Partial<InsurancePolicy>>({
    policyNumber: '',
    insurerId: '',
    insurerName: '',
    coverageType: '',
    insuredAmount: 0,
    premium: 0,
    effectiveDate: defaultEffectiveDate,
    expiryDate: defaultExpiryDate,
    status: 'Draft',
    loanAccountId: '',
  });

  const evaluateWizardCompliance = async () => {
    if (!wizardColId) return;
    setLoadingCompliance(true);
    try {
      const comp = await cimsApi.evaluatePolicyCompliance(wizardColId, wizardPolicy, wizardPolicy.loanAccountId);
      setWizardCompliance(comp);
    } catch (e) {
      console.warn('Unable to evaluate wizard compliance', e);
    } finally {
      setLoadingCompliance(false);
    }
  };

  const [wizardDocuments, setWizardDocuments] = useState<WizardDocItem[]>([]);
  const [acknowledgedUnderinsurance, setAcknowledgedUnderinsurance] = useState(false);

  // Document upload modal state (in detail modal)
  const [uploadDocName, setUploadDocName] = useState('');
  const [uploadDocType, setUploadDocType] = useState('Insurance Policy Schedule');
  const [uploadDocExpiry, setUploadDocExpiry] = useState(defaultExpiryDate);
  const [uploadDocRemarks, setUploadDocRemarks] = useState('');
  const [uploadFile, setUploadFile] = useState<File | null>(null);
  const [uploadFileContent, setUploadFileContent] = useState('');
  const [uploadingDoc, setUploadingDoc] = useState(false);

  // Action states
  const [amendData, setAmendData] = useState<Partial<InsurancePolicy>>({});
  const [amendReason, setAmendReason] = useState('Policy coverage adjustment');
  const [amendSubmitting, setAmendSubmitting] = useState(false);
  const [amendDocuments, setAmendDocuments] = useState<WizardDocItem[]>([]);

  const [renewPolicyNumber, setRenewPolicyNumber] = useState('');
  const [renewInsurerId, setRenewInsurerId] = useState('');
  const [renewInsurerName, setRenewInsurerName] = useState('');
  const [renewAmount, setRenewAmount] = useState(0);
  const [renewPremium, setRenewPremium] = useState(0);
  const [renewEffectiveDate, setRenewEffectiveDate] = useState(defaultEffectiveDate);
  const [renewExpiryDate, setRenewExpiryDate] = useState(defaultExpiryDate);
  const [renewSubmitting, setRenewSubmitting] = useState(false);
  const [renewDocuments, setRenewDocuments] = useState<WizardDocItem[]>([]);

  const [endorsementNo, setEndorsementNo] = useState(`END-${Date.now()}`);
  const [endorsementDesc, setEndorsementDesc] = useState('Bank sole loss payee clause endorsement');
  const [endorsementEffDate, setEndorsementEffDate] = useState(defaultEffectiveDate);
  const [endorsementDocId, setEndorsementDocId] = useState('');
  const [endorseSubmitting, setEndorseSubmitting] = useState(false);
  const [endorseDocuments, setEndorseDocuments] = useState<WizardDocItem[]>([]);

  const [replacementPolicy, setReplacementPolicy] = useState<Partial<InsurancePolicy>>({});
  const [replacementReason, setReplacementReason] = useState('Change of Insurer');
  const [replaceSubmitting, setReplaceSubmitting] = useState(false);
  const [replaceDocuments, setReplaceDocuments] = useState<WizardDocItem[]>([]);

  const [cancelReason, setCancelReason] = useState('Borrower requested cancellation');
  const [cancelSubmitting, setCancelSubmitting] = useState(false);
  const [cancelDocuments, setCancelDocuments] = useState<WizardDocItem[]>([]);

  const [closeReason, setCloseReason] = useState('Loan facility fully settled');
  const [closeSubmitting, setCloseSubmitting] = useState(false);
  const [closeDocuments, setCloseDocuments] = useState<WizardDocItem[]>([]);

  const [reopenDocuments, setReopenDocuments] = useState<WizardDocItem[]>([]);
  const [docPreviewTarget, setDocPreviewTarget] = useState<OwnershipDocument | null>(null);
  const [showDocPreviewModal, setShowDocPreviewModal] = useState<boolean>(false);
  const [draggingSlotId, setDraggingSlotId] = useState<string | null>(null);
  const [batchDragOver, setBatchDragOver] = useState<boolean>(false);
  const [uninsuredFilterOnly, setUninsuredFilterOnly] = useState<boolean>(false);

  const isOriginalDraftPolicyCreator = Boolean(
    initialDraftPolicy && (
      !initialDraftPolicy.makerId ||
      String(initialDraftPolicy.makerId).trim().toLowerCase() === String(currentUser?.username || '').trim().toLowerCase() ||
      String(initialDraftPolicy.makerId).trim().toLowerCase() === String((currentUser as any)?.id || '').trim().toLowerCase()
    )
  );
  const isMaker = !isReadOnlyUser(currentUser) && (isOriginalDraftPolicyCreator || canMutate(currentUser, 'canCreate'));
  const coverageThreshold = Number(systemParameters.find((p) => p.paramKey === 'min_coverage_adequacy_pct')?.paramValue ?? 100);

  const resolvePolicyCustomer = (p: InsurancePolicy): { name: string; cif: string } => {
    const col = !p.customerId && p.collateralId
      ? collaterals.find((c) => c.id === p.collateralId || c.code === p.collateralId)
      : undefined;
    const custKey = p.customerId || col?.customerId || '';
    const cust = custKey
      ? customers.find((cu) => cu.id === custKey || cu.cif === custKey)
      : undefined;
    const name = p.customerName || cust?.name || '';
    const cif = p.customerCif || cust?.cif || cust?.id || custKey || '';
    return { name, cif };
  };

  const nonDraftPolicies = useMemo(
    () =>
      policies
        .filter((p) => isNonDraftRecord(p))
        .map((p) => {
          if (p.customerName && p.customerCif) return p;
          const info = resolvePolicyCustomer(p);
          return {
            ...p,
            customerName: info.name || p.customerName,
            customerCif: info.cif || p.customerCif,
          };
        }),
    [policies, customers, collaterals]
  );
  const [searchedCustomers, setSearchedCustomers] = useState<Customer[]>([]);
  const [searchedCollaterals, setSearchedCollaterals] = useState<Collateral[]>([]);
  const [selectedCollateralsCache, setSelectedCollateralsCache] = useState<Record<string, Collateral>>({});

  useEffect(() => {
    const q = customerSearchQuery.trim();
    if (q.length < 2) {
      setSearchedCustomers([]);
      return;
    }
    let cancelled = false;
    const timer = setTimeout(() => {
      cimsApi.getPagedCustomers(0, 50, q)
        .then((res) => { if (!cancelled) setSearchedCustomers(res?.content || []); })
        .catch(() => { });
    }, 250);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [customerSearchQuery]);

  useEffect(() => {
    const q = collateralSearchQuery.trim();
    if (q.length < 2) {
      setSearchedCollaterals([]);
      return;
    }
    let cancelled = false;
    const timer = setTimeout(() => {
      cimsApi.getApprovedCollateralsForInsurance(q)
        .then((res) => { if (!cancelled) setSearchedCollaterals(Array.isArray(res) ? res : []); })
        .catch(() => { });
    }, 250);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [collateralSearchQuery]);

  const userBranchNorm = (currentUser?.branch || '').trim().toLowerCase();
  const userRoleUpper = String(currentUser?.role || '').toUpperCase();
  const isUserBankWideOrHo =
    !userBranchNorm ||
    ['head office', 'ho', 'hq'].includes(userBranchNorm) ||
    ['SYSADMIN', 'EXEC', 'HODEPT', 'RISK', 'COMPLIANCE', 'AUDITOR', 'AUDIT', 'RDONLY', 'DISTDIR', 'SRMGMT'].some((r) =>
      userRoleUpper.includes(r)
    );
  const isCollateralInCurrentUserBranch = (c: Collateral): boolean => {
    if (isUserBankWideOrHo) return true;
    const cb = (c.branch || '').trim().toLowerCase();
    if (!cb) return true;
    return cb === userBranchNorm || cb.includes(userBranchNorm) || userBranchNorm.includes(cb);
  };

  const mergedCustomers = useMemo(() => {
    const map = new Map<string, Customer>();
    [...customers, ...searchedCustomers].forEach((c) => {
      const k = c.id || c.cif;
      if (k && !map.has(k)) map.set(k, c);
    });
    return Array.from(map.values());
  }, [customers, searchedCustomers]);

  const approvedEligibleCollaterals = useMemo(() => {
    const base = eligibleCollateralsFromApi !== null ? eligibleCollateralsFromApi : collaterals.filter(isCollateralInCurrentUserBranch);
    const map = new Map<string, Collateral>();
    [...base, ...searchedCollaterals, ...Object.values(selectedCollateralsCache)].forEach((c) => {
      const k = c.id || c.code;
      if (k && !map.has(k)) map.set(k, c);
    });
    return Array.from(map.values()).filter(
      (c) => isApprovedRecord(c) && c.status !== 'Released'
    );
  }, [eligibleCollateralsFromApi, collaterals, searchedCollaterals, selectedCollateralsCache, userBranchNorm, userRoleUpper]);

  const findCollateralById = (idOrCode?: string | null): Collateral | undefined => {
    if (!idOrCode) return undefined;
    return (
      approvedEligibleCollaterals.find((c) => c.id === idOrCode || c.code === idOrCode) ||
      searchedCollaterals.find((c) => c.id === idOrCode || c.code === idOrCode) ||
      Object.values(selectedCollateralsCache).find((c) => c.id === idOrCode || c.code === idOrCode) ||
      (eligibleCollateralsFromApi || []).find((c) => c.id === idOrCode || c.code === idOrCode) ||
      collaterals.find((c) => c.id === idOrCode || c.code === idOrCode)
    );
  };

  const selectedCustomer = mergedCustomers.find(
    (cu) => (cu.id && cu.id === wizardCustomerId) || (cu.cif && cu.cif === wizardCustomerId)
  );

  const filteredCustomers = mergedCustomers.filter((c) => {
    if (!customerSearchQuery.trim()) return true;
    const q = customerSearchQuery.toLowerCase();
    return (
      (c.name && c.name.toLowerCase().includes(q)) ||
      (c.cif && c.cif.toLowerCase().includes(q)) ||
      (c.id && c.id.toLowerCase().includes(q)) ||
      (c.segment && c.segment.toLowerCase().includes(q))
    );
  });

  const wizardCol = approvedEligibleCollaterals.find((c) => c.id === wizardColId || c.code === wizardColId)
    || collaterals.find((c) => c.id === wizardColId || c.code === wizardColId);

  const derivedCustomer = wizardCol
    ? mergedCustomers.find(
      (cu) => (cu.id && cu.id === wizardCol.customerId) || (cu.cif && cu.cif === wizardCol.customerId)
    )
    : selectedCustomer;

  const availableCollaterals = approvedEligibleCollaterals.filter((c) => {
    if (uninsuredFilterOnly) {
      const insStat = (c.insuranceStatus || '').toLowerCase();
      if (insStat && insStat !== 'uninsured' && insStat !== 'expired' && insStat !== 'gap') return false;
    }
    if (wizardColTypeFilter) {
      const filterLower = wizardColTypeFilter.trim().toLowerCase();
      const matchedTax = findMatchingTaxonomy(taxonomies, c.type, c.category);
      const colTypeLower = (matchedTax?.category || c.type || '').trim().toLowerCase();
      const colCatLower = (c.category || '').trim().toLowerCase();
      if (colTypeLower !== filterLower && colCatLower !== filterLower) return false;
    }
    if (wizardCustomerId) {
      const matchesCust = c.customerId === wizardCustomerId || (selectedCustomer && (c.customerId === selectedCustomer.cif || c.customerId === selectedCustomer.id));
      if (!matchesCust) return false;
    }
    if (collateralSearchQuery.trim()) {
      const q = collateralSearchQuery.toLowerCase();
      const cust = customers.find(
        (cu) => (cu.id && cu.id === c.customerId) || (cu.cif && cu.cif === c.customerId)
      );
      const codeMatch = (c.code || '').toLowerCase().includes(q);
      const catMatch = (c.category || '').toLowerCase().includes(q);
      const typeMatch = (c.type || '').toLowerCase().includes(q);
      const custMatch = (c.customerId || '').toLowerCase().includes(q);
      const custNameMatch = (cust?.name || '').toLowerCase().includes(q);
      const custCifMatch = (cust?.cif || '').toLowerCase().includes(q);
      const branchMatch = (c.branch || '').toLowerCase().includes(q);
      const locMatch = (c.location || '').toLowerCase().includes(q);
      const descMatch = (c.description || '').toLowerCase().includes(q);
      return codeMatch || catMatch || typeMatch || custMatch || custNameMatch || custCifMatch || branchMatch || locMatch || descMatch;
    }
    return true;
  });

  const filteredCollaterals = wizardCustomerId
    ? approvedEligibleCollaterals.filter(
      (c) =>
        c.customerId === wizardCustomerId || (selectedCustomer && (c.customerId === selectedCustomer.cif || c.customerId === selectedCustomer.id))
    )
    : availableCollaterals;

  // Determine standard mandatory insurance coverage type by Collateral Type + Collateral Category using configured taxonomies
  const getStandardCoverageForCollateral = (colType?: string, colCategory?: string): string => {
    const taxMatch = findMatchingTaxonomy(taxonomies, colType, colCategory);
    if (taxMatch) {
      const cov = taxMatch.mandatoryCoverageType?.trim();
      if (cov && cov.toLowerCase() !== 'none' && cov.toLowerCase() !== 'n/a') {
        return cov;
      }
      if (taxMatch.insuranceMandatory === false) {
        return 'None';
      }
    }
    const profile = resolveCollateralFieldProfile(colType, colCategory, taxonomies);
    if (profile === 'LAND' || profile === 'CASH_EQUIVALENT' || profile === 'MARKETABLE_SHARE' || profile === 'GUARANTEE' || profile === 'CLEAN' || profile === 'INTELLECTUAL_PROPERTY') {
      return 'None';
    }
    if (profile === 'VEHICLE') return 'Comprehensive Motor Insurance (own damage + third-party liability).';
    if (profile === 'MACHINERY') return 'All-risk comprehensive insurance covering the plant/machinery and equipment including theft and burglary coverage';
    if (profile === 'BUSINESS_MORTGAGE') return 'Comprehensive all-risk insurance covering machinery, equipment, furniture, fixtures and fitments pledged under the business mortgage including theft and burglary coverage';
    if (profile === 'INVENTORY') return 'Fire, lightning, burglary and spontaneous combustion insurance';
    if (profile === 'PRECIOUS_METAL') return 'All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit.';
    return 'Fire and Lightning insurance';
  };

  // Authoritative mandatory-insurance check resolving specific Collateral Type + Category via Admin Taxonomy matrix
  const isInsuranceMandatoryForCollateral = (col?: Collateral | null): boolean => {
    if (!col) return true;
    const isWizardTarget = Boolean(wizardColId && (col.id === wizardColId || col.code === wizardColId));
    if (isWizardTarget && wizardCompliance?.insuranceRequired !== undefined) {
      return wizardCompliance.insuranceRequired;
    }
    const taxMatch = findMatchingTaxonomy(taxonomies, col.type, col.category);
    if (taxMatch !== undefined && taxMatch.insuranceMandatory !== undefined) {
      return !!taxMatch.insuranceMandatory;
    }
    const profile = resolveCollateralFieldProfile(col.type, col.category, taxonomies);
    if (profile === 'LAND' || profile === 'CASH_EQUIVALENT' || profile === 'MARKETABLE_SHARE' || profile === 'GUARANTEE' || profile === 'CLEAN' || profile === 'INTELLECTUAL_PROPERTY') {
      return false;
    }
    return true;
  };

  // Backward-compatible alias helpers for Collateral Type & Category parameter calls
  const getStandardCoverageForCategory = (colType?: string, colCategory?: string): string =>
    getStandardCoverageForCollateral(colType, colCategory);
  const isInsuranceMandatoryForCategory = (colType?: string, colCategory?: string): boolean =>
    isInsuranceMandatoryForCollateral(colType ? ({ type: colType, category: colCategory } as Collateral) : null);

  const getTaxonomiesMatchingCollateral = (col?: Collateral | null): CollateralTaxonomy[] => {
    if (!col || !taxonomies) return [];
    const exact = findMatchingTaxonomy(taxonomies, col.type, col.category);
    if (exact) return [exact];
    const activeTax = taxonomies.filter((t) => t.active !== false);
    return activeTax.filter((t) => {
      const tc = (t.category || '').trim().toLowerCase();
      const ts = (t.subCategory || '').trim().toLowerCase();
      const ct = (col.type || '').trim().toLowerCase();
      const cc = (col.category || '').trim().toLowerCase();
      return (tc && (tc === ct || tc === cc)) || (ts && (ts === cc || ts === ct));
    });
  };

  // Dynamically configured coverage types strictly relevant to the selected Collateral Type & Category
  const availableCoverageTypes = React.useMemo(() => {
    const list = new Set<string>();
    if (taxonomies && wizardCol) {
      getTaxonomiesMatchingCollateral(wizardCol).forEach((t) => {
        const cov = t.mandatoryCoverageType?.trim();
        if (cov && cov.toLowerCase() !== 'none' && cov.toLowerCase() !== 'n/a') {
          list.add(cov);
        }
      });
    }
    if (wizardCompliance?.requiredCoverageType && wizardCompliance.requiredCoverageType.toLowerCase() !== 'none' && wizardCompliance.requiredCoverageType.toLowerCase() !== 'n/a') {
      list.add(wizardCompliance.requiredCoverageType.trim());
    }
    if (wizardPolicy.coverageType && wizardPolicy.coverageType.trim()) {
      list.add(wizardPolicy.coverageType.trim());
    }
    if (list.size === 0) {
      const fallback = getStandardCoverageForCollateral(wizardCol?.type, wizardCol?.category);
      if (fallback && fallback.toLowerCase() !== 'none' && fallback.toLowerCase() !== 'n/a') {
        list.add(fallback);
      }
    }
    return Array.from(list);
  }, [taxonomies, wizardCol, wizardCompliance, wizardPolicy.coverageType]);

  const getCoverageOptionsForPolicy = (pol?: InsurancePolicy | null): string[] => {
    const list = new Set<string>();
    if (pol?.coverageType && pol.coverageType.trim()) {
      list.add(pol.coverageType.trim());
    }
    const col = pol?.collateralId
      ? (collaterals.find((c) => c.id === pol.collateralId || c.code === pol.collateralId) ||
        approvedEligibleCollaterals.find((c) => c.id === pol.collateralId || c.code === pol.collateralId))
      : undefined;
    if (taxonomies && col) {
      getTaxonomiesMatchingCollateral(col).forEach((t) => {
        const cov = t.mandatoryCoverageType?.trim();
        if (cov && cov.toLowerCase() !== 'none' && cov.toLowerCase() !== 'n/a') {
          list.add(cov);
        }
      });
    }
    if (col) {
      const std = getStandardCoverageForCollateral(col.type, col.category);
      if (std && std.toLowerCase() !== 'none') list.add(std);
    }
    if (list.size === 0) {
      list.add('Fire and Lightning insurance');
      list.add('Comprehensive Motor Insurance (own damage + third-party liability).');
    }
    return Array.from(list);
  };

  const loadModalAdequacy = async (colId?: string) => {
    setModalAdequacy(null);
    if (!colId) return;
    try {
      const adeq = await cimsApi.getInsuranceAdequacy(colId);
      if (adeq) setModalAdequacy(adeq);
    } catch {
      // Fall back to collateral value display below
    }
  };

  const collectPolicyLineageRefs = (policy: InsurancePolicy): { ids: Set<string>; numbers: Set<string> } => {
    const ids = new Set<string>();
    const numbers = new Set<string>();
    const visited = new Set<string>();
    const queue: string[] = [];
    const enqueue = (raw?: string | null) => {
      if (!raw) return;
      const trimmed = String(raw).trim();
      if (!trimmed) return;
      const norm = trimmed.toLowerCase();
      if (!visited.has(norm)) queue.push(trimmed);
    };
    enqueue(policy.id);
    if (policy.policyNumber) {
      numbers.add(String(policy.policyNumber).trim().toLowerCase());
      enqueue(policy.policyNumber);
    }
    enqueue(policy.previousPolicyId);
    enqueue(policy.renewedFromPolicyId);
    enqueue(policy.replacesPolicyId);
    enqueue((policy as any).replacedByPolicyId);

    while (queue.length > 0) {
      const ref = queue.shift()!;
      const norm = ref.trim().toLowerCase();
      if (visited.has(norm)) continue;
      visited.add(norm);
      ids.add(norm);
      for (const cand of policies) {
        if (!cand) continue;
        const fields = [
          cand.id,
          cand.policyNumber,
          cand.previousPolicyId,
          cand.renewedFromPolicyId,
          cand.replacesPolicyId,
          (cand as any).replacedByPolicyId,
        ]
          .filter(Boolean)
          .map((x) => String(x).trim().toLowerCase());
        if (fields.includes(norm)) {
          if (cand.id) {
            ids.add(String(cand.id).trim().toLowerCase());
            enqueue(cand.id);
          }
          if (cand.policyNumber) {
            numbers.add(String(cand.policyNumber).trim().toLowerCase());
            enqueue(cand.policyNumber);
          }
          enqueue(cand.previousPolicyId);
          enqueue(cand.renewedFromPolicyId);
          enqueue(cand.replacesPolicyId);
          enqueue((cand as any).replacedByPolicyId);
        }
      }
    }
    return { ids, numbers };
  };

  const renderInsuredRangeHint = (
    enteredAmount?: number,
    policy?: InsurancePolicy | null,
    effDate?: string,
    expDate?: string
  ) => {
    const col = policy?.collateralId ? findCollateralById(policy.collateralId) : null;
    const minAmt =
      modalAdequacy?.requiredCoverageAmount && Number(modalAdequacy.requiredCoverageAmount) > 0
        ? Number(modalAdequacy.requiredCoverageAmount)
        : Number(col?.insurableValue || col?.valuationAmount || 0);
    if (!minAmt || minAmt <= 0) return null;
    const tolPct =
      modalAdequacy?.overInsuranceTolerancePct !== undefined && modalAdequacy?.overInsuranceTolerancePct !== null
        ? Number(modalAdequacy.overInsuranceTolerancePct)
        : 10;
    const maxAmt = minAmt * (1 + tolPct / 100);
    const val = Number(enteredAmount ?? policy?.insuredAmount ?? 0);
    const allocs = Array.isArray((policy as any)?.collateralAllocations) ? (policy as any).collateralAllocations : [];
    const isMultiCol = allocs.length > 1;

    // Compute overlapping independent active coverage for the primary collateral (matching backend lineage & date rules)
    let otherSum = 0;
    const overlappingOthers: Array<{ label: string; period: string; amt: number }> = [];
    if (policy?.collateralId) {
      const { ids: lineageIds, numbers: lineageNums } = collectPolicyLineageRefs(policy);
      const targetColId = String(policy.collateralId).trim().toLowerCase();
      const targetColCode = col?.code ? String(col.code).trim().toLowerCase() : '';
      const todayIso = defaultEffectiveDate;
      const effIso = effDate ? String(effDate).slice(0, 10) : (policy.effectiveDate ? String(policy.effectiveDate).slice(0, 10) : '');
      const expIso = expDate ? String(expDate).slice(0, 10) : (policy.expiryDate ? String(policy.expiryDate).slice(0, 10) : '');
      for (const other of policies) {
        if (!other) continue;
        if (other.id && lineageIds.has(String(other.id).trim().toLowerCase())) continue;
        if (other.policyNumber && lineageNums.has(String(other.policyNumber).trim().toLowerCase())) continue;
        const oAllocs = Array.isArray((other as any).collateralAllocations) ? (other as any).collateralAllocations : [];
        const matchedAlloc = oAllocs.find((a: any) => {
          const aid = String(a?.collateralId || '').trim().toLowerCase();
          return aid && (aid === targetColId || (targetColCode && aid === targetColCode));
        });
        const oCol = String(other.collateralId || '').trim().toLowerCase();
        const sameCol = Boolean(matchedAlloc) || (oCol && (oCol === targetColId || (targetColCode && oCol === targetColCode)));
        if (!sameCol) continue;
        const st = String(other.status || '').trim().toLowerCase();
        if (!['active', 'approved', 'expiring', 'expiring soon'].includes(st)) continue;
        const oExp = other.expiryDate ? String(other.expiryDate).slice(0, 10) : '';
        if (oExp && todayIso && oExp < todayIso) continue;
        const oEff = other.effectiveDate ? String(other.effectiveDate).slice(0, 10) : '';
        if (effIso && expIso && oEff && oExp) {
          // Adjacent boundary dates are sequential, not overlapping
          if (effIso >= oExp || expIso <= oEff) continue;
        }
        const oAmt = matchedAlloc ? Number(matchedAlloc.allocatedInsuredAmount || 0) : Number(other.insuredAmount || 0);
        otherSum += oAmt;
        overlappingOthers.push({
          label: other.policyNumber || other.id,
          period: oEff && oExp ? ` [${oEff} to ${oExp}]` : '',
          amt: oAmt,
        });
      }
    }

    const effectiveMax = Math.max(0, maxAmt - otherSum);
    const hasOverlap = otherSum > 0.01;
    const isBelow = !isMultiCol && val > 0 && val + 1e-6 < minAmt;
    const isAbove = !isMultiCol && (hasOverlap ? val > effectiveMax + 1e-6 : val > maxAmt + 1e-6);
    const toneClass = isAbove
      ? 'text-red-700 bg-red-50 border-red-200'
      : isBelow || (hasOverlap && effectiveMax <= 0.01)
        ? 'text-amber-800 bg-amber-50 border-amber-200'
        : 'text-emerald-800 bg-emerald-50 border-emerald-200';
    return (
      <div className={`mt-1 px-2 py-1 rounded border text-[10px] leading-snug ${toneClass}`}>
        <span className="font-semibold">{isMultiCol ? 'Primary collateral range:' : 'Allowed range:'}</span>{' '}
        <span className="font-bold tabular-nums">Min {defaultCurrency} {formatEtbNumber(minAmt)}</span>
        {' — '}
        <span className="font-bold tabular-nums">Max {defaultCurrency} {formatEtbNumber(maxAmt)}</span>
        <span className="opacity-80"> (+{tolPct}% tolerance)</span>
        {isMultiCol && (
          <div className="mt-0.5 opacity-90">
            This policy covers {allocs.length} collaterals; allocations are scaled proportionally when validated.
          </div>
        )}
        {hasOverlap && (
          <div className="font-semibold mt-0.5 text-amber-950">
            Other active overlapping coverage: {defaultCurrency} {formatEtbNumber(otherSum)} ({overlappingOthers.map((o) => `${o.label}${o.period}: ${defaultCurrency} ${formatEtbNumber(o.amt)}`).join(', ')}).
            {' '}Max allowed for this policy with selected dates:{' '}
            <span className="font-bold tabular-nums">{defaultCurrency} {formatEtbNumber(effectiveMax)}</span>.
            {effectiveMax <= 0.01
              ? ' Cancel/replace the overlapping policy or set start date on/after its expiry.'
              : ''}
          </div>
        )}
        {isAbove && (
          <div className="font-semibold mt-0.5">
            Too high by {defaultCurrency} {formatEtbNumber(val - (hasOverlap ? effectiveMax : maxAmt))}. Enter at most {defaultCurrency} {formatEtbNumber(hasOverlap ? effectiveMax : maxAmt)}.
          </div>
        )}
        {isBelow && (
          <div className="font-semibold mt-0.5">
            Short by {defaultCurrency} {formatEtbNumber(minAmt - val)}. Minimum is {defaultCurrency} {formatEtbNumber(minAmt)} (unless submitting an exception).
          </div>
        )}
      </div>
    );
  };

  const openAmendModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    const matchedInsurer = activeApprovedInsurers.find(
      (i) => (pol.insurerId && i.id === pol.insurerId) || (pol.insurerName && i.name.toLowerCase() === pol.insurerName.trim().toLowerCase())
    );
    setAmendData({
      insurerId: matchedInsurer?.id || pol.insurerId || '',
      insurerName: matchedInsurer?.name || pol.insurerName,
      coverageType: pol.coverageType,
      insuredAmount: pol.insuredAmount,
      premium: pol.premium,
      effectiveDate: pol.effectiveDate || defaultEffectiveDate,
      expiryDate: pol.expiryDate || defaultExpiryDate,
    });
    setAmendReason('Policy coverage adjustment');
    setAmendDocuments([]);
    void loadModalAdequacy(pol.collateralId);
    setShowAmendModal(true);
  };

  const openRenewModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setRenewPolicyNumber(pol.policyNumber || '');
    const matchedInsurer = activeApprovedInsurers.find(
      (i) => (pol.insurerId && i.id === pol.insurerId) ||
        (pol.insurerName && i.name.trim().toLowerCase() === pol.insurerName.trim().toLowerCase())
    );
    setRenewInsurerId(matchedInsurer?.id || pol.insurerId || '');
    setRenewInsurerName(matchedInsurer?.name || pol.insurerName || '');
    setRenewAmount(pol.insuredAmount);
    setRenewPremium(pol.premium);
    const parsedOldExp = pol.expiryDate ? new Date(`${String(pol.expiryDate).slice(0, 10)}T00:00:00`) : null;
    const isValidOldExp = parsedOldExp && !Number.isNaN(parsedOldExp.getTime());
    const todayStart = new Date(today.getFullYear(), today.getMonth(), today.getDate());
    const suggestedEff = isValidOldExp && parsedOldExp.getTime() >= todayStart.getTime()
      ? String(pol.expiryDate).slice(0, 10)
      : defaultEffectiveDate;
    const nextMaxFromEff = addDaysIso(suggestedEff, MAX_POLICY_COVERAGE_DAYS);
    const oldExpIso = pol.expiryDate ? String(pol.expiryDate).slice(0, 10) : '';
    const nextMaxFromOld = isValidOldExp && oldExpIso
      ? addDaysIso(oldExpIso, MAX_POLICY_COVERAGE_DAYS)
      : defaultExpiryDate;
    const useContinuousTerm = Boolean(isValidOldExp && nextMaxFromOld >= defaultEffectiveDate);
    setRenewEffectiveDate(useContinuousTerm ? oldExpIso : defaultEffectiveDate);
    setRenewExpiryDate(useContinuousTerm ? nextMaxFromOld : nextMaxFromEff);
    setRenewDocuments([]);
    void loadModalAdequacy(pol.collateralId);
    setShowRenewModal(true);
  };

  const openEndorseModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setEndorsementNo(`END-${Date.now()}`);
    setEndorsementDesc('Additional bank interest endorsement');
    setEndorsementEffDate(defaultEffectiveDate);
    setEndorsementDocId('');
    setEndorseDocuments([]);
    setShowEndorseModal(true);
  };

  const openReplaceModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    const matchedInsurer = activeApprovedInsurers.find(
      (i) => (pol.insurerId && i.id === pol.insurerId) || (pol.insurerName && i.name.toLowerCase() === pol.insurerName.trim().toLowerCase())
    );
    setReplacementPolicy({
      policyNumber: '',
      insurerId: matchedInsurer?.id || pol.insurerId || '',
      insurerName: matchedInsurer?.name || pol.insurerName,
      coverageType: pol.coverageType,
      insuredAmount: pol.insuredAmount,
      premium: pol.premium,
      effectiveDate: defaultEffectiveDate,
      expiryDate: defaultExpiryDate,
    });
    setReplacementReason('Change of Insurer');
    setReplaceDocuments([]);
    void loadModalAdequacy(pol.collateralId);
    setShowReplaceModal(true);
  };

  const openCancelModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setCancelReason('Borrower requested cancellation');
    setCancelDocuments([]);
    setShowCancelModal(true);
  };

  const openCloseModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setCloseReason('Loan facility fully settled');
    setCloseDocuments([]);
    setShowCloseModal(true);
  };

  const openReopenModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setReopenReason('Reopened for active facility coverage');
    setReopenDocuments([]);
    setShowReopenModal(true);
  };

  const openResolveCaseModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    setResolutionType('MANUAL_RESOLUTION');
    setResolutionNotes('');
    setResolveDocuments([]);
    setShowResolveCaseModal(true);
  };

  const openAllocationsModal = (pol: InsurancePolicy) => {
    setSelectedPolicy(pol);
    const existing = (pol.collateralAllocations && pol.collateralAllocations.length > 0)
      ? pol.collateralAllocations.map((a) => ({
        collateralId: a.collateralId,
        allocatedInsuredAmount: Number(a.allocatedInsuredAmount) || 0,
      }))
      : pol.collateralId
        ? [{ collateralId: pol.collateralId, allocatedInsuredAmount: Number(pol.insuredAmount) || 0 }]
        : [];
    setAllocModalItems(existing);
    setAllocAddCollateralId('');
    setAllocAddAmount(0);
    setAllocError(null);
    setShowAllocationsModal(true);
  };

  // Required Insurance derived from Authoritative Insurance Adequacy Assessment
  const collateralMarketVal = wizardCol?.valuationAmount || 0;
  const insurableStructureVal = wizardAdequacy?.bankAssessedInsurableValue || wizardCol?.insurableValue || collateralMarketVal;
  const outstandingExposure = wizardAdequacy?.aggregateSecuredExposure ?? (wizardExposure?.totalOutstandingExposure || 0);
  const requiredInsuranceAmount = wizardAdequacy?.requiredCoverageAmount ?? (
    isInsuranceMandatoryForCollateral(wizardCol) ? insurableStructureVal : 0
  );
  const existingActiveInsurance = wizardAdequacy?.totalInsuredAmount || 0;

  const wizardInsAmount = Number(wizardPolicy.insuredAmount || 0);
  const selectedCollateralCount = Object.keys(wizardCollateralAllocations).length;
  const wizardAllocatedInsuredAmount =
    selectedCollateralCount > 1 && wizardCol && wizardCollateralAllocations[wizardCol.id] !== undefined
      ? Number(wizardCollateralAllocations[wizardCol.id] || 0)
      : wizardInsAmount;
  const totalActiveCoverage = existingActiveInsurance + wizardAllocatedInsuredAmount;
  const wizardCoveragePct =
    requiredInsuranceAmount > 0
      ? (totalActiveCoverage / requiredInsuranceAmount) * 100
      : wizardAllocatedInsuredAmount > 0
        ? 100
        : 0;

  const effectiveCoverageThreshold =
    wizardAdequacy?.requiredCoverageAmount !== undefined && wizardAdequacy?.requiredCoverageAmount !== null
      ? 100
      : coverageThreshold;
  const isUnderinsured = requiredInsuranceAmount > 0 && (wizardCoveragePct + 1e-6) < effectiveCoverageThreshold;

  // Duplicate policy detector
  const isDuplicatePolicy = (polNumber?: string): boolean => {
    if (!polNumber) return false;
    return policies.some(
      (p) =>
        p.id !== editingDraftPolicyId &&
        p.policyNumber &&
        p.policyNumber.trim().toLowerCase() === polNumber.trim().toLowerCase() &&
        p.status !== 'Cancelled' &&
        p.status !== 'Closed' &&
        p.status !== 'Rejected'
    );
  };

  const loadWizardExposure = async (colId: string) => {
    setLoadingWizardExposure(true);
    try {
      const summary = await cimsApi.fetchCollateralExposureSummary(colId);
      setWizardExposure(summary);
      const chosenCol = collaterals.find((c) => c.id === colId || c.code === colId);

      // Evaluate compliance from backend for authoritative mandatory coverage type
      let mandatoryCov = '';
      try {
        const comp = await cimsApi.evaluatePolicyCompliance(colId);
        if (comp) {
          setWizardCompliance(comp);
          if (comp.requiredCoverageType) {
            mandatoryCov = comp.requiredCoverageType;
          }
        }
      } catch (e) {
        console.warn('Backend compliance evaluation fallback:', e);
      }

      // Query authoritative Insurance Adequacy Service for Primary (asset) & Secondary (exposure) rules
      let adequacyData: any = null;
      try {
        adequacyData = await cimsApi.getInsuranceAdequacy(colId);
        if (adequacyData) {
          setWizardAdequacy(adequacyData);
        }
      } catch (e) {
        console.warn('Authoritative adequacy assessment query fallback:', e);
      }

      const stdCoverage = mandatoryCov || getStandardCoverageForCollateral(chosenCol?.type, chosenCol?.category);
      const isMandatory = isInsuranceMandatoryForCollateral(chosenCol);
      const requiredAmt = adequacyData?.requiredCoverageAmount ?? (
        isMandatory ? (chosenCol?.insurableValue || chosenCol?.valuationAmount || 0) : 0
      );
      const existingActive = adequacyData?.totalInsuredAmount || 0;
      const coverageDeficit = Math.max(0, requiredAmt - existingActive);

      setWizardPolicy((prev) => ({
        ...prev,
        coverageType: stdCoverage || prev.coverageType || 'Fire & Allied Perils',
        insuredAmount: prev.insuredAmount && prev.insuredAmount > 0 ? prev.insuredAmount : (coverageDeficit > 0 ? coverageDeficit : requiredAmt),
        premium: prev.premium && prev.premium > 0 ? prev.premium : 0,
        policyNumber: prev.policyNumber || '',
        insurerId: prev.insurerId || activeApprovedInsurers[0]?.id || '',
        insurerName: prev.insurerName || activeApprovedInsurers[0]?.name || '',
      }));
    } catch (err) {
      console.error('Failed to load exposure for wizard:', err);
    } finally {
      setLoadingWizardExposure(false);
    }
  };

  // =========================================================================
  // Real-Time Pre-Validation & Entry-Time Exception Management State
  // =========================================================================
  const [preValidationResult, setPreValidationResult] = useState<PolicyPreValidationResultDto | null>(null);
  const [isValidating, setIsValidating] = useState<boolean>(false);
  const effectiveOverInsuranceTolPct =
    wizardAdequacy?.overInsuranceTolerancePct !== undefined && wizardAdequacy?.overInsuranceTolerancePct !== null
      ? Number(wizardAdequacy.overInsuranceTolerancePct)
      : 10;
  const maxAllowedCoverageWithTolerance =
    requiredInsuranceAmount > 0 && effectiveOverInsuranceTolPct >= 0
      ? requiredInsuranceAmount * (1 + effectiveOverInsuranceTolPct / 100)
      : 0;
  const isOverInsuredByTolerance =
    Boolean(preValidationResult?.checks?.some((c) => c.code === 'OVER_INSURANCE_TOLERANCE_EXCEEDED' && !c.passed)) ||
    (maxAllowedCoverageWithTolerance > 0 && totalActiveCoverage > maxAllowedCoverageWithTolerance + 1e-6);
  const [showExceptionModal, setShowExceptionModal] = useState<boolean>(false);
  const [exceptionSubmitting, setExceptionSubmitting] = useState<boolean>(false);
  const [selectedExceptionChecks, setSelectedExceptionChecks] = useState<string[]>([]);
  const [exceptionForm, setExceptionForm] = useState<{
    exceptionType: string;
    failedRequirement: string;
    reason: string;
    comments: string;
    evidenceDocument: string;
    evidenceFileContent?: string;
  }>({
    exceptionType: 'Missing Mandatory Document',
    failedRequirement: '',
    reason: '',
    comments: '',
    evidenceDocument: '',
    evidenceFileContent: '',
  });

  const runPreValidation = async () => {
    if (!wizardColId) return;
    setIsValidating(true);
    try {
      const candidateColId = wizardColId || Object.keys(wizardCollateralAllocations)[0] || wizardPolicy.collateralId || '';
      let selectedCol = findCollateralById(candidateColId);
      if (!selectedCol && candidateColId) {
        try {
          const fetched = await cimsApi.getCollateralById(candidateColId);
          if (fetched?.id) {
            selectedCol = fetched;
            setSelectedCollateralsCache((prev) => ({ ...prev, [fetched.id]: fetched }));
          }
        } catch {
          // keep fallback below
        }
      }
      const effectiveColId = selectedCol?.id || candidateColId;
      const custId = wizardCustomerId || selectedCol?.customerId;

      const selectedIds = Object.keys(wizardCollateralAllocations);
      const effectiveSumInsured = Number(wizardPolicy.insuredAmount) || 0;
      const allocPayload = selectedIds.length === 1
        ? [{
          collateralId: selectedIds[0],
          allocatedInsuredAmount: effectiveSumInsured,
        }]
        : selectedIds.length > 1
          ? selectedIds.map((cid) => ({
            collateralId: cid,
            allocatedInsuredAmount: Number(wizardCollateralAllocations[cid] || 0),
          }))
          : effectiveColId
            ? [{ collateralId: effectiveColId, allocatedInsuredAmount: effectiveSumInsured }]
            : undefined;

      const draftPol: Partial<InsurancePolicy> = {
        id: editingDraftPolicyId || wizardPolicy.id || undefined,
        policyNumber: wizardPolicy.policyNumber,
        insurerId: wizardPolicy.insurerId,
        insurerName: wizardPolicy.insurerName,
        coverageType: wizardPolicy.coverageType || getStandardCoverageForCollateral(selectedCol?.type, selectedCol?.category) || 'Fire and Lightning insurance',
        insuredAmount: Number(wizardPolicy.insuredAmount) || 0,
        premium: Number(wizardPolicy.premium) || 0,
        effectiveDate: wizardPolicy.effectiveDate || defaultEffectiveDate,
        expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
        collateralId: effectiveColId,
        collateralAllocations: allocPayload as any,
        customerId: custId,
        requiresEsgReview,
      };

      const docsPayload = (wizardDocuments || []).map((d) => ({
        id: d.persistedDocId || undefined,
        persistedDocId: d.persistedDocId || undefined,
        dmsRef: d.persistedDocId || undefined,
        type: d.type,
        name: d.name || d.fileName || d.type,
        fileName: d.fileName || '',
        fileSize: d.fileSizeNum || 0,
      }));

      const res = await cimsApi.preValidatePolicy(draftPol, docsPayload);
      setPreValidationResult(res);

      const underinsuredChk = res.checks?.find((c) => c.code === 'COVERAGE_ADEQUACY' && !c.passed);
      const firstOverrideable = underinsuredChk || res.checks?.find((c) => !c.passed && c.overrideable);
      if (firstOverrideable) {
        setExceptionForm((prev) => ({
          ...prev,
          exceptionType: firstOverrideable.exceptionType || 'Missing Mandatory Document',
          failedRequirement: firstOverrideable.failedRequirement || firstOverrideable.ruleName || '',
        }));
      }
    } catch (err: any) {
      console.warn('Pre-validation check failed:', err);
      setPreValidationResult(null);
    } finally {
      setIsValidating(false);
    }
  };

  useEffect(() => {
    if (wizardStep === 3 && showWizardModal && (wizardColId || Object.keys(wizardCollateralAllocations).length > 0)) {
      runPreValidation();
    }
  }, [
    wizardStep,
    showWizardModal,
    wizardColId,
    wizardPolicy.policyNumber,
    wizardPolicy.collateralId,
    wizardPolicy.coverageType,
    wizardPolicy.insuredAmount,
    wizardPolicy.premium,
    wizardPolicy.insurerName,
    wizardPolicy.effectiveDate,
    wizardPolicy.expiryDate,
    requiresEsgReview,
    JSON.stringify(wizardCollateralAllocations),
    wizardDocuments,
  ]);

  const getValidationCheckKey = (check: ValidationCheckItemDto): string =>
    String(check.checkName || check.ruleName || check.failedRequirement || check.exceptionType || '');

  const handleOpenExceptionModal = (overrideCheck?: ValidationCheckItemDto) => {
    if (isOverInsuredByTolerance) {
      showNotice(
        `Over-insurance: Please enter an amount between Min ETB ${formatEtbNumber(requiredInsuranceAmount)} and Max ETB ${formatEtbNumber(maxAllowedCoverageWithTolerance)}.\n\nCurrent total: ETB ${formatEtbNumber(totalActiveCoverage)} (max includes ${effectiveOverInsuranceTolPct}% tolerance). Over-insurance cannot be submitted as an exception.`
      );
      return;
    }
    const failedOverrideable = (preValidationResult?.checks || []).filter((c) => !c.passed && c.overrideable);
    const hasUnderinsuredPrecheck = failedOverrideable.some(
      (c) => (c.ruleKey || c.code) === 'COVERAGE_ADEQUACY' || /underinsur/i.test(c.exceptionType || '')
    );
    const syntheticUnderinsured: ValidationCheckItemDto[] =
      isUnderinsured && !hasUnderinsuredPrecheck
        ? [
          {
            category: 'Coverage',
            ruleName: 'Coverage Adequacy Threshold',
            passed: false,
            message: 'Policy insured amount is below the required collateral coverage threshold.',
            overrideable: true,
            exceptionType: 'Underinsured Collateral',
            failedRequirement: 'Coverage Adequacy Deficit',
            code: 'COVERAGE_ADEQUACY',
          },
        ]
        : [];
    const combinedFailed = [...failedOverrideable, ...syntheticUnderinsured];
    const selectedItems = overrideCheck
      ? [...new Map([overrideCheck, ...syntheticUnderinsured].map((c) => [getValidationCheckKey(c), c])).values()]
      : combinedFailed;
    const targetCheck =
      selectedItems.find((c) => c.code === 'COVERAGE_ADEQUACY' || /underinsur/i.test(c.exceptionType || '')) ||
      selectedItems[0] ||
      overrideCheck;
    setSelectedExceptionChecks(selectedItems.map(getValidationCheckKey).filter(Boolean));
    setExceptionForm({
      exceptionType: targetCheck?.exceptionType || (isUnderinsured ? 'Underinsured Collateral' : 'Missing Mandatory Document'),
      failedRequirement:
        selectedItems.length > 1
          ? selectedItems.map((c) => c.failedRequirement || c.ruleName).filter(Boolean).join('; ')
          : targetCheck?.failedRequirement || targetCheck?.ruleName || (isUnderinsured ? 'Coverage Adequacy Deficit' : 'Validation Rule Exception'),
      reason: '',
      comments: '',
      evidenceDocument: '',
      evidenceFileContent: '',
    });
    setShowExceptionModal(true);
  };

  const handleSubmitExceptionRequest = async () => {
    if (!exceptionForm.reason.trim()) {
      showNotice('Validation Error: Reason / justification is mandatory when requesting an exception.');
      return;
    }
    if (!exceptionForm.comments.trim()) {
      showNotice('Validation Error: Exception comments / operational remarks are mandatory.');
      return;
    }
    const candidateColId = wizardColId || Object.keys(wizardCollateralAllocations)[0] || wizardPolicy.collateralId || '';
    let selectedCol = findCollateralById(candidateColId);
    if (!selectedCol && candidateColId) {
      try {
        const fetched = await cimsApi.getCollateralById(candidateColId);
        if (fetched?.id) {
          selectedCol = fetched;
          setSelectedCollateralsCache((prev) => ({ ...prev, [fetched.id]: fetched }));
        }
      } catch {
        // handled below
      }
    }
    if (!selectedCol) {
      showNotice('Validation Error: A valid collateral must be selected.');
      return;
    }

    setExceptionSubmitting(true);
    try {
      const coverage = wizardPolicy.coverageType || getStandardCoverageForCollateral(selectedCol.type, selectedCol.category) || 'Fire and Lightning insurance';
      const selectedAllocIds = Object.keys(wizardCollateralAllocations);
      const effectiveExceptionInsuredAmt = Number(wizardPolicy.insuredAmount) || 0;
      const allocPayload = selectedAllocIds.length === 1
        ? [{
          collateralId: selectedAllocIds[0],
          allocatedInsuredAmount: effectiveExceptionInsuredAmt,
        }]
        : selectedAllocIds.length > 1
          ? selectedAllocIds.map((cid) => ({
            collateralId: cid,
            allocatedInsuredAmount: Number(wizardCollateralAllocations[cid] || 0),
          }))
          : [{ collateralId: selectedCol.id, allocatedInsuredAmount: effectiveExceptionInsuredAmt }];

      if (isOverInsuredByTolerance) {
        showNotice(
          `Over-insurance: Please enter an amount between Min ETB ${formatEtbNumber(requiredInsuranceAmount)} and Max ETB ${formatEtbNumber(maxAllowedCoverageWithTolerance)}.\n\nCurrent total: ETB ${formatEtbNumber(totalActiveCoverage)} (max includes ${effectiveOverInsuranceTolPct}% tolerance). Reduce Sum Insured before submitting.`
        );
        setExceptionSubmitting(false);
        return;
      }

      const draftPol: Partial<InsurancePolicy> = {
        ...wizardPolicy,
        id: editingDraftPolicyId || wizardPolicy.id || undefined,
        coverageType: coverage,
        collateralId: selectedCol.id,
        collateralAllocations: allocPayload as any,
        customerId: selectedCol.customerId || wizardCustomerId,
        status: 'Pending Exception Approval',
        requiresEsgReview,
      };

      const docsToSave = (wizardDocuments || []).map((d) => ({
        name: d.name || d.fileName || d.type,
        type: d.type,
        expiryDate: d.expiryDate,
        remarks: d.remarks,
        fileName: d.fileName,
        fileSize: d.fileSizeNum && d.fileSizeNum > 0 ? d.fileSizeNum : 102400,
        contentType: d.contentType || 'application/pdf',
        fileContent: d.fileContent,
        isMandatory: d.isMandatory,
      }));

      if (exceptionForm.evidenceDocument && exceptionForm.evidenceFileContent) {
        docsToSave.push({
          name: exceptionForm.evidenceDocument,
          type: 'Exception Supporting Evidence',
          expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
          remarks: 'Attached to Exception Request for ' + exceptionForm.failedRequirement,
          fileName: exceptionForm.evidenceDocument,
          fileSize: 102400,
          contentType: 'application/pdf',
          fileContent: exceptionForm.evidenceFileContent,
          isMandatory: true,
        });
      }

      const failedOverrideable = (preValidationResult?.checks || []).filter((c) => !c.passed && c.overrideable);
      const selectedChecksList = failedOverrideable.filter((c) =>
        selectedExceptionChecks.includes(getValidationCheckKey(c))
      );
      const exceptionsPayload = (selectedChecksList.length > 0 ? selectedChecksList : [null]).map((chk) => ({
        exceptionType: chk?.exceptionType || exceptionForm.exceptionType,
        failedRequirement: chk?.failedRequirement || chk?.ruleName || exceptionForm.failedRequirement,
        collateralId: selectedCol.id,
      }));
      const underinsuredDetected =
        isUnderinsured ||
        failedOverrideable.some((c) => c.code === 'COVERAGE_ADEQUACY' || /underinsur/i.test(c.exceptionType || ''));
      const alreadyHasUnderinsuredItem = exceptionsPayload.some((item) =>
        /underinsur|coverage/i.test(`${item.exceptionType || ''} ${item.failedRequirement || ''}`)
      );
      if (underinsuredDetected && !alreadyHasUnderinsuredItem) {
        exceptionsPayload.unshift({
          exceptionType: 'Underinsured Collateral',
          failedRequirement: 'Coverage Adequacy Deficit',
          collateralId: selectedCol.id,
        });
      }
      const primaryExcItem =
        exceptionsPayload.find((item) => /underinsur/i.test(item.exceptionType || '')) ||
        exceptionsPayload[0];

      const reqPayload: EntryTimeExceptionRequest = {
        policy: draftPol,
        collateralId: selectedCol.id,
        exceptionType: primaryExcItem?.exceptionType || exceptionForm.exceptionType,
        failedRequirement:
          exceptionsPayload.length > 1
            ? exceptionsPayload.map((e) => e.failedRequirement).filter(Boolean).join('; ')
            : primaryExcItem?.failedRequirement || exceptionForm.failedRequirement,
        reason: exceptionForm.reason.trim(),
        comments: exceptionForm.comments.trim(),
        evidenceDocument: exceptionForm.evidenceDocument,
        documents: docsToSave,
        exceptions: exceptionsPayload,
      };

      const res = await cimsApi.submitPolicyExceptionRequest(reqPayload, currentUser?.username || 'CRO_USER');
      setWizardPolicy((prev) => ({ ...prev, status: 'Pending Exception Approval' }));
      showNotice(`✓ Exception Created Successfully!\n\nException ID: ${res.exceptionId}\nStatus: Pending Exception Approval\n\nPolicy ${draftPol.policyNumber} has been saved and routed to the configured approver. Upon exception approval, the transaction will automatically resume into the standard workflow without re-keying.`);

      setShowExceptionModal(false);
      closeWizardModal();
      if (onReload) {
        await onReload();
      }
    } catch (err: any) {
      showNotice(`Exception submission failed: ${err.message || err}`);
    } finally {
      setExceptionSubmitting(false);
    }
  };

  const closeWizardModal = () => {
    setShowWizardModal(false);
    setEditingDraftPolicyId('');
    setPendingSlotUpload(null);
    setPreviewPolicyDoc(null);
    setPolicyDocUploadError('');
    setSlotDuplicateNotices({});
    if (onClearDraftPolicy) onClearDraftPolicy();
  };

  const resolveInsuranceSegment = (): string => {
    if (wizardCol?.owningSegment && String(wizardCol.owningSegment).trim()) {
      return String(wizardCol.owningSegment).trim();
    }
    const cust = selectedCustomer || customers.find((c) => c.id === wizardCustomerId || c.cif === wizardCustomerId);
    return String(cust?.segment || '').trim();
  };

  const isAllSegmentsValue = (segVal?: string): boolean => {
    const s = String(segVal || '').trim().toLowerCase().replace(/\s+/g, ' ');
    return !s || s === 'all' || s === 'all segments' || s === '*';
  };

  const isRegistrationContextRule = (colTypeVal?: string): boolean => {
    const rt = String(colTypeVal || '').trim().toLowerCase().replace(/\s+/g, ' ');
    if (!rt || rt === 'all' || rt === 'any' || rt === '*' || rt === 'all types' || rt === 'all categories' || rt === 'all subtypes' || rt === 'all sub-types') {
      return true;
    }
    return rt === 'policy registration' || rt.includes('registr');
  };

  const getConfiguredInsuranceRules = (segmentOverride?: string): MandatoryDocumentRule[] => {
    const seg = String(segmentOverride ?? resolveInsuranceSegment() ?? '').trim().toLowerCase();
    const allInsuranceCategoryRules = (mandatoryDocRules || []).filter((r) => {
      const cat = String(r.collateralCategory || '').trim().toLowerCase();
      return cat === 'insurance policy' || cat === 'insurance';
    });
    const matching = allInsuranceCategoryRules.filter((r) => {
      if (r.active === false) return false;
      if (!isRegistrationContextRule(r.collateralType)) return false;
      if (isAllSegmentsValue(r.segment) || !seg) return true;
      return String(r.segment || '')
        .toLowerCase()
        .split(/[,;/|]+/)
        .map((s) => s.trim())
        .includes(seg);
    });
    const dedup = new Map<string, MandatoryDocumentRule>();
    matching
      .sort((a, b) => Number(Boolean(b.mandatory)) - Number(Boolean(a.mandatory)))
      .forEach((r) => {
        const key = String(r.documentType || '').trim().toLowerCase();
        if (!key) return;
        const prev = dedup.get(key);
        if (!prev || (r.mandatory && !prev.mandatory)) {
          dedup.set(key, r);
        }
      });
    return Array.from(dedup.values());
  };

  const buildConfiguredInsuranceDocSlots = (expiryOverride?: string, existingDocs?: WizardDocItem[]): WizardDocItem[] => {
    const hasAnyAdminInsuranceRule = (mandatoryDocRules || []).some((r) => {
      const cat = String(r.collateralCategory || '').trim().toLowerCase();
      return cat === 'insurance policy' || cat === 'insurance';
    });
    const configured = getConfiguredInsuranceRules();
    const exp = expiryOverride || wizardPolicy.expiryDate || defaultExpiryDate;
    const baseSlots: WizardDocItem[] = hasAnyAdminInsuranceRule
      ? configured.map((r, i) => ({
        id: `doc-pol-${Date.now()}-${i + 1}`,
        name: '',
        type: r.documentType,
        expiryDate: /receipt|payment/i.test(r.documentType) ? '' : exp,
        remarks: r.mandatory ? 'Mandatory Admin-configured insurance document' : 'Optional Admin-configured insurance document',
        fileName: '',
        fileSize: '',
        fileSizeNum: 0,
        contentType: 'application/pdf',
        fileContent: '',
        isMandatory: Boolean(r.mandatory),
      }))
      : [
        {
          id: `doc-pol-${Date.now()}-1`,
          name: '',
          type: 'Insurance Policy Schedule',
          expiryDate: exp,
          remarks: 'Official policy certificate with Bank Loss Payee clause',
          fileName: '',
          fileSize: '',
          fileSizeNum: 0,
          contentType: 'application/pdf',
          fileContent: '',
          isMandatory: true,
        },
      ];

    if (existingDocs && existingDocs.length > 0) {
      const consumedExisting = new Set<number>();
      const merged = baseSlots.map((slot) => {
        const matchIdx = existingDocs.findIndex(
          (ed, idx) =>
            !consumedExisting.has(idx) &&
            String(ed.type || '').trim().toLowerCase() === String(slot.type || '').trim().toLowerCase()
        );
        if (matchIdx >= 0) {
          consumedExisting.add(matchIdx);
          return {
            ...existingDocs[matchIdx],
            isMandatory: slot.isMandatory,
          };
        }
        return slot;
      });
      existingDocs.forEach((ed, idx) => {
        if (!consumedExisting.has(idx) && (ed.fileName || ed.fileContent || ed.persistedDocId || String(ed.id || '').startsWith('doc-pol-extra-'))) {
          merged.push({ ...ed, isMandatory: false });
        }
      });
      return merged;
    }
    return baseSlots;
  };

  const availableInsuranceDocumentTypes = useMemo(() => {
    const base = [
      'Insurance Policy Schedule',
      'Premium Payment Receipt',
      'Endorsement Certificate',
      'Insurer Coverage Confirmation Letter',
      'Other Policy Document',
    ];
    const configured = (mandatoryDocRules || [])
      .filter((r) => {
        if (r.active === false) return false;
        const cat = String(r.collateralCategory || '').trim().toLowerCase();
        return cat === 'insurance policy' || cat === 'insurance';
      })
      .map((r) => String(r.documentType || '').trim())
      .filter(Boolean);
    const currentWizardTypes = (wizardDocuments || []).map((d) => String(d.type || '').trim()).filter(Boolean);
    return Array.from(new Set([...configured, ...base, ...currentWizardTypes]));
  }, [mandatoryDocRules, wizardDocuments]);

  useEffect(() => {
    if (!showWizardModal) return;
    setWizardDocuments((prev) => buildConfiguredInsuranceDocSlots(wizardPolicy.expiryDate || defaultExpiryDate, prev));
  }, [showWizardModal, wizardCustomerId, wizardColId, mandatoryDocRules]);

  useEffect(() => {
    if (!initialDraftPolicy) return;
    let draftMeta: Record<string, any> = {};
    if (initialDraftPolicy.draftPayloadJson) {
      try {
        draftMeta = JSON.parse(initialDraftPolicy.draftPayloadJson) || {};
      } catch {
        draftMeta = {};
      }
    }

    const colId = draftMeta.wizardColId || initialDraftPolicy.collateralId || '';
    const linkedCol = collaterals.find((c) => c.id === colId || c.code === colId);
    const allocMap: Record<string, number> = {};
    if (draftMeta.wizardCollateralAllocations && typeof draftMeta.wizardCollateralAllocations === 'object') {
      Object.assign(allocMap, draftMeta.wizardCollateralAllocations);
    } else if (Array.isArray(initialDraftPolicy.collateralAllocations) && initialDraftPolicy.collateralAllocations.length > 0) {
      initialDraftPolicy.collateralAllocations.forEach((a) => {
        if (a.collateralId) allocMap[a.collateralId] = Number(a.allocatedInsuredAmount || 0);
      });
    } else if (colId) {
      allocMap[colId] = Number(initialDraftPolicy.insuredAmount || 0);
    }

    const storedPolNum = initialDraftPolicy.policyNumber || '';
    const displayPolNum = storedPolNum.startsWith('DRAFT-POL-') ? '' : storedPolNum;

    setEditingDraftPolicyId(initialDraftPolicy.id);
    setRequiresEsgReview(Boolean(draftMeta.requiresEsgReview ?? initialDraftPolicy.requiresEsgReview));
    setWizardStep(Math.min(3, Math.max(1, Number(draftMeta.wizardStep) || 1)) as 1 | 2 | 3);
    setWizardCustomerId(draftMeta.wizardCustomerId || initialDraftPolicy.customerId || linkedCol?.customerId || '');
    setCustomerSearchQuery('');
    setCollateralSearchQuery('');
    setWizardColTypeFilter('');
    setWizardColId(colId);
    setWizardCollateralAllocations(allocMap);
    setWizardExposure(null);
    setWizardAdequacy(null);
    setWizardCompliance(null);
    setPreValidationResult(null);
    setShowExceptionModal(false);
    setPendingSlotUpload(null);
    setPreviewPolicyDoc(null);
    setPolicyDocUploadError('');

    setWizardPolicy({
      id: initialDraftPolicy.id,
      policyNumber: draftMeta.policyNumber ?? displayPolNum,
      insurerId: initialDraftPolicy.insurerId || draftMeta.insurerId || activeApprovedInsurers[0]?.id || '',
      insurerName: initialDraftPolicy.insurerName || draftMeta.insurerName || activeApprovedInsurers[0]?.name || '',
      coverageType: initialDraftPolicy.coverageType || draftMeta.coverageType || 'Fire & Allied Perils',
      insuredAmount: Number(initialDraftPolicy.insuredAmount ?? draftMeta.insuredAmount ?? 0),
      premium: Number(initialDraftPolicy.premium ?? draftMeta.premium ?? 0),
      effectiveDate: initialDraftPolicy.effectiveDate || draftMeta.effectiveDate || defaultEffectiveDate,
      expiryDate: initialDraftPolicy.expiryDate || draftMeta.expiryDate || defaultExpiryDate,
      status: 'Draft',
      loanAccountId: initialDraftPolicy.loanAccountId || draftMeta.loanAccountId || '',
    });

    const persistedDocs = (documents || []).filter((d) => d.entityId === initialDraftPolicy.id);
    const baseSlots: WizardDocItem[] = buildConfiguredInsuranceDocSlots(
      initialDraftPolicy.expiryDate || draftMeta.expiryDate || defaultExpiryDate
    );
    persistedDocs.forEach((pDoc) => {
      const slotIdx = baseSlots.findIndex(
        (s) => !s.fileName && s.type.toLowerCase() === String(pDoc.type || '').toLowerCase()
      );
      const mapped: WizardDocItem = {
        id: pDoc.id,
        persistedDocId: pDoc.id,
        name: pDoc.name || pDoc.fileName || pDoc.type,
        type: pDoc.type || 'Other Policy Document',
        expiryDate: pDoc.expiryDate || '',
        remarks: pDoc.remarks || '',
        fileName: pDoc.fileName || '',
        fileSize: pDoc.fileSize ? `${(Number(pDoc.fileSize) / 1024).toFixed(1)} KB` : 'Stored in DMS',
        fileSizeNum: Number(pDoc.fileSize || 0),
        contentType: pDoc.contentType || 'application/pdf',
        fileContent: '',
        isMandatory: slotIdx >= 0 ? Boolean(baseSlots[slotIdx].isMandatory) : false,
      };
      if (slotIdx >= 0) {
        baseSlots[slotIdx] = mapped;
      } else {
        baseSlots.push(mapped);
      }
    });
    setWizardDocuments(baseSlots);
    setShowWizardModal(true);
    if (colId) {
      loadWizardExposure(colId);
    }
  }, [initialDraftPolicy]);

  const handleStartWizard = () => {
    setEditingDraftPolicyId('');
    setRequiresEsgReview(false);
    setPendingSlotUpload(null);
    setPreviewPolicyDoc(null);
    setPolicyDocUploadError('');
    setSlotDuplicateNotices({});
    setWizardStep(1);
    setWizardCustomerId('');
    setCustomerSearchQuery('');
    setCollateralSearchQuery('');
    setWizardColTypeFilter('');
    setWizardColId('');
    setWizardCollateralAllocations({});
    setWizardExposure(null);
    setWizardCompliance(null);
    setUninsuredFilterOnly(false);
    setPreValidationResult(null);
    setShowExceptionModal(false);

    setWizardPolicy({
      policyNumber: '',
      insurerId: activeApprovedInsurers[0]?.id || '',
      insurerName: activeApprovedInsurers[0]?.name || '',
      coverageType: 'Fire & Allied Perils',
      insuredAmount: 0,
      premium: 0,
      effectiveDate: defaultEffectiveDate,
      expiryDate: defaultExpiryDate,
      status: 'Draft',
      loanAccountId: '',
    });
    setAcknowledgedUnderinsurance(false);

    // Dynamic Admin-configured policy document slots (DMS)
    setWizardDocuments(buildConfiguredInsuranceDocSlots(defaultExpiryDate));
    setShowWizardModal(true);
  };

  useEffect(() => {
    if (!initialRegisterCollateralId) return;
    let active = true;
    (async () => {
      let col = findCollateralById(initialRegisterCollateralId);
      if (!col) {
        try {
          col = (await cimsApi.getCollateralById(initialRegisterCollateralId)) ?? undefined;
        } catch {
          col = undefined;
        }
      }
      if (!active) return;

      if (!col) {
        showNotice('Collateral not found or outside your authorized visibility scope. Insurance registration cannot proceed.');
        onClearRegisterCollateral?.();
        return;
      }
      if (!isApprovedRecord(col)) {
        showNotice(
          `Collateral ${col.code || col.id} is not eligible for insurance registration yet because its status is "${col.status || 'Pending'}" (not Authorized/Active).`
        );
        onClearRegisterCollateral?.();
        return;
      }
      if (col.status === 'Released') {
        showNotice(`Collateral ${col.code || col.id} is already Released and cannot be linked to a new insurance policy.`);
        onClearRegisterCollateral?.();
        return;
      }
      if (!isCollateralInCurrentUserBranch(col)) {
        showNotice(
          `Branch Access Notice: Collateral ${col.code || col.id} belongs to branch "${col.branch || 'N/A'}", whereas you are logged into "${currentUser?.branch || 'your branch'}". Select an eligible collateral from your authorized branch.`
        );
        onClearRegisterCollateral?.();
        return;
      }

      handleStartWizard();
      setSelectedCollateralsCache((prev) => ({ ...prev, [col!.id]: col! }));
      setWizardColId(col.id);
      setWizardCustomerId(col.customerId || '');
      const baseAmount = Number(col.insurableValue || col.estimatedValue || col.valuationAmount || 0);
      setWizardCollateralAllocations({ [col.id]: baseAmount });
      const stdCoverage = getStandardCoverageForCollateral(col.type, col.category);
      setWizardPolicy((prev) => ({
        ...prev,
        coverageType: stdCoverage && stdCoverage !== 'None' ? stdCoverage : prev.coverageType || 'Fire & Allied Perils',
        insuredAmount: baseAmount,
      }));
      loadWizardExposure(col.id);
      onClearRegisterCollateral?.();
    })();
    return () => {
      active = false;
    };
  }, [initialRegisterCollateralId, collaterals]);

  const isPolicySlotUploaded = (doc: WizardDocItem): boolean =>
    Boolean(doc.fileName && (doc.fileContent || doc.persistedDocId));

  const normDocType = (docType?: string): string =>
    String(docType || '').trim().toLowerCase();

  const getUploadedDocTypes = (docsList: WizardDocItem[], excludeIndex?: number): Set<string> => {
    const set = new Set<string>();
    (docsList || []).forEach((d, idx) => {
      if (excludeIndex !== undefined && idx === excludeIndex) return;
      if (isPolicySlotUploaded(d) && d.type) {
        set.add(normDocType(d.type));
      }
    });
    return set;
  };

  const validateAndReadSlotFile = (file: File, targetSlotIndex: number, addNewSlot = false) => {
    setPolicyDocUploadError('');

    const targetSlot = !addNewSlot ? wizardDocuments[targetSlotIndex] : undefined;
    const targetType = targetSlot ? targetSlot.type : 'Other Policy Document';
    const uploadedTypes = getUploadedDocTypes(wizardDocuments, addNewSlot ? undefined : targetSlotIndex);
    if (targetType && uploadedTypes.has(normDocType(targetType))) {
      const msg = `Already uploaded: "${targetType}" has already been attached for this policy registration. Remove the existing upload first to upload a new file.`;
      setPolicyDocUploadError(msg);
      if (targetSlot) {
        setSlotDuplicateNotices((prev) => ({ ...prev, [targetSlot.id]: 'Already uploaded' }));
      }
      return;
    }

    const reader = new FileReader();
    reader.onload = () => {
      const content = String(reader.result || '');
      const duplicate = wizardDocuments.some((doc, idx) =>
        (!addNewSlot && idx === targetSlotIndex)
          ? false
          : (String(doc.fileName || '').toLowerCase() === file.name.toLowerCase() && Number(doc.fileSizeNum || 0) === file.size)
          || (!!doc.fileContent && doc.fileContent === content)
      );
      if (duplicate) {
        setPolicyDocUploadError(`"${file.name}" is already attached to this policy registration.`);
        return;
      }
      const reqName = targetSlot
        ? (targetSlot.name || targetSlot.type)
        : 'Additional Policy Document';
      setPendingSlotUpload({
        slotIndex: targetSlotIndex,
        addNewSlot,
        fileName: file.name,
        fileSize: file.size,
        fileContent: content,
        mimeType: file.type || 'application/octet-stream',
        requirementName: reqName,
      });
    };
    reader.onerror = () => setPolicyDocUploadError('The selected file could not be read. Please try again.');
    reader.readAsDataURL(file);
  };

  const confirmPendingSlotUpload = () => {
    if (!pendingSlotUpload) return;
    const { slotIndex, addNewSlot, fileName, fileSize, fileContent, mimeType } = pendingSlotUpload;
    let blockedDuplicateType: string | null = null;
    setWizardDocuments((prev) => {
      const updated = [...prev];
      const targetSlot = !addNewSlot ? updated[slotIndex] : undefined;
      const targetType = targetSlot ? targetSlot.type : 'Other Policy Document';
      const uploadedTypes = getUploadedDocTypes(updated, addNewSlot ? undefined : slotIndex);
      if (targetType && uploadedTypes.has(normDocType(targetType))) {
        blockedDuplicateType = targetType;
        return prev;
      }
      if (!addNewSlot && targetSlot) {
        updated[slotIndex] = {
          ...targetSlot,
          persistedDocId: undefined,
          fileName,
          fileSize: `${(fileSize / (1024 * 1024)).toFixed(2)} MB`,
          fileSizeNum: fileSize,
          contentType: mimeType || 'application/pdf',
          fileContent,
          name: targetSlot.name || fileName.replace(/\.[^/.]+$/, ''),
        };
        setSlotDuplicateNotices((n) => {
          const next = { ...n };
          delete next[targetSlot.id];
          return next;
        });
        return updated;
      }
      return [
        ...updated,
        {
          id: `doc-pol-extra-${Date.now()}`,
          name: fileName.replace(/\.[^/.]+$/, ''),
          type: 'Other Policy Document',
          expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
          remarks: 'Additional policy document',
          fileName,
          fileSize: `${(fileSize / (1024 * 1024)).toFixed(2)} MB`,
          fileSizeNum: fileSize,
          contentType: mimeType || 'application/pdf',
          fileContent,
          isMandatory: false,
        },
      ];
    });
    setPendingSlotUpload(null);
    if (blockedDuplicateType) {
      setPolicyDocUploadError(`Already uploaded: "${blockedDuplicateType}" has already been uploaded.`);
    } else {
      setPolicyDocUploadError('');
    }
  };

  const handleFileForSlot = (file: File, slotIndex: number) => {
    validateAndReadSlotFile(file, slotIndex, false);
  };

  const handleBatchDropFiles = (files: FileList | File[]) => {
    const fileArr = Array.from(files);
    if (fileArr.length === 1) {
      const uploadedTypes = getUploadedDocTypes(wizardDocuments);
      const emptyIdx = wizardDocuments.findIndex(
        (d) => !isPolicySlotUploaded(d) && !uploadedTypes.has(normDocType(d.type))
      );
      if (emptyIdx >= 0) {
        validateAndReadSlotFile(fileArr[0], emptyIdx, false);
      } else {
        validateAndReadSlotFile(fileArr[0], wizardDocuments.length, true);
      }
      return;
    }

    const claimedTypes = getUploadedDocTypes(wizardDocuments);
    const availableSlotIndices: number[] = [];
    wizardDocuments.forEach((d, idx) => {
      if (!isPolicySlotUploaded(d) && !claimedTypes.has(normDocType(d.type))) {
        availableSlotIndices.push(idx);
        claimedTypes.add(normDocType(d.type));
      }
    });

    fileArr.forEach((file, batchPos) => {
      const targetIdx = batchPos < availableSlotIndices.length ? availableSlotIndices[batchPos] : -1;
      const canAddOther = targetIdx < 0 && !claimedTypes.has(normDocType('Other Policy Document'));
      if (canAddOther) {
        claimedTypes.add(normDocType('Other Policy Document'));
      }
      if (targetIdx < 0 && !canAddOther) {
        setPolicyDocUploadError('Already uploaded: Remaining dropped files were skipped because their document types are already uploaded.');
        return;
      }

      const reader = new FileReader();
      reader.onload = () => {
        setWizardDocuments((prev) => {
          const updated = [...prev];
          if (targetIdx >= 0 && updated[targetIdx]) {
            const tType = normDocType(updated[targetIdx].type);
            if (getUploadedDocTypes(updated, targetIdx).has(tType)) {
              setPolicyDocUploadError(`Already uploaded: "${updated[targetIdx].type}" already has an uploaded document.`);
              return prev;
            }
            updated[targetIdx] = {
              ...updated[targetIdx],
              persistedDocId: undefined,
              fileName: file.name,
              fileSize: (file.size / (1024 * 1024)).toFixed(2) + ' MB',
              fileSizeNum: file.size,
              contentType: file.type || 'application/pdf',
              fileContent: reader.result as string,
              name: updated[targetIdx].name || file.name.replace(/\.[^/.]+$/, ''),
            };
            return updated;
          } else {
            if (getUploadedDocTypes(updated).has(normDocType('Other Policy Document'))) {
              setPolicyDocUploadError('Already uploaded: "Other Policy Document" already has an uploaded document.');
              return prev;
            }
            return [
              ...updated,
              {
                id: `doc-pol-extra-${Date.now()}-${batchPos}`,
                name: file.name.replace(/\.[^/.]+$/, ''),
                type: 'Other Policy Document',
                expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
                remarks: 'Additional policy document',
                fileName: file.name,
                fileSize: (file.size / (1024 * 1024)).toFixed(2) + ' MB',
                fileSizeNum: file.size,
                contentType: file.type || 'application/pdf',
                fileContent: reader.result as string,
                isMandatory: false,
              },
            ];
          }
        });
      };
      reader.readAsDataURL(file);
    });
  };

  const missingPolicyDocs = wizardDocuments.filter(
    (d) => d.isMandatory && (!d.fileName || (!d.fileContent && !d.persistedDocId))
  );

  const getStep1Errors = (): string[] => {
    const errors: string[] = [];
    if (!wizardColId) errors.push('Please select a pledged collateral asset.');
    return errors;
  };

  const getStep2Errors = (): string[] => {
    const errors: string[] = [];
    if (!wizardCol) errors.push('Pledged collateral details could not be resolved.');
    return errors;
  };

  const getStep3Errors = (): string[] => {
    const errors: string[] = [];
    if (loadingWizardExposure) errors.push('Please wait while collateral exposure calculations are retrieved.');
    return errors;
  };

  const getStep4Errors = (): string[] => {
    const errors: string[] = [];
    if (!wizardPolicy.policyNumber || wizardPolicy.policyNumber.trim() === '') {
      errors.push('Policy Number is mandatory.');
    } else if (isDuplicatePolicy(wizardPolicy.policyNumber)) {
      errors.push(`A policy with number "${wizardPolicy.policyNumber}" already exists.`);
    }

    if (!wizardPolicy.insurerId && !wizardPolicy.insurerName) {
      errors.push('Approved Insurer selection is mandatory.');
    } else {
      const isApproved = activeApprovedInsurers.some(
        (i) => (wizardPolicy.insurerId && i.id === wizardPolicy.insurerId) ||
          i.name.trim().toLowerCase() === (wizardPolicy.insurerName || '').trim().toLowerCase()
      );
      if (!isApproved) errors.push('Selected insurer is not an active approved insurance company.');
    }

    if (!wizardPolicy.coverageType || wizardPolicy.coverageType.trim() === '') {
      errors.push('Coverage Type is mandatory.');
    }

    if (!wizardPolicy.insuredAmount || Number(wizardPolicy.insuredAmount) <= 0) {
      errors.push('Insured Amount must be greater than zero.');
    }
    if (wizardPolicy.premium === undefined || wizardPolicy.premium === null || Number(wizardPolicy.premium) <= 0) {
      errors.push('Annual Premium must be specified and greater than zero.');
    }
    if (!wizardPolicy.effectiveDate) errors.push('Effective Date is mandatory.');
    if (!wizardPolicy.expiryDate) errors.push('Expiry Date is mandatory.');

    if (wizardPolicy.effectiveDate && wizardPolicy.expiryDate) {
      const durationDays = getPolicyDurationDays(wizardPolicy.effectiveDate, wizardPolicy.expiryDate);
      if (durationDays === null || durationDays <= 0) {
        errors.push('Expiry Date must be strictly after Effective Date.');
      } else if (durationDays > MAX_POLICY_COVERAGE_DAYS) {
        errors.push(`Insurance coverage period (${durationDays} days) cannot exceed the maximum allowed ${MAX_POLICY_COVERAGE_DAYS} days.`);
      }
    }
    return errors;
  };

  const serializePolicyDocuments = (docs: WizardDocItem[]) =>
    (docs || [])
      .filter((d) => (d.fileContent || d.persistedDocId || d.fileName))
      .map((d) => ({
        id: d.persistedDocId || undefined,
        name: d.name || d.fileName || d.type,
        type: d.type,
        expiryDate: d.expiryDate,
        remarks: d.remarks,
        fileName: d.fileName || d.name || d.type,
        fileSize: typeof d.fileSizeNum === 'number' && d.fileSizeNum > 0
          ? d.fileSizeNum
          : (typeof d.fileSize === 'number' && d.fileSize > 0 ? d.fileSize : 102400),
        contentType: d.contentType || 'application/pdf',
        fileContent: d.fileContent,
        isMandatory: d.isMandatory,
      }));

  const getStep5Errors = (): string[] => {
    const errors: string[] = [];
    const totalActive = existingActiveInsurance + wizardAllocatedInsuredAmount;
    const configuredTol =
      wizardAdequacy?.overInsuranceTolerancePct !== undefined && wizardAdequacy?.overInsuranceTolerancePct !== null
        ? Number(wizardAdequacy.overInsuranceTolerancePct)
        : 10;
    const maxAllowedCoverage =
      requiredInsuranceAmount > 0 && configuredTol >= 0
        ? requiredInsuranceAmount * (1 + configuredTol / 100)
        : 0;
    if (requiredInsuranceAmount > 0 && totalActive + 1e-6 < requiredInsuranceAmount) {
      const hasActiveException = wizardAdequacy?.hasActiveException;
      if (!hasActiveException) {
        errors.push(
          `Underinsured: Allowed range is Min ${defaultCurrency} ${formatEtbNumber(requiredInsuranceAmount)}${maxAllowedCoverage > 0 ? ` — Max ${defaultCurrency} ${formatEtbNumber(maxAllowedCoverage)}` : ''}. Current total is ${defaultCurrency} ${formatEtbNumber(totalActive)} (short by ${defaultCurrency} ${formatEtbNumber(requiredInsuranceAmount - totalActive)}). Increase the amount or submit as an exception.`
        );
      }
    } else if (maxAllowedCoverage > 0 && totalActive > maxAllowedCoverage + 1e-6) {
      errors.push(
        `Over-insurance: Please enter between Min ${defaultCurrency} ${formatEtbNumber(requiredInsuranceAmount)} and Max ${defaultCurrency} ${formatEtbNumber(maxAllowedCoverage)}. Current total is ${defaultCurrency} ${formatEtbNumber(totalActive)} (max includes ${configuredTol}% tolerance).`
      );
    }
    if (missingPolicyDocs.length > 0) {
      errors.push(
        `Missing digital file attachments for mandatory document(s): ` +
        missingPolicyDocs.map((m) => m.type).join(', ')
      );
    }
    return errors;
  };

  const buildPolicyWizardDocsPayload = () => serializePolicyDocuments(wizardDocuments || []);

  const handleSavePolicyDraft = async () => {
    if (wizardPolicy.status === 'Pending Exception Approval' || wizardPolicy.status === 'Pending Approval') {
      showNotice('Policies already submitted for approval or exception cannot be saved as drafts.');
      return;
    }
    setSavingDraft(true);
    try {
      const selectedCol = findCollateralById(wizardColId);
      if (selectedCol && !isApprovedRecord(selectedCol)) {
        showNotice('Only fully approved collaterals can be linked to an insurance policy.');
        setSavingDraft(false);
        return;
      }
      const selectedIds = Object.keys(wizardCollateralAllocations).filter((cid) => Number(wizardCollateralAllocations[cid] || 0) >= 0);
      const effectiveIds = selectedIds.length > 0 ? selectedIds : (selectedCol ? [selectedCol.id] : []);
      const insAmtNum = Number(wizardPolicy.insuredAmount || 0);
      const allocationsPayload = effectiveIds.map((cid) => ({
        collateralId: cid,
        allocatedInsuredAmount: Number(wizardCollateralAllocations[cid] || (effectiveIds.length === 1 ? insAmtNum : 0)),
      }));

      const draftPayloadJson = JSON.stringify({
        wizardStep,
        wizardCustomerId,
        wizardColId,
        wizardCollateralAllocations,
        policyNumber: wizardPolicy.policyNumber || '',
        insurerId: wizardPolicy.insurerId || '',
        insurerName: wizardPolicy.insurerName || '',
        coverageType: wizardPolicy.coverageType || '',
        insuredAmount: insAmtNum,
        premium: Number(wizardPolicy.premium || 0),
        effectiveDate: wizardPolicy.effectiveDate || defaultEffectiveDate,
        expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
        loanAccountId: wizardPolicy.loanAccountId || '',
        requiresEsgReview,
      });

      const policyData: Partial<InsurancePolicy> = {
        ...wizardPolicy,
        id: editingDraftPolicyId || wizardPolicy.id || undefined,
        coverageType: wizardPolicy.coverageType || (selectedCol ? getStandardCoverageForCollateral(selectedCol.type, selectedCol?.category) : '') || 'Fire and Lightning insurance',
        collateralId: selectedCol?.id || wizardColId || undefined,
        collateralAllocations: allocationsPayload,
        customerId: selectedCol?.customerId || wizardCustomerId || undefined,
        status: 'Draft',
        requiresEsgReview,
        draftPayloadJson,
      };

      const docsToSave = buildPolicyWizardDocsPayload();
      await onCreatePolicyDraft(policyData, docsToSave, true);
      if (onDraftSaved) await onDraftSaved();
      showNotice('Insurance Policy Draft saved successfully. You can reopen and submit it from Workflow Approval > Drafts.');
      closeWizardModal();
    } catch (err: any) {
      showNotice(`Draft save failed: ${err.message || err}`);
    } finally {
      setSavingDraft(false);
    }
  };

  const handleFinishWizard = async () => {
    if (!wizardColId) {
      showNotice('Please select a pledged collateral asset in Step 1.');
      setWizardStep(1);
      return;
    }
    const insAmt = Number(wizardPolicy.insuredAmount || 0);
    if (insAmt <= 0) {
      showNotice('Insured amount must be greater than zero.');
      setWizardStep(2);
      return;
    }
    const wizardDurationDays = getPolicyDurationDays(wizardPolicy.effectiveDate, wizardPolicy.expiryDate);
    if (wizardDurationDays === null || wizardDurationDays <= 0) {
      showNotice('Expiry Date must be strictly after Effective Date.');
      setWizardStep(2);
      return;
    }
    if (wizardDurationDays > MAX_POLICY_COVERAGE_DAYS) {
      showNotice(`Insurance coverage period (${wizardDurationDays} days) cannot exceed ${MAX_POLICY_COVERAGE_DAYS} days.`);
      setWizardStep(2);
      return;
    }
    const overInsuredPrecheck = preValidationResult?.checks?.find(
      (c) => c.code === 'OVER_INSURANCE_TOLERANCE_EXCEEDED' && !c.passed
    );
    if (overInsuredPrecheck || isOverInsuredByTolerance) {
      showNotice(
        overInsuredPrecheck?.message ||
        `Over-insurance: Please enter between Min ${defaultCurrency} ${formatEtbNumber(requiredInsuranceAmount)} and Max ${defaultCurrency} ${formatEtbNumber(maxAllowedCoverageWithTolerance)}.\n\nCurrent total: ${defaultCurrency} ${formatEtbNumber(totalActiveCoverage)} (max includes ${effectiveOverInsuranceTolPct}% tolerance).`
      );
      setWizardStep(2);
      return;
    }
    if (missingPolicyDocs.length > 0) {
      showNotice(
        `Cannot submit: Missing uploaded files for mandatory policy document(s):\n\n• ` +
        missingPolicyDocs.map((m) => m.type).join('\n• ') +
        `\n\nPlease attach valid digital files before submitting.`
      );
      setWizardStep(3);
      return;
    }

    setWizardSubmitting(true);
    try {
      let selectedCol = findCollateralById(wizardColId);
      if (!selectedCol) {
        const fetched = await cimsApi.getCollateralById(wizardColId);
        if (fetched) {
          selectedCol = fetched;
          setSelectedCollateralsCache((prev) => ({ ...prev, [fetched.id]: fetched }));
        }
      }
      if (!selectedCol || !isApprovedRecord(selectedCol)) {
        showNotice('Selected collateral asset is not found or has not completed final approval.');
        return;
      }
      const selectedIds = Object.keys(wizardCollateralAllocations);
      const effectiveIds = selectedIds.length > 0 ? selectedIds : [selectedCol.id];
      const insAmtNum = Number(wizardPolicy.insuredAmount || 0);
      const allocationsPayload = effectiveIds.map((cid) => {
        const rawAlloc = wizardCollateralAllocations[cid];
        const amt = effectiveIds.length === 1
          ? insAmtNum
          : (rawAlloc && rawAlloc > 0 ? Number(rawAlloc) : 0);
        return { collateralId: cid, allocatedInsuredAmount: amt };
      });
      const totalAlloc = allocationsPayload.reduce((s, a) => s + a.allocatedInsuredAmount, 0);
      if (allocationsPayload.some((a) => a.allocatedInsuredAmount <= 0)) {
        showNotice('Every selected collateral must have an explicit Allocated Insured Amount greater than zero.');
        setWizardSubmitting(false);
        return;
      }
      if (insAmtNum > 0 && totalAlloc > insAmtNum + 0.01) {
        showNotice(`Total allocated insured amount (${totalAlloc.toLocaleString()}) exceeds policy Sum Insured (${insAmtNum.toLocaleString()}).`);
        setWizardSubmitting(false);
        return;
      }

      const coverage = wizardPolicy.coverageType || getStandardCoverageForCollateral(selectedCol.type, selectedCol.category) || 'Fire and Lightning insurance';
      const policyData: Partial<InsurancePolicy> = {
        ...wizardPolicy,
        id: editingDraftPolicyId || wizardPolicy.id || undefined,
        coverageType: coverage,
        collateralId: selectedCol.id,
        collateralAllocations: allocationsPayload,
        customerId: selectedCol.customerId,
        status: 'Pending Approval',
        requiresEsgReview,
        draftPayloadJson: undefined,
      };

      const docsToSave = buildPolicyWizardDocsPayload();

      await onCreatePolicyDraft(policyData, docsToSave, false);
      setWizardPolicy((prev) => ({ ...prev, status: 'Pending Approval' }));
      showNotice(`Insurance policy ${policyData.policyNumber} submitted for Checker approval with ${docsToSave.length} DMS documents attached.`);
      closeWizardModal();
    } catch (err: any) {
      showNotice(`Insurance Policy Submission Blocked: ${err?.message || 'Unable to submit policy due to a validation or authorization rule. Review the policy fields and retry.'}`);
    } finally {
      setWizardSubmitting(false);
    }
  };

  const policyColumns: ColumnDef<InsurancePolicy>[] = [
    {
      header: 'Policy Number',
      accessorKey: 'policyNumber',
      cell: (p) => (
        <div className="font-semibold text-[#00205B] flex items-center gap-2">
          <FileCheck className="w-4 h-4 text-[#00205B]" />
          <span>{p.policyNumber}</span>
        </div>
      ),
    },
    {
      header: 'Customer Name',
      accessorKey: 'customerName',
      getValue: (p) => {
        const info = resolvePolicyCustomer(p);
        return info.cif ? `${info.name || ''} (${info.cif})`.trim() : (info.name || '');
      },
      cell: (p) => {
        const info = resolvePolicyCustomer(p);
        return (
          <div>
            <div className="font-semibold text-[#101828]">{info.name || '—'}</div>
            <div className="text-[11px] font-mono text-[#5B6472]">
              {info.cif ? `CIF: ${info.cif}` : '—'}
            </div>
          </div>
        );
      },
    },
    {
      header: 'Insurer Name',
      accessorKey: 'insurerName',
      cell: (p) => <div className="font-semibold text-[#101828]">{p.insurerName}</div>,
    },
    {
      header: 'Coverage Type',
      accessorKey: 'coverageType',
      cell: (p) => <div className="text-[#5B6472] text-xs">{p.coverageType}</div>,
    },
    {
      header: 'Insured Amount',
      accessorKey: 'insuredAmount',
      align: 'right',
      getValue: (p) => Number(p.insuredAmount || 0),
      cell: (p) => (
        <div className="tabular-nums font-bold text-emerald-700">
          {defaultCurrency} {formatEtbNumber(p.insuredAmount)}
        </div>
      ),
    },
    {
      header: 'Annual Premium',
      accessorKey: 'premium',
      align: 'right',
      getValue: (p) => Number(p.premium || 0),
      cell: (p) => (
        <div className="tabular-nums font-semibold text-[#101828]">
          {defaultCurrency} {formatEtbNumber(p.premium)}
        </div>
      ),
    },
    {
      header: 'Collateral Ref',
      accessorKey: 'collateralId',
      getValue: (p) => {
        const col = collaterals.find((c) => c.id === p.collateralId || c.code === p.collateralId);
        return col?.code || p.collateralId || '';
      },
      cell: (p) => {
        const col = collaterals.find((c) => c.id === p.collateralId || c.code === p.collateralId);
        const colTarget = col ? col.id : p.collateralId;
        return (
          <div>
            {colTarget ? (
              <button
                onClick={(e) => {
                  e.stopPropagation();
                  if (onNavigate) {
                    onNavigate('collateral', { collateralId: colTarget, id: colTarget });
                  }
                }}
                className="font-semibold text-blue-700 hover:text-blue-900 underline text-left flex items-center gap-1 cursor-pointer"
                title="Click to view collateral asset"
              >
                <span>{col?.code || p.collateralId}</span>
                <ArrowUpRight className="w-3 h-3 opacity-60" />
              </button>
            ) : (
              <div className="font-semibold text-[#00205B]">—</div>
            )}
            <div className="text-[11px] text-[#5B6472] flex items-center gap-1.5 flex-wrap">
              <span>{col ? (col.type && col.category && col.type !== col.category ? `${col.type} — ${col.category}` : (col.type || col.category || 'Collateral')) : 'Collateral'}</span>
              {p.collateralAllocations && p.collateralAllocations.length > 1 && (
                <span className="px-1.5 py-0.5 rounded bg-blue-50 text-blue-700 border border-blue-200 font-semibold text-[10px]">
                  +{p.collateralAllocations.length - 1} more ({p.collateralAllocations.length} assets)
                </span>
              )}
            </div>
          </div>
        );
      },
    },
    {
      header: 'Expiry Date',
      accessorKey: 'expiryDate',
      getValue: (p) => p.expiryDate || '',
      cell: (p) => {
        const exp = new Date(p.expiryDate);
        const daysLeft = Math.ceil((exp.getTime() - today.getTime()) / (1000 * 3600 * 24));
        const isExpired = daysLeft <= 0;
        const isExpiring = daysLeft > 0 && daysLeft <= 30;

        return (
          <div>
            <div className={`font-semibold ${isExpired ? 'text-red-600' : isExpiring ? 'text-amber-600' : 'text-[#101828]'}`}>
              {p.expiryDate}
            </div>
            <div className="text-[10px] text-[#5B6472]">
              {isExpired ? `${Math.abs(daysLeft)} days overdue` : `${daysLeft} days remaining`}
            </div>
            {(p.lastReminderDate || p.nextNotificationAt) && (
              <div className="text-[10px] text-[#5B6472] font-mono">
                {p.lastReminderDate ? `Last: ${p.lastReminderDate.substring(0, 10)}` : ''}
                {p.nextNotificationAt ? ` | Next: ${p.nextNotificationAt.replace('T', ' ').substring(0, 16)}` : ''}
              </div>
            )}
          </div>
        );
      },
    },
    {
      header: 'Status',
      accessorKey: 'status',
      cell: (p) => (
        <div className="space-y-1">
          <StatusChip
            label={p.status}
            variant={
              p.status === 'Active'
                ? 'success'
                : p.status === 'Pending Approval' || p.status === 'Pending Renewal' || p.status === 'Pending Exception Approval' || p.status === 'Expiring'
                  ? 'warning'
                  : p.status === 'Draft' || p.status === 'Returned' || p.status === 'Renewed' || p.status === 'Replaced'
                    ? 'neutral'
                    : 'danger'
            }
          />
          {p.renewalCaseStatus && p.renewalCaseStatus !== 'NONE' && p.renewalCaseStatus !== 'ACTIVE' && (
            <div className="text-[10px] font-semibold text-[#00205B]">
              Case: {p.renewalCaseStatus.replace(/_/g, ' ')}
            </div>
          )}
        </div>
      ),
    },
    {
      header: 'Auth Stat',
      accessorKey: 'authStat',
      getValue: (p) => (p.authStat === 'A' ? 'Authorized (A)' : p.authStat === 'R' ? 'Rejected (R)' : 'Pending Auth (U)'),
      cell: (p) => (
        <StatusChip
          label={p.authStat === 'A' ? 'Authorized (A)' : p.authStat === 'R' ? 'Rejected (R)' : 'Pending Auth (U)'}
          variant={p.authStat === 'A' ? 'success' : p.authStat === 'R' ? 'danger' : 'warning'}
        />
      ),
    },
    {
      header: 'Actions',
      exportable: false,
      cell: (p) => {
        const stLower = (p.status || '').trim().toLowerCase();
        const canAmendRow = isMaker && ['active', 'expiring', 'expiring soon', 'approved', 'underinsured'].includes(stLower);
        const canRenewRow = isMaker && ['active', 'expiring', 'expiring soon', 'expired', 'lapsed', 'overdue', 'pending renewal', 'underinsured', 'approved'].includes(stLower);
        const canSubmitRow = isMaker && (p.status === 'Draft' || p.status === 'Returned');
        return (
          <div className="flex items-center gap-1.5 flex-wrap">
            <button
              onClick={(e) => {
                e.stopPropagation();
                setSelectedPolicy(p);
                loadPolicyHistory(p.id);
                loadDetailCompliance(p);
                setShowDetailModal(true);
              }}
              className="btn-secondary py-1 px-2.5 text-xs flex items-center gap-1"
            >
              <Eye className="w-3.5 h-3.5" />
              Policy 360
            </button>
            {canSubmitRow && (
              <button
                onClick={async (e) => {
                  e.stopPropagation();
                  try {
                    await onSubmitPolicy(p.id);
                    showNotice(`Policy ${p.policyNumber} submitted for Checker authorization.`);
                  } catch (err: any) {
                    showNotice(`Submit failed: ${err?.message || err}`);
                  }
                }}
                className="py-1 px-2 text-xs font-semibold bg-emerald-50 hover:bg-emerald-100 text-emerald-800 border border-emerald-200 rounded flex items-center gap-1 cursor-pointer"
                title="Submit policy for approval"
              >
                <Send className="w-3 h-3" />
                Submit
              </button>
            )}
            {canAmendRow && (
              <button
                onClick={(e) => {
                  e.stopPropagation();
                  openAmendModal(p);
                }}
                className="py-1 px-2 text-xs font-semibold bg-[#EFF5FB] hover:bg-[#DCE9F5] text-[#00205B] border border-[#B9D3EB] rounded flex items-center gap-1 cursor-pointer"
                title="Amend insurance policy terms"
              >
                <Edit className="w-3 h-3" />
                Amend
              </button>
            )}
            {canRenewRow && (
              <button
                onClick={(e) => {
                  e.stopPropagation();
                  openRenewModal(p);
                }}
                className="py-1 px-2 text-xs font-semibold bg-emerald-50 hover:bg-emerald-100 text-emerald-800 border border-emerald-200 rounded flex items-center gap-1 cursor-pointer"
                title="Renew insurance policy"
              >
                <RotateCw className="w-3 h-3" />
                Renew
              </button>
            )}
            {(p.status === 'Draft' || p.status === 'Rejected') && !isReadOnlyUser(currentUser) && (
              <button
                onClick={async (e) => {
                  e.stopPropagation();
                  const isDraft = p.status === 'Draft';
                  if (!(await confirmAction(`Delete ${isDraft ? 'draft' : 'rejected'} policy "${p.policyNumber}"? Audit history will remain preserved.`))) return;
                  try {
                    if (isDraft) {
                      await cimsApi.deletePolicyDraft(p.id);
                    } else {
                      await cimsApi.deleteRejectedPolicy(p.id);
                    }
                    if (onReload) await onReload();
                  } catch (err: any) {
                    showNotice(err?.message || 'Unable to delete policy.');
                  }
                }}
                className="py-1 px-2 text-xs flex items-center gap-1 bg-red-50 hover:bg-red-100 text-red-700 border border-red-200 rounded font-semibold"
                title={`Delete ${p.status === 'Draft' ? 'draft' : 'rejected'} policy`}
              >
                <Trash2 className="w-3.5 h-3.5" />
              </button>
            )}
          </div>
        );
      },
    },
  ];

  const policyEndorsements = selectedPolicy ? endorsements.filter((e) => e.policyId === selectedPolicy.id) : [];
  const policyDocs = useMemo(() => {
    if (!selectedPolicy) return [];
    const byId = new Map<string, OwnershipDocument>();
    const allocatedCollateralIds = new Set<string>(
      [
        selectedPolicy.collateralId,
        ...(selectedPolicy.collateralAllocations || []).map((a) => a.collateralId),
      ].filter((id): id is string => Boolean(id))
    );
    (selectedPolicy.documents || []).forEach((d) => {
      if (d?.id) byId.set(d.id, d);
    });
    (policyHistoryData?.preservedDocuments || []).forEach((d: OwnershipDocument) => {
      if (d?.id) byId.set(d.id, d);
    });
    documents
      .filter(
        (d) =>
          d.entityId === selectedPolicy.id ||
          d.entityId === selectedPolicy.policyNumber ||
          (d.collateralId && allocatedCollateralIds.has(d.collateralId))
      )
      .forEach((d) => {
        if (d?.id) {
          const prev = byId.get(d.id);
          byId.set(d.id, prev ? { ...d, ...prev, fileName: prev.fileName || d.fileName, uploadDate: prev.uploadDate || d.uploadDate } : d);
        }
      });
    return Array.from(byId.values());
  }, [selectedPolicy, documents, policyHistoryData?.preservedDocuments]);

  return (
    <div className="p-6 space-y-6">
      <DataGrid
        title="Insurance Policies Master"
        subtitle="Collateral-Pledged Insurance Coverage Lifecycle, Adequacy Guarantees, Renewals, and Endorsements"
        data={nonDraftPolicies}
        columns={policyColumns}
        keyExtractor={(p) => p.id}
        exportConfig={{
          fileNamePrefix: 'dashen_cbaims_insurance_policies',
          sheetName: 'Insurance Policies',
          subtitle: `Currency: ${defaultCurrency}`,
        }}
        onRowClick={(p) => {
          setSelectedPolicy(p);
          loadPolicyHistory(p.id);
          loadDetailCompliance(p);
          setShowDetailModal(true);
        }}
        actions={
          isMaker ? (
            <button
              onClick={handleStartWizard}
              className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1.5"
            >
              <Plus className="w-3.5 h-3.5" />
              Register New Policy
            </button>
          ) : undefined
        }
      />

      {/* Policy 360 Detail Modal */}
      {showDetailModal && selectedPolicy && (
        <div
          className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4"
          onClick={(e) => {
            if (e.target === e.currentTarget) setShowDetailModal(false);
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-label={`Policy 360: ${selectedPolicy.policyNumber}`}
            className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-6xl w-full max-h-[92vh] flex flex-col overflow-hidden text-xs"
          >
            {/* Modal Header */}
            <div className="p-4 sm:p-5 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex flex-wrap justify-between items-start gap-3 shrink-0 min-w-0">
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2.5">
                  <h2 className="text-lg font-bold break-words">
                    {selectedPolicy.policyNumber} — {selectedPolicy.insurerName}
                  </h2>
                  <StatusChip
                    label={selectedPolicy.status}
                    variant={
                      selectedPolicy.status === 'Active'
                        ? 'success'
                        : selectedPolicy.status === 'Pending Approval' || selectedPolicy.status === 'Pending Renewal'
                          ? 'warning'
                          : 'danger'
                    }
                  />
                  <StatusChip
                    label={selectedPolicy.authStat === 'A' ? 'Authorized' : selectedPolicy.authStat === 'R' ? 'Rejected' : 'Pending Authorization'}
                    variant={selectedPolicy.authStat === 'A' ? 'success' : selectedPolicy.authStat === 'R' ? 'danger' : 'warning'}
                  />
                </div>
                <div className="text-xs text-blue-200 mt-1 flex flex-wrap gap-x-4 gap-y-1">
                  <span>Coverage: {selectedPolicy.coverageType}</span>
                  <span>
                    Effective: {selectedPolicy.effectiveDate} to {selectedPolicy.expiryDate}
                  </span>
                  {selectedPolicy.collateralId && (
                    <span className="flex items-center gap-1">
                      Collateral:{' '}
                      <button
                        onClick={() => {
                          if (onNavigate) {
                            setShowDetailModal(false);
                            onNavigate('collateral', { collateralId: selectedPolicy.collateralId, id: selectedPolicy.collateralId });
                          }
                        }}
                        className="underline hover:text-white font-mono font-bold bg-blue-900/60 px-1.5 py-0.5 rounded cursor-pointer inline-flex items-center gap-0.5"
                        title="Click to view collateral"
                      >
                        {selectedPolicy.collateralId}
                        <ArrowUpRight className="w-3 h-3 opacity-70" />
                      </button>
                    </span>
                  )}
                </div>
              </div>

              {/* Action Buttons */}
              <div className="flex flex-wrap items-center gap-2">
                {isMaker && (
                  <>
                    {(selectedPolicy.status === 'Draft' || selectedPolicy.status === 'Returned') && (
                      <button
                        onClick={async () => {
                          try {
                            await onSubmitPolicy(selectedPolicy.id);
                            showNotice(`Policy ${selectedPolicy.policyNumber} submitted for Checker authorization.`);
                            setShowDetailModal(false);
                          } catch (e: any) {
                            showNotice(`Submit failed: ${e?.message || e}`);
                          }
                        }}
                        className="btn-primary py-1 px-2.5 text-xs bg-emerald-700 hover:bg-emerald-800 flex items-center gap-1"
                      >
                        <Send className="w-3.5 h-3.5" />
                        Submit for Approval
                      </button>
                    )}

                    {['active', 'expiring', 'expiring soon', 'expired', 'lapsed', 'overdue', 'pending renewal', 'underinsured', 'approved', 'cancelled'].includes((selectedPolicy.status || '').trim().toLowerCase()) && (
                      <>
                        {['active', 'expiring', 'expiring soon', 'approved', 'underinsured'].includes((selectedPolicy.status || '').trim().toLowerCase()) && (
                          <>
                            <button
                              onClick={() => openAmendModal(selectedPolicy)}
                              className="py-1 px-2.5 text-xs text-white font-semibold bg-white/10 hover:bg-white/20 border border-white/30 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                            >
                              <Edit className="w-3.5 h-3.5" />
                              Amend
                            </button>
                            <button
                              onClick={() => openAllocationsModal(selectedPolicy)}
                              className="py-1 px-2.5 text-xs text-cyan-100 hover:text-white font-semibold bg-cyan-500/20 hover:bg-cyan-500/30 border border-cyan-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                            >
                              <Plus className="w-3.5 h-3.5" />
                              Manage Collaterals
                            </button>
                          </>
                        )}
                        {['active', 'expiring', 'expiring soon', 'expired', 'lapsed', 'overdue', 'pending renewal', 'underinsured', 'approved'].includes((selectedPolicy.status || '').trim().toLowerCase()) && (
                          <>
                            <button
                              onClick={() => openRenewModal(selectedPolicy)}
                              className="py-1 px-2.5 text-xs text-emerald-200 hover:text-white font-semibold bg-emerald-500/20 hover:bg-emerald-500/30 border border-emerald-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                            >
                              <RotateCw className="w-3.5 h-3.5" />
                              Renew
                            </button>
                            {['active', 'expiring', 'expiring soon', 'expired', 'lapsed', 'overdue', 'pending renewal', 'underinsured'].includes((selectedPolicy.status || '').trim().toLowerCase()) && selectedPolicy.renewalCaseStatus !== 'RESOLVED' && selectedPolicy.renewalCaseStatus !== 'RESOLUTION_PENDING' && (
                              <button
                                onClick={() => openResolveCaseModal(selectedPolicy)}
                                className="py-1 px-2.5 text-xs text-teal-100 hover:text-white font-semibold bg-teal-500/20 hover:bg-teal-500/30 border border-teal-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                              >
                                <CheckCircle className="w-3.5 h-3.5" />
                                Resolve Case
                              </button>
                            )}
                            <button
                              onClick={() => openEndorseModal(selectedPolicy)}
                              className="py-1 px-2.5 text-xs text-amber-200 hover:text-white font-semibold bg-amber-500/20 hover:bg-amber-500/30 border border-amber-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                            >
                              <FilePlus className="w-3.5 h-3.5" />
                              Endorse
                            </button>
                            <button
                              onClick={() => openReplaceModal(selectedPolicy)}
                              className="py-1 px-2.5 text-xs text-blue-200 hover:text-white font-semibold bg-blue-500/20 hover:bg-blue-500/30 border border-blue-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                            >
                              <RefreshCw className="w-3.5 h-3.5" />
                              Replace
                            </button>
                            <button
                              onClick={() => openCancelModal(selectedPolicy)}
                              disabled={['ENDORSEMENT_PENDING', 'CANCELLATION_PENDING', 'AMENDMENT_PENDING', 'CLOSURE_PENDING'].includes(selectedPolicy.renewalCaseStatus || '')}
                              title={['ENDORSEMENT_PENDING', 'CANCELLATION_PENDING', 'AMENDMENT_PENDING', 'CLOSURE_PENDING'].includes(selectedPolicy.renewalCaseStatus || '') ? `A pending workflow action (${selectedPolicy.renewalCaseStatus}) must complete before cancellation.` : 'Cancel insurance policy'}
                              className="py-1 px-2.5 text-xs text-rose-200 hover:text-white font-semibold bg-rose-500/20 hover:bg-rose-500/30 border border-rose-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                            >
                              <Ban className="w-3.5 h-3.5" />
                              Cancel
                            </button>
                          </>
                        )}
                        {['active', 'expiring', 'expiring soon', 'expired', 'lapsed', 'overdue', 'pending renewal', 'underinsured', 'approved', 'cancelled'].includes((selectedPolicy.status || '').trim().toLowerCase()) && (
                          <button
                            onClick={() => openCloseModal(selectedPolicy)}
                            className="py-1 px-2.5 text-xs text-slate-200 hover:text-white font-semibold bg-slate-500/20 hover:bg-slate-500/30 border border-slate-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                          >
                            <Archive className="w-3.5 h-3.5" />
                            Close
                          </button>
                        )}
                      </>
                    )}

                    {selectedPolicy.status === 'Closed' && (
                      <button
                        onClick={() => openReopenModal(selectedPolicy)}
                        className="py-1 px-2.5 text-xs text-emerald-200 hover:text-white font-semibold bg-emerald-500/20 hover:bg-emerald-500/30 border border-emerald-400/40 rounded flex items-center gap-1.5 transition-colors cursor-pointer"
                      >
                        <Play className="w-3.5 h-3.5" />
                        Reopen Policy
                      </button>
                    )}
                  </>
                )}
                <button
                  type="button"
                  onClick={() => setShowDetailModal(false)}
                  aria-label="Close Policy 360"
                  title="Close Policy 360"
                  className="text-slate-300 hover:text-white hover:bg-white/10 p-1.5 rounded-lg ml-1 transition-colors cursor-pointer"
                >
                  <X className="w-5 h-5" />
                </button>
              </div>
            </div>

            {/* Modal Tabs */}
            <div className="flex border-b border-slate-200 bg-slate-50 px-6 gap-2 pt-2 overflow-x-auto shrink-0 scrollbar-thin">
              <button
                onClick={() => setActiveDetailTab('financials')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeDetailTab === 'financials'
                  ? 'border-[#D48806] text-[#00205B] font-bold'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Policy Financials & Governance
              </button>
              <button
                onClick={() => setActiveDetailTab('endorsements')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeDetailTab === 'endorsements'
                  ? 'border-[#D48806] text-[#00205B] font-bold'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Endorsements ({policyEndorsements.length})
              </button>
              <button
                onClick={() => setActiveDetailTab('documents')}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors ${activeDetailTab === 'documents'
                  ? 'border-[#D48806] text-[#00205B] font-bold'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                Attached Documents ({policyDocs.length})
              </button>
              <button
                onClick={() => {
                  setActiveDetailTab('history');
                  if (selectedPolicy) loadPolicyHistory(selectedPolicy.id);
                }}
                className={`pb-2.5 px-3 font-semibold border-b-2 whitespace-nowrap transition-colors flex items-center gap-1.5 ${activeDetailTab === 'history'
                  ? 'border-[#D48806] text-[#00205B] font-bold'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
                  }`}
              >
                <History className="w-3.5 h-3.5" />
                Lifecycle & History
              </button>
            </div>

            {/* Modal Body */}
            <div className="p-6 overflow-y-auto flex-1 space-y-4 min-w-0 max-w-full">
              {activeDetailTab === 'financials' && (
                <div className="space-y-4">
                  {/* Live Compliance & Exposure Adequacy Evaluation Card */}
                  <div className="cims-card p-4 space-y-3 bg-[#EFF5FB]/70 border border-[#B9D3EB]">
                    <div className="flex justify-between items-center border-b border-[#B9D3EB]/60 pb-2">
                      <div className="flex items-center gap-2">
                        <ShieldCheck className="w-5 h-5 text-[#00205B]" />
                        <h4 className="font-bold text-[#00205B] text-xs uppercase tracking-wide">
                          Insurance Compliance &amp; Exposure Adequacy
                        </h4>
                      </div>
                      <StatusChip
                        label={
                          detailCompliance?.coverageStatus === 'ADEQUATELY_INSURED'
                            ? 'Adequately Insured'
                            : detailCompliance?.coverageStatus === 'UNDERINSURED'
                              ? 'Underinsured'
                              : detailCompliance?.coverageStatus === 'EXCESS_INSURANCE'
                                ? 'Excess Insurance'
                                : detailCompliance?.coverageStatus === 'NOT_REQUIRED'
                                  ? 'Insurance Not Required'
                                  : detailCompliance?.coverageStatus || 'Evaluating…'
                        }
                        variant={
                          detailCompliance?.coverageStatus === 'ADEQUATELY_INSURED' || detailCompliance?.coverageStatus === 'EXCESS_INSURANCE'
                            ? 'success'
                            : detailCompliance?.coverageStatus === 'UNDERINSURED'
                              ? 'danger'
                              : 'neutral'
                        }
                      />
                    </div>

                    <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-xs">
                      <div>
                        <span className="text-[#5B6472] block text-[10px] font-semibold">REQUIRED SUM INSURED</span>
                        <strong className="text-[#00205B] font-mono text-sm">
                          {defaultCurrency} {formatEtbNumber((detailCompliance?.requiredInsuranceAmount ?? 0))}
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472] block text-[10px] font-semibold">POLICY COVERAGE</span>
                        <strong className="text-emerald-700 font-mono text-sm">
                          {defaultCurrency} {formatEtbNumber((detailCompliance?.insuredAmount ?? selectedPolicy.insuredAmount ?? 0))}
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472] block text-[10px] font-semibold">COVERAGE ADEQUACY</span>
                        <strong
                          className={`text-sm ${(detailCompliance?.coveragePercentage ?? 0) + 1e-6 < 100
                            ? 'text-red-700 font-bold'
                            : 'text-emerald-700 font-bold'
                            }`}
                        >
                          {(detailCompliance?.coveragePercentage ?? 0).toFixed(1)}%
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472] block text-[10px] font-semibold">COVERAGE GAP / SHORTFALL</span>
                        <strong
                          className={`text-sm ${(detailCompliance?.coverageGap ?? 0) > 0 ? 'text-red-700 font-mono' : 'text-emerald-700'
                            }`}
                        >
                          {(detailCompliance?.coverageGap ?? 0) > 0
                            ? `ETB ${formatEtbNumber(detailCompliance?.coverageGap)}`
                            : 'None (Adequate)'}
                        </strong>
                      </div>
                    </div>

                    <div className="grid grid-cols-3 gap-2 pt-2 border-t border-[#B9D3EB]/50 text-[11px]">
                      <div className="flex items-center gap-1.5">
                        <CheckCircle
                          className={`w-3.5 h-3.5 ${detailCompliance?.approvedInsurerStatus === 'APPROVED' ? 'text-emerald-600' : 'text-amber-500'
                            }`}
                        />
                        <span>
                          Approved Insurer: <strong>{detailCompliance?.approvedInsurerStatus || 'Verified'}</strong>
                        </span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <CheckCircle
                          className={`w-3.5 h-3.5 ${detailCompliance?.policyValidityStatus === 'VALID' ? 'text-emerald-600' : 'text-amber-500'
                            }`}
                        />
                        <span>
                          Term Validity: <strong>{detailCompliance?.policyValidityStatus || 'Valid (365+ Days)'}</strong>
                        </span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <CheckCircle
                          className={`w-3.5 h-3.5 ${detailCompliance?.mandatoryDocumentStatus === 'SATISFIED' ? 'text-emerald-600' : 'text-amber-500'
                            }`}
                        />
                        <span>
                          Mandatory Documents: <strong>{detailCompliance?.mandatoryDocumentStatus || 'Verified'}</strong>
                        </span>
                      </div>
                    </div>
                  </div>

                  <div className="grid grid-cols-2 gap-4">
                    <div className="cims-card p-4 space-y-2">
                      <h4 className="font-bold text-[#101828] border-b border-[#E2E8F0] pb-1">Policy Financials</h4>
                      <div>
                        <span className="text-[#5B6472]">Insured Amount:</span>{' '}
                        <strong className="text-emerald-700 tabular-nums">
                          {defaultCurrency} {formatEtbNumber(selectedPolicy.insuredAmount)}
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472]">Annual Premium:</span>{' '}
                        <strong className="tabular-nums">
                          {defaultCurrency} {formatEtbNumber(selectedPolicy.premium)}
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472]">Pledged Collateral Asset:</span>{' '}
                        {selectedPolicy.collateralId ? (
                          <button
                            onClick={() => {
                              if (onNavigate) {
                                setShowDetailModal(false);
                                onNavigate('collateral', { collateralId: selectedPolicy.collateralId, id: selectedPolicy.collateralId });
                              }
                            }}
                            className="font-bold text-blue-700 hover:text-blue-900 underline ml-1 inline-flex items-center gap-1 cursor-pointer"
                            title="Click to view collateral asset"
                          >
                            {selectedPolicy.collateralId}
                            <ArrowUpRight className="w-3 h-3 opacity-70" />
                          </button>
                        ) : (
                          <strong>—</strong>
                        )}
                      </div>
                      {(() => {
                        const custInfo = resolvePolicyCustomer(selectedPolicy);
                        const cifTarget = custInfo.cif || selectedPolicy.customerId;
                        return (
                          <>
                            <div>
                              <span className="text-[#5B6472]">Customer Name:</span>{' '}
                              <strong className="text-[#101828]">{custInfo.name || '—'}</strong>
                            </div>
                            <div>
                              <span className="text-[#5B6472]">Customer CIF:</span>{' '}
                              {cifTarget ? (
                                <button
                                  onClick={() => {
                                    if (onNavigate) {
                                      setShowDetailModal(false);
                                      onNavigate('customers', { customerId: selectedPolicy.customerId || cifTarget, cif: cifTarget, id: selectedPolicy.customerId || cifTarget });
                                    }
                                  }}
                                  className="font-bold text-blue-700 hover:text-blue-900 underline ml-1 inline-flex items-center gap-1 cursor-pointer"
                                  title="Click to view Customer 360"
                                >
                                  {cifTarget}
                                  <ArrowUpRight className="w-3 h-3 opacity-70" />
                                </button>
                              ) : (
                                <strong>—</strong>
                              )}
                            </div>
                          </>
                        );
                      })()}
                    </div>
                    <div className="cims-card p-4 space-y-2">
                      <h4 className="font-bold text-[#101828] border-b border-[#E2E8F0] pb-1">Governance & Audit</h4>
                      <div>
                        <span className="text-[#5B6472]">Maker:</span>{' '}
                        <strong>
                          {selectedPolicy.makerId || 'System'} ({selectedPolicy.makerDtStamp?.substring(0, 10) || '—'})
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472]">Checker:</span>{' '}
                        <strong>
                          {selectedPolicy.checkerId || 'Pending'} ({selectedPolicy.checkerDtStamp?.substring(0, 10) || '—'})
                        </strong>
                      </div>
                      <div>
                        <span className="text-[#5B6472]">Authorization:</span>{' '}
                        <strong>{selectedPolicy.authStat === 'A' ? 'Authorized' : 'Pending Authorization'}</strong>
                      </div>
                      {selectedPolicy.cancellationReason && (
                        <div className="text-red-600">
                          <span className="text-[#5B6472]">Cancellation Reason:</span> <strong>{selectedPolicy.cancellationReason}</strong>
                          {selectedPolicy.cancelledBy ? ` (by ${selectedPolicy.cancelledBy})` : ''}
                        </div>
                      )}
                      {selectedPolicy.renewalCaseStatus && selectedPolicy.renewalCaseStatus !== 'NONE' && (
                        <div>
                          <span className="text-[#5B6472]">Renewal Case Status:</span>{' '}
                          <strong>{selectedPolicy.renewalCaseStatus}</strong>
                          {selectedPolicy.resolvedBy ? ` — Resolved by ${selectedPolicy.resolvedBy} (${selectedPolicy.resolvedAt?.substring(0, 10)})` : ''}
                        </div>
                      )}
                      {selectedPolicy.resolutionNotes && (
                        <div>
                          <span className="text-[#5B6472]">Resolution Notes:</span> <strong>{selectedPolicy.resolutionNotes}</strong>
                        </div>
                      )}
                      {(selectedPolicy.lastReminderDate || selectedPolicy.nextNotificationAt) && (
                        <div className="text-[11px] font-mono text-[#00205B]">
                          Last Notified: {selectedPolicy.lastReminderDate || '—'} | Next Scheduled: {selectedPolicy.nextNotificationAt ? selectedPolicy.nextNotificationAt.replace('T', ' ').substring(0, 16) : 'Stopped / None'}
                        </div>
                      )}
                    </div>
                  </div>

                  {/* Full Policy Registration Fields, Period & Linked Collaterals */}
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    <div className="cims-card p-4 space-y-1.5">
                      <h4 className="font-bold text-[#101828] border-b border-[#E2E8F0] pb-1">Complete Policy Registration Details</h4>
                      <div className="grid grid-cols-2 gap-x-3 gap-y-1 text-xs">
                        <div><span className="text-[#5B6472]">Policy ID:</span> <strong className="font-mono">{selectedPolicy.id}</strong></div>
                        <div><span className="text-[#5B6472]">Policy Number:</span> <strong className="font-mono">{selectedPolicy.policyNumber}</strong></div>
                        <div><span className="text-[#5B6472]">Insurer Name:</span> <strong>{selectedPolicy.insurerName}</strong></div>
                        <div><span className="text-[#5B6472]">Insurer ID:</span> <strong className="font-mono">{selectedPolicy.insurerId || '—'}</strong></div>
                        <div><span className="text-[#5B6472]">Coverage Type:</span> <strong>{selectedPolicy.coverageType}</strong></div>
                        <div><span className="text-[#5B6472]">Version / Mod No:</span> <strong>v{selectedPolicy.version || 1} (Mod {selectedPolicy.modNo ?? 1})</strong></div>
                        <div><span className="text-[#5B6472]">Start / Effective Date:</span> <strong>{selectedPolicy.effectiveDate || '—'}</strong></div>
                        <div><span className="text-[#5B6472]">Expiry Date:</span> <strong>{selectedPolicy.expiryDate || '—'}</strong></div>
                        <div><span className="text-[#5B6472]">Linked Facility / Loan:</span> <strong className="font-mono">{selectedPolicy.loanAccountId || '—'}</strong></div>
                        <div><span className="text-[#5B6472]">Endorsements:</span> <strong>{selectedPolicy.endorsementCount ?? 0}</strong></div>
                        <div><span className="text-[#5B6472]">Renewed From:</span> <strong className="font-mono">{selectedPolicy.renewedFromPolicyId || selectedPolicy.previousPolicyId || '—'}</strong></div>
                        <div><span className="text-[#5B6472]">Replaces / Replaced By:</span> <strong className="font-mono">{selectedPolicy.replacesPolicyId || selectedPolicy.replacedByPolicyId || '—'}</strong></div>
                        {selectedPolicy.amendmentReason && (
                          <div className="col-span-2"><span className="text-[#5B6472]">Amendment Reason:</span> <strong>{selectedPolicy.amendmentReason}</strong></div>
                        )}
                        {selectedPolicy.closureReason && (
                          <div className="col-span-2"><span className="text-[#5B6472]">Closure Reason:</span> <strong>{selectedPolicy.closureReason}</strong></div>
                        )}
                        {selectedPolicy.reopeningReason && (
                          <div className="col-span-2"><span className="text-[#5B6472]">Reopening Reason:</span> <strong>{selectedPolicy.reopeningReason}</strong></div>
                        )}
                      </div>
                    </div>

                    <div className="cims-card p-4 space-y-2">
                      <h4 className="font-bold text-[#101828] border-b border-[#E2E8F0] pb-1">
                        Linked Collateral Assets &amp; Insured Allocations
                      </h4>
                      {(() => {
                        const allocs =
                          selectedPolicy.collateralAllocations && selectedPolicy.collateralAllocations.length > 0
                            ? selectedPolicy.collateralAllocations
                            : selectedPolicy.collateralId
                              ? [{ collateralId: selectedPolicy.collateralId, allocatedInsuredAmount: selectedPolicy.insuredAmount, status: selectedPolicy.status }]
                              : [];
                        if (allocs.length === 0) {
                          return <div className="text-slate-500 text-xs italic">No collateral linked directly to this policy.</div>;
                        }
                        return (
                          <div className="space-y-1.5 max-h-40 overflow-y-auto">
                            {allocs.map((alloc: any, i: number) => {
                              const colObj = collaterals.find((c) => c.id === alloc.collateralId || c.code === alloc.collateralId);
                              return (
                                <div key={i} className="p-2 rounded border border-slate-200 bg-slate-50 flex items-center justify-between gap-2 text-xs">
                                  <div>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        if (onNavigate) {
                                          setShowDetailModal(false);
                                          onNavigate('collateral', { collateralId: alloc.collateralId, id: alloc.collateralId });
                                        }
                                      }}
                                      className="font-mono font-bold text-blue-700 hover:underline flex items-center gap-1"
                                    >
                                      <span>{colObj?.code || alloc.collateralCode || alloc.collateralId}</span>
                                      <ArrowUpRight className="w-3 h-3" />
                                    </button>
                                    <div className="text-[11px] text-slate-600">
                                      {colObj ? (colObj.type && colObj.category && colObj.type !== colObj.category ? `${colObj.type} — ${colObj.category}` : (colObj.type || colObj.category)) : (alloc.collateralType || 'Pledged Collateral')}
                                    </div>
                                  </div>
                                  <div className="text-right">
                                    <div className="font-bold text-emerald-700 tabular-nums">
                                      {defaultCurrency} {formatEtbNumber(alloc.allocatedInsuredAmount ?? selectedPolicy.insuredAmount)}
                                    </div>
                                    <div className="text-[10px] text-slate-500">{alloc.status || 'Active'}</div>
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        );
                      })()}
                    </div>
                  </div>
                </div>
              )}

              {activeDetailTab === 'endorsements' && (
                <div className="space-y-4">
                  <div className="flex justify-between items-center">
                    <h4 className="font-bold text-[#101828]">Policy Endorsements & Schedule Adjustments</h4>
                    {isMaker && ['active', 'expiring', 'expired', 'lapsed', 'pending renewal', 'approved'].includes((selectedPolicy.status || '').trim().toLowerCase()) && (
                      <button
                        onClick={() => openEndorseModal(selectedPolicy)}
                        className="btn-primary py-1 px-2.5 text-xs flex items-center gap-1"
                      >
                        <Plus className="w-3.5 h-3.5" />
                        Issue Endorsement
                      </button>
                    )}
                  </div>
                  <div className="cims-card overflow-x-auto w-full max-w-full">
                    <table className="w-full text-left text-xs min-w-[600px]">
                      <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                        <tr>
                          <th className="p-2">Endorsement No.</th>
                          <th className="p-2">Description</th>
                          <th className="p-2">Effective Date</th>
                          <th className="p-2">Maker</th>
                          <th className="p-2">Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[#E2E8F0]">
                        {policyEndorsements.length === 0 ? (
                          <tr>
                            <td colSpan={5} className="p-3 text-center text-[#5B6472]">
                              No endorsements issued for this policy.
                            </td>
                          </tr>
                        ) : (
                          policyEndorsements.map((e: any) => {
                            const endStatus = e.authStat === 'A' || e.recordStat === 'O'
                              ? 'Approved'
                              : e.authStat === 'R' || e.recordStat === 'R'
                                ? 'Rejected'
                                : e.recordStat === 'Returned'
                                  ? 'Returned'
                                  : 'Pending Approval';
                            return (
                              <tr key={e.id} className="hover:bg-[#EFF5FB]">
                                <td className="p-2 font-semibold text-[#00205B]">{e.endorsementNo}</td>
                                <td className="p-2">{e.description}</td>
                                <td className="p-2">{e.effectiveDate}</td>
                                <td className="p-2">{e.makerId}</td>
                                <td className="p-2">
                                  <StatusChip
                                    label={endStatus}
                                    variant={endStatus === 'Approved' ? 'success' : endStatus === 'Rejected' ? 'danger' : 'warning'}
                                    size="sm"
                                  />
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

              {activeDetailTab === 'documents' && (
                <div className="space-y-4">
                  <div className="flex justify-between items-center">
                    <h4 className="font-bold text-[#101828]">Policy Schedules & Premium Receipts (DMS)</h4>
                    {isMaker && (
                      <button
                        onClick={() => setShowUploadDocModal(true)}
                        className="btn-primary py-1 px-2.5 text-xs flex items-center gap-1"
                      >
                        <Upload className="w-3.5 h-3.5" />
                        + Upload Policy Document
                      </button>
                    )}
                  </div>
                  <div className="cims-card overflow-x-auto w-full max-w-full">
                    <table className="w-full text-left text-xs min-w-[600px]">
                      <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                        <tr>
                          <th className="p-2.5">Document Title</th>
                          <th className="p-2.5">Type</th>
                          <th className="p-2.5">Version</th>
                          <th className="p-2.5">Verification Status</th>
                          <th className="p-2.5">Upload Date</th>
                          <th className="p-2.5">Expiry Date</th>
                          <th className="p-2.5">Status</th>
                          <th className="p-2.5 text-right">Actions</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[#E2E8F0]">
                        {policyDocs.length === 0 ? (
                          <tr>
                            <td colSpan={8} className="p-4 text-center text-[#5B6472]">
                              No documents uploaded for this policy.
                            </td>
                          </tr>
                        ) : (
                          policyDocs.map((d) => (
                            <tr key={d.id} className="hover:bg-[#EFF5FB]">
                              <td className="p-2.5">
                                <div className="font-semibold text-[#00205B] flex items-center gap-1.5">
                                  <FileText className="w-3.5 h-3.5 text-[#2C6295]" />
                                  <span>{d.name}</span>
                                </div>
                                {d.fileName && (
                                  <div className="text-[10px] text-slate-500 font-mono pl-5">{d.fileName}</div>
                                )}
                              </td>
                              <td className="p-2.5">{d.type}</td>
                              <td className="p-2.5">v{d.version || 1}</td>
                              <td className="p-2.5">
                                <StatusChip label={d.verificationStatus || 'Pending Verification'} variant="neutral" />
                              </td>
                              <td className="p-2.5">{(d.uploadDate || d.uploadedAt)?.substring(0, 10) || '—'}</td>
                              <td className="p-2.5">{d.expiryDate?.substring(0, 10) || 'N/A'}</td>
                              <td className="p-2.5">
                                <StatusChip label={d.status || 'Active'} />
                              </td>
                              <td className="p-2.5 text-right">
                                <div className="inline-flex items-center gap-1.5">
                                  <button
                                    onClick={() => {
                                      setDocPreviewTarget(d);
                                      setShowDocPreviewModal(true);
                                    }}
                                    className="btn-ghost py-0.5 px-2 text-[11px] text-[#00205B] hover:text-[#00205B] border border-[#B9D3EB] hover:bg-[#EFF5FB] rounded inline-flex items-center gap-1 font-semibold"
                                    title="Preview Document File"
                                  >
                                    <Eye className="w-3 h-3" /> Preview
                                  </button>
                                  <a
                                    href={`/api/documents/${encodeURIComponent(d.id)}/download?userId=${encodeURIComponent(currentUser?.username || 'USER')}`}
                                    download={d.fileName || `${d.name}.pdf`}
                                    className="btn-ghost py-0.5 px-2 text-[11px] text-emerald-700 hover:text-emerald-900 border border-emerald-200 hover:bg-emerald-50 rounded inline-flex items-center gap-1 font-semibold"
                                    title="Download Document File"
                                  >
                                    <Download className="w-3 h-3" /> Download
                                  </a>
                                </div>
                              </td>
                            </tr>
                          ))
                        )}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}

              {activeDetailTab === 'history' && (
                <div className="space-y-4">
                  {/* Predecessor / Successor Policy Chaining Links */}
                  {(policyHistoryData?.renewedFrom || policyHistoryData?.replaces || (policyHistoryData?.renewedInto && policyHistoryData.renewedInto.length > 0) || (policyHistoryData?.replacedBy && policyHistoryData.replacedBy.length > 0)) && (
                    <div className="p-3 bg-[#EFF5FB] border border-[#B9D3EB] rounded-lg space-y-2">
                      <div className="font-bold text-[#00205B] flex items-center gap-1.5 text-xs">
                        <GitCommit className="w-4 h-4 text-[#00205B]" />
                        Policy Chaining & Chained Lineage
                      </div>
                      <div className="grid grid-cols-2 gap-3 text-[11px]">
                        {(policyHistoryData?.previousPolicy || policyHistoryData?.renewedFrom) && (
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">PREDECESSOR (PREVIOUS POLICY)</span>
                            <span className="font-bold text-[#00205B]">{(policyHistoryData.renewedFrom || policyHistoryData.previousPolicy).policyNumber}</span>
                            <span className="text-[#5B6472] ml-1">({(policyHistoryData.renewedFrom || policyHistoryData.previousPolicy).status})</span>
                            <div className="text-[10px] text-[#5B6472]">
                              Expiry: {(policyHistoryData.renewedFrom || policyHistoryData.previousPolicy).expiryDate} &bull; Amount: {defaultCurrency} {formatEtbNumber((policyHistoryData.renewedFrom || policyHistoryData.previousPolicy).insuredAmount || 0)}
                            </div>
                          </div>
                        )}
                        {policyHistoryData?.replaces && (
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">PREDECESSOR (REPLACES)</span>
                            <span className="font-bold text-[#00205B]">{policyHistoryData.replaces.policyNumber}</span>
                            <span className="text-[#5B6472] ml-1">({policyHistoryData.replaces.status})</span>
                          </div>
                        )}
                        {policyHistoryData?.renewedInto && policyHistoryData.renewedInto.length > 0 && (
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">SUCCESSOR (RENEWED INTO)</span>
                            {policyHistoryData.renewedInto.map((succ: any) => (
                              <div key={succ.id} className="font-bold text-emerald-800">
                                {succ.policyNumber} ({succ.status})
                              </div>
                            ))}
                          </div>
                        )}
                        {policyHistoryData?.replacedBy && policyHistoryData.replacedBy.length > 0 && (
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">SUCCESSOR (REPLACED BY)</span>
                            {policyHistoryData.replacedBy.map((succ: any) => (
                              <div key={succ.id} className="font-bold text-blue-800">
                                {succ.policyNumber} ({succ.status})
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                      {policyHistoryData?.preservedDocuments && policyHistoryData.preservedDocuments.length > 0 && (
                        <div className="mt-2 pt-2 border-t border-[#DCE9F5]">
                          <span className="text-[10px] font-bold text-[#00205B] uppercase block mb-1">Preserved Documents Across Linked Policy Chain ({policyHistoryData.preservedDocuments.length})</span>
                          <div className="flex flex-wrap gap-1.5">
                            {policyHistoryData.preservedDocuments.map((doc: any) => (
                              <button
                                key={doc.id}
                                type="button"
                                onClick={() => { setDocPreviewTarget(doc); setShowDocPreviewModal(true); }}
                                className="px-2 py-0.5 rounded bg-white border border-[#B9D3EB] text-[10px] font-semibold text-[#00205B] hover:bg-[#DCE9F5]"
                              >
                                {doc.name} ({doc.type})
                              </button>
                            ))}
                          </div>
                        </div>
                      )}
                    </div>
                  )}

                  {/* Lifecycle Metadata Header */}
                  <div className="grid grid-cols-4 gap-3">
                    <div className="cims-card p-3">
                      <div className="text-[10px] text-[#5B6472] font-semibold">CURRENT VERSION</div>
                      <div className="text-base font-bold text-[#00205B]">v{selectedPolicy.version || 1}</div>
                    </div>
                    <div className="cims-card p-3">
                      <div className="text-[10px] text-[#5B6472] font-semibold">ENDORSEMENTS COUNT</div>
                      <div className="text-base font-bold text-[#00205B]">{selectedPolicy.endorsementCount || 0}</div>
                    </div>
                    <div className="cims-card p-3">
                      <div className="text-[10px] text-[#5B6472] font-semibold">LIFECYCLE STATUS</div>
                      <div className="mt-1">
                        <StatusChip label={selectedPolicy.status} />
                      </div>
                    </div>
                    <div className="cims-card p-3">
                      <div className="text-[10px] text-[#5B6472] font-semibold">MAKER / CHECKER</div>
                      <div className="text-xs font-semibold text-[#101828] truncate">
                        {selectedPolicy.makerId || 'CRO_USER'} / {selectedPolicy.checkerId || 'Pending'}
                      </div>
                    </div>
                  </div>

                  {/* Chronological Timeline */}
                  <div className="cims-card p-4 space-y-3">
                    <div className="flex justify-between items-center border-b border-[#E2E8F0] pb-2">
                      <h4 className="font-bold text-[#101828] text-xs flex items-center gap-1.5">
                        <Clock className="w-4 h-4 text-[#00205B]" />
                        Chronological Lifecycle Event History
                      </h4>
                      <button
                        onClick={() => loadPolicyHistory(selectedPolicy.id)}
                        className="btn-ghost py-0.5 px-2 text-[11px] text-[#00205B] flex items-center gap-1"
                      >
                        <RotateCw className="w-3 h-3" /> Refresh
                      </button>
                    </div>

                    {loadingHistory ? (
                      <div className="p-6 text-center text-[#5B6472]">Loading lifecycle history…</div>
                    ) : !policyHistoryData?.historyTimeline || policyHistoryData.historyTimeline.length === 0 ? (
                      <div className="p-6 text-center text-[#5B6472]">
                        No historical lifecycle events recorded yet for this policy.
                      </div>
                    ) : (
                      <div className="relative pl-6 space-y-4 before:absolute before:left-2.5 before:top-2 before:bottom-2 before:w-0.5 before:bg-[#B9D3EB]">
                        {policyHistoryData.historyTimeline.map((item: any, idx: number) => {
                          const eventType = item.event || (item.reason ? 'AMENDMENT' : 'LIFECYCLE_EVENT');
                          const isReg = eventType.includes('REGISTRATION');
                          const isAmend = eventType.includes('AMENDMENT');
                          const isEndorse = eventType.includes('ENDORSEMENT');
                          const isRenew = eventType.includes('RENEW');
                          const isReplace = eventType.includes('REPLACE');
                          const isCancel = eventType.includes('CANCEL');
                          const isClose = eventType.includes('CLOSE');
                          const isReopen = eventType.includes('REOPEN');
                          const isReject = eventType.includes('REJECT');

                          const badgeColor = isReject
                            ? 'bg-red-100 text-red-800 border-red-300'
                            : isCancel
                              ? 'bg-red-50 text-red-700 border-red-200'
                              : isReg
                                ? 'bg-emerald-50 text-emerald-800 border-emerald-300'
                                : isAmend
                                  ? 'bg-amber-50 text-amber-800 border-amber-300'
                                  : isEndorse
                                    ? 'bg-purple-50 text-purple-800 border-purple-300'
                                    : isRenew
                                      ? 'bg-teal-50 text-teal-800 border-teal-300'
                                      : isReplace
                                        ? 'bg-blue-50 text-blue-800 border-blue-300'
                                        : isReopen
                                          ? 'bg-emerald-50 text-emerald-800 border-emerald-300'
                                          : 'bg-slate-100 text-slate-800 border-slate-300';

                          return (
                            <div key={idx} className="relative group">
                              <div className="absolute -left-[19px] top-1 w-3 h-3 rounded-full bg-[#2C6295] border-2 border-white shadow-xs" />
                              <div className="bg-[#EFF5FB]/50 border border-[#E2E8F0]/70 rounded-lg p-3 space-y-1.5 hover:bg-[#EFF5FB] transition-colors">
                                <div className="flex justify-between items-center flex-wrap gap-1">
                                  <span className={`px-2 py-0.5 rounded text-[10px] font-bold border ${badgeColor}`}>
                                    {eventType.replace(/_/g, ' ')}
                                  </span>
                                  <span className="text-[10px] text-[#5B6472] font-mono">
                                    {item.timestamp || item.amendedAt || '—'}
                                  </span>
                                </div>

                                <div className="text-xs text-[#101828]">
                                  {item.previousStatus && item.newStatus && (
                                    <div className="mt-1 flex items-center gap-1.5 text-[11px]">
                                      <span className="text-[#5B6472]">Status:</span>
                                      <span className="font-semibold text-slate-700 bg-slate-100 px-1.5 py-0.5 rounded text-[10px]">
                                        {item.previousStatus}
                                      </span>
                                      <span className="text-[#5B6472]">→</span>
                                      <span className="font-semibold text-emerald-800 bg-emerald-100 px-1.5 py-0.5 rounded text-[10px]">
                                        {item.newStatus}
                                      </span>
                                    </div>
                                  )}
                                  {item.reason && (
                                    <div className="mt-1">
                                      <span className="font-semibold text-[#5B6472]">Mandatory Reason:</span>{' '}
                                      <span className="font-medium text-[#00205B]">"{item.reason}"</span>
                                    </div>
                                  )}
                                  {item.comments && (
                                    <div className="mt-1">
                                      <span className="font-semibold text-[#5B6472]">Checker Comments:</span>{' '}
                                      <span className="font-medium text-[#00205B]">"{item.comments}"</span>
                                    </div>
                                  )}
                                  {item.version && (
                                    <div className="text-[11px] text-[#5B6472]">
                                      Version: <strong>v{item.version}</strong>
                                      {item.insuredAmount && (
                                        <span className="ml-2">
                                          Insured: <strong>{defaultCurrency} {formatEtbNumber(Number(item.insuredAmount))}</strong>
                                        </span>
                                      )}
                                      {item.premium && (
                                        <span className="ml-2">
                                          Premium: <strong>{defaultCurrency} {formatEtbNumber(Number(item.premium))}</strong>
                                        </span>
                                      )}
                                    </div>
                                  )}
                                  {item.endorsementNo && (
                                    <div className="text-[11px]">
                                      Endorsement: <strong>{item.endorsementNo}</strong> — {item.description}
                                    </div>
                                  )}
                                  {item.previousPolicyNumber && (
                                    <div className="text-[11px] text-[#173F63]">
                                      Linked Policy: <strong>{item.previousPolicyNumber}</strong>
                                    </div>
                                  )}
                                </div>

                                <div className="text-[10px] text-[#5B6472] pt-1 border-t border-[#E2E8F0]/40 flex gap-3">
                                  {item.makerId && <span>Initiated by: <strong>{item.makerId}</strong></span>}
                                  {item.checkerId && <span>Authorized by: <strong>{item.checkerId}</strong></span>}
                                </div>
                              </div>
                            </div>
                          );
                        })}
                      </div>
                    )}
                  </div>

                  {/* Workflow Approvals & Audit History */}
                  {((policyHistoryData?.workflowTasks && policyHistoryData.workflowTasks.length > 0) ||
                    (policyHistoryData?.auditLogs && policyHistoryData.auditLogs.length > 0)) && (
                      <div className="cims-card p-4 space-y-3">
                        <h4 className="font-bold text-[#101828] text-xs border-b border-[#E2E8F0] pb-2">
                          Workflow Approval Decisions &amp; System Audit Trail
                        </h4>
                        {policyHistoryData?.workflowTasks && policyHistoryData.workflowTasks.length > 0 && (
                          <div className="space-y-1.5">
                            <div className="text-[11px] font-semibold text-[#5B6472]">Workflow Tasks</div>
                            {policyHistoryData.workflowTasks.map((wt: any, idx: number) => (
                              <div key={wt.id || idx} className="p-2 rounded border border-slate-200 bg-slate-50 text-xs flex justify-between gap-2">
                                <div>
                                  <span className="font-bold text-[#00205B]">{wt.actionName || wt.processCode}</span>
                                  {' '}({wt.makerId || 'Maker'} → {wt.checkerId || wt.assignedToRole || 'Checker'})
                                  {(wt.checkerComments || wt.comments || wt.returnReason) && (
                                    <div className="text-[11px] text-slate-600 mt-0.5">
                                      Comments: {wt.checkerComments || wt.comments || wt.returnReason}
                                    </div>
                                  )}
                                </div>
                                <StatusChip label={wt.status || 'Pending'} />
                              </div>
                            ))}
                          </div>
                        )}
                        {policyHistoryData?.auditLogs && policyHistoryData.auditLogs.length > 0 && (
                          <div className="space-y-1">
                            <div className="text-[11px] font-semibold text-[#5B6472]">Audit Logs ({policyHistoryData.auditLogs.length})</div>
                            <div className="max-h-40 overflow-y-auto divide-y divide-slate-100 border border-slate-200 rounded">
                              {policyHistoryData.auditLogs.map((al: any, idx: number) => (
                                <div key={al.id || idx} className="p-2 text-[11px] flex justify-between gap-2">
                                  <span>
                                    <strong className="text-[#00205B]">{al.actionType || al.action}</strong>{' '}
                                    by <strong>{al.userId || al.username || 'System'}</strong>
                                    {al.comments ? ` — ${al.comments}` : ''}
                                  </span>
                                  <span className="font-mono text-slate-500 whitespace-nowrap">{(al.timestamp || '').replace('T', ' ').substring(0, 19)}</span>
                                </div>
                              ))}
                            </div>
                          </div>
                        )}
                      </div>
                    )}
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* =========================================================================
          Guided Insurance Policy Registration Wizard Modal (5 Steps)
          ========================================================================= */}
      {showWizardModal && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-3xl w-full max-h-[92vh] flex flex-col overflow-hidden text-xs">
            <div className="p-4 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Register Insurance Policy</h3>
                <p className="text-[11px] text-slate-300">
                  Step {wizardStep} of 3: Collateral-Centric Insurance &amp; Four-Eyes Governance
                </p>
              </div>
              <button onClick={closeWizardModal} className="text-slate-300 hover:text-white text-lg">
                ✕
              </button>
            </div>

            {/* Stepper Indicator */}
            <div className="grid grid-cols-3 bg-slate-50 border-b border-slate-200 text-center py-2 text-[10px] font-semibold divide-x divide-slate-200">
              <div className={wizardStep === 1 ? 'text-[#00205B] font-bold bg-white border-b-2 border-[#D48806] shadow-xs' : 'text-slate-500'}>
                1. Asset &amp; Borrower
              </div>
              <div className={wizardStep === 2 ? 'text-[#00205B] font-bold bg-white border-b-2 border-[#D48806] shadow-xs' : 'text-slate-500'}>
                2. Insurance Terms
              </div>
              <div className={wizardStep === 3 ? 'text-[#00205B] font-bold bg-white border-b-2 border-[#D48806] shadow-xs' : 'text-slate-500'}>
                3. Documents &amp; Submit
              </div>
            </div>

            {/* Step Body */}
            <div className="p-6 space-y-4 max-h-[68vh] overflow-y-auto">
              {/* STEP 1: CUSTOMER FROM COLLATERAL */}
              {wizardStep === 1 && (
                <div className="space-y-4">
                  <div>
                    <h4 className="font-bold text-[#101828] text-sm flex items-center gap-1.5">
                      <User className="w-4 h-4 text-[#00205B]" />
                      Step 1: Select Pledged Collateral Asset &amp; Derived Borrower
                    </h4>
                    <p className="text-[#5B6472] text-[11px]">
                      Select a pledged collateral asset. Borrower details are loaded automatically.
                    </p>
                  </div>

                  {/* Filter & Search Bar */}
                  <div className="space-y-2">
                    <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                      <div className="relative">
                        <Search className="w-4 h-4 text-[#5B6472] absolute left-3 top-2.5" />
                        <input
                          type="text"
                          placeholder="Search by Code, Collateral Type, Category, Location, or Borrower..."
                          value={collateralSearchQuery}
                          onChange={(e) => setCollateralSearchQuery(e.target.value)}
                          className="w-full pl-9 pr-8 py-2 border border-slate-200 rounded-lg text-xs bg-slate-50 focus:bg-white focus:border-[#D48806] focus:ring-1 focus:ring-[#D48806] outline-none transition-colors"
                        />
                        {collateralSearchQuery && (
                          <button
                            type="button"
                            onClick={() => setCollateralSearchQuery('')}
                            className="absolute right-2.5 top-2.5 text-gray-400 hover:text-gray-600 text-xs cursor-pointer"
                            title="Clear search"
                          >
                            ✕
                          </button>
                        )}
                      </div>
                      <div>
                        <select
                          value={wizardColTypeFilter}
                          onChange={(e) => setWizardColTypeFilter(e.target.value)}
                          className="w-full p-2 border border-slate-200 rounded-lg text-xs bg-slate-50 focus:bg-white focus:border-[#D48806] focus:ring-1 focus:ring-[#D48806] outline-none transition-colors font-medium text-[#00205B]"
                        >
                          <option value="">-- All Collateral Types --</option>
                          {getDynamicCollateralTypes(taxonomies).map((tp) => (
                            <option key={tp} value={tp}>
                              {tp}
                            </option>
                          ))}
                        </select>
                      </div>
                      <div>
                        <select
                          value={wizardCustomerId}
                          onChange={(e) => {
                            setWizardCustomerId(e.target.value);
                            setWizardColId('');
                            setWizardCollateralAllocations({});
                            setWizardExposure(null);
                          }}
                          className="w-full p-2 border border-slate-200 rounded-lg text-xs bg-slate-50 focus:bg-white focus:border-[#D48806] focus:ring-1 focus:ring-[#D48806] outline-none transition-colors"
                        >
                          <option value="">-- All Active Borrowers / Customers --</option>
                          {customers.map((cu) => (
                            <option key={cu.id} value={cu.id}>
                              {cu.cif} — {cu.name} ({cu.segment})
                            </option>
                          ))}
                        </select>
                      </div>
                    </div>

                    {/* Quick filter chips & count */}
                    <div className="flex items-center justify-between text-[11px] pt-0.5">
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => setUninsuredFilterOnly(false)}
                          className={`px-2.5 py-1 rounded font-medium transition-colors cursor-pointer ${!uninsuredFilterOnly ? 'bg-[#00205B] text-white font-bold shadow-2xs' : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                            }`}
                        >
                          All Eligible ({approvedEligibleCollaterals.length})
                        </button>
                        <button
                          type="button"
                          onClick={() => setUninsuredFilterOnly(true)}
                          className={`px-2.5 py-1 rounded font-medium transition-colors cursor-pointer ${uninsuredFilterOnly ? 'bg-amber-700 text-white font-bold shadow-2xs' : 'bg-amber-50 text-amber-900 border border-amber-200 hover:bg-amber-100'
                            }`}
                        >
                          Needs Insurance ({approvedEligibleCollaterals.filter(c => !c.insuranceStatus || c.insuranceStatus === 'Uninsured' || c.insuranceStatus === 'Expired').length})
                        </button>
                      </div>
                      <span className="text-[#5B6472]">
                        Showing <strong>{availableCollaterals.length}</strong> matching asset{availableCollaterals.length === 1 ? '' : 's'}
                      </span>
                    </div>
                  </div>

                  {/* Collateral Selection List */}
                  <div className="space-y-2">
                    <label className="block font-semibold text-[#101828]">
                      Select Pledged Collateral Asset(s) <span className="text-red-500">*</span>
                      <span className="ml-2 text-[10px] font-normal text-slate-500">
                        (Single-branch rule: you can cover multiple collaterals in the same branch with explicit allocated amounts)
                      </span>
                    </label>

                    {availableCollaterals.length > 0 ? (
                      <div className="space-y-2 max-h-[30vh] overflow-y-auto pr-1">
                        {(() => {
                          const selectedIds = Object.keys(wizardCollateralAllocations);
                          const primarySelected = selectedIds.length > 0
                            ? findCollateralById(selectedIds[0])
                            : (wizardColId ? findCollateralById(wizardColId) : undefined);
                          const lockedBranch = primarySelected?.branch?.trim().toLowerCase() || '';

                          return availableCollaterals.map((c) => {
                            const isSelected = Boolean(wizardCollateralAllocations[c.id] !== undefined || wizardColId === c.id || wizardColId === c.code);
                            const colBranchLower = (c.branch || '').trim().toLowerCase();
                            const isDifferentBranch = Boolean(lockedBranch && colBranchLower && colBranchLower !== lockedBranch && !isSelected);
                            const cust = customers.find(
                              (cu) => (cu.id && cu.id === c.customerId) || (cu.cif && cu.cif === c.customerId)
                            );
                            return (
                              <div
                                key={c.id}
                                onClick={() => {
                                  if (isDifferentBranch) return;
                                  setSelectedCollateralsCache((prev) => ({ ...prev, [c.id]: c }));
                                  setWizardCollateralAllocations((prev) => {
                                    const next = { ...prev };
                                    if (next[c.id] !== undefined) {
                                      delete next[c.id];
                                      const remKeys = Object.keys(next);
                                      if (remKeys.length > 0) {
                                        setWizardColId(remKeys[0]);
                                      } else {
                                        setWizardColId('');
                                      }
                                    } else {
                                      const baseColVal = (c.insurableValue && c.insurableValue > 0 ? c.insurableValue : c.valuationAmount) || 0;
                                      const defaultAmt = Object.keys(next).length === 0 ? (Number(wizardPolicy.insuredAmount) || baseColVal) : 0;
                                      next[c.id] = defaultAmt;
                                      if (!wizardColId || Object.keys(prev).length === 0) {
                                        setWizardColId(c.id);
                                        setWizardCustomerId(c.customerId || '');
                                        loadWizardExposure(c.id);
                                      }
                                    }
                                    return next;
                                  });
                                }}
                                className={`p-3 rounded-lg border transition-all ${isDifferentBranch
                                  ? 'bg-slate-100 border-slate-200 opacity-55 cursor-not-allowed'
                                  : isSelected
                                    ? 'bg-slate-50 border-[#00205B] border-l-4 border-l-[#D48806] shadow-sm ring-1 ring-[#00205B]/30 cursor-pointer'
                                    : 'bg-white border-slate-200 hover:bg-slate-50 cursor-pointer'
                                  }`}
                              >
                                <div className="flex justify-between items-center">
                                  <div className="flex items-center gap-2.5">
                                    <Building2 className={`w-4 h-4 ${isSelected ? 'text-[#00205B]' : 'text-slate-400'}`} />
                                    <div>
                                      <div className="font-bold text-[#101828] text-xs flex items-center gap-2 flex-wrap">
                                        <span>
                                          {c.code} — {c.type && c.category && c.type !== c.category ? `${c.type} (${c.category})` : (c.type || c.category)}
                                        </span>
                                        {(() => {
                                          const taxMatch = findMatchingTaxonomy(taxonomies, c.type, c.category);
                                          const mode = (taxMatch?.insurancePolicyMode || '').toUpperCase();
                                          const mand = isInsuranceMandatoryForCollateral(c);
                                          if (mode === 'BEST_PRACTICE') {
                                            return (
                                              <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold bg-amber-100 text-amber-800 border border-amber-200">
                                                Best Practice (Yes)
                                              </span>
                                            );
                                          }
                                          if (!mand) {
                                            return (
                                              <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold bg-slate-100 text-slate-600 border border-slate-200">
                                                Not Required (N/A)
                                              </span>
                                            );
                                          }
                                          return (
                                            <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold bg-blue-50 text-blue-800 border border-blue-200">
                                              Mandatory Insurance
                                            </span>
                                          );
                                        })()}
                                        {isSelected && (
                                          <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-emerald-100 text-emerald-800 flex items-center gap-1">
                                            <CheckCircle className="w-3 h-3 text-emerald-600" /> Selected
                                          </span>
                                        )}
                                        {isDifferentBranch && (
                                          <span className="px-2 py-0.5 rounded text-[10px] font-semibold bg-slate-200 text-slate-600">
                                            Different Branch
                                          </span>
                                        )}
                                      </div>
                                      <div className="text-[11px] text-[#5B6472] flex gap-3 mt-0.5">
                                        <span>Borrower: <strong className="text-[#00205B]">{cust?.name || c.customerId} ({cust?.cif || c.customerId})</strong></span>
                                        <span>Branch: <strong>{c.branch}</strong></span>
                                        <span>Status: <strong className={c.insuranceStatus === 'Insured' ? 'text-emerald-700' : 'text-amber-700'}>{c.insuranceStatus || 'Uninsured'}</strong></span>
                                      </div>
                                    </div>
                                  </div>
                                  <div className="text-right">
                                    <div className="text-[10px] text-[#5B6472]">Market Valuation</div>
                                    <div className="text-xs font-bold text-[#00205B]">
                                      ETB {formatEtbNumber(c.valuationAmount)}
                                    </div>
                                  </div>
                                </div>
                              </div>
                            );
                          });
                        })()}
                      </div>
                    ) : (
                      <div className="p-4 bg-amber-50 border border-amber-200 rounded text-amber-800 text-xs flex items-center gap-2">
                        <AlertTriangle className="w-4 h-4 text-amber-600 flex-shrink-0" />
                        <span>No eligible pledged collateral assets found. Please adjust search filters or ensure collateral assets are authorized.</span>
                      </div>
                    )}

                    {/* Explicit Per-Collateral Insured Amount Allocation Panel */}
                    {Object.keys(wizardCollateralAllocations).length > 0 && (
                      <div className="mt-3 p-3 bg-blue-50/60 border border-blue-200 rounded-lg space-y-2">
                        <div className="flex items-center justify-between">
                          <span className="text-[11px] font-bold text-[#00205B] uppercase tracking-wider">
                            Explicit Insured Amount Allocation ({Object.keys(wizardCollateralAllocations).length} {Object.keys(wizardCollateralAllocations).length === 1 ? 'Asset' : 'Assets'})
                          </span>
                          <span className="text-[11px] text-slate-600">
                            Total Allocated:{' '}
                            <strong className="text-[#00205B]">
                              ETB {formatEtbNumber(Object.values(wizardCollateralAllocations).reduce((s, v) => s + (Number(v) || 0), 0))}
                            </strong>
                            {Number(wizardPolicy.insuredAmount || 0) > 0 && (
                              <> / ETB {formatEtbNumber(Number(wizardPolicy.insuredAmount || 0))}</>
                            )}
                          </span>
                        </div>
                        <div className="space-y-1.5">
                          {Object.entries(wizardCollateralAllocations).map(([cid, amt]) => {
                            const cObj = findCollateralById(cid);
                            return (
                              <div key={cid} className="flex items-center justify-between gap-3 bg-white px-2.5 py-1.5 rounded border border-slate-200">
                                <div className="text-xs font-semibold text-slate-800 truncate">
                                  {cObj?.code || cid} <span className="text-slate-400 font-normal">({cObj?.branch || '—'})</span>
                                </div>
                                <div className="flex items-center gap-2 shrink-0">
                                  <span className="text-[10px] text-slate-500">Allocated (ETB):</span>
                                  <input
                                    type="number"
                                    min="0"
                                    step="0.01"
                                    value={amt || ''}
                                    onChange={(e) => {
                                      const val = Number(e.target.value) || 0;
                                      setWizardCollateralAllocations((prev) => ({ ...prev, [cid]: val }));
                                    }}
                                    className="w-36 px-2 py-1 text-right text-xs font-semibold border border-slate-300 rounded focus:outline-none focus:border-[#00205B]"
                                  />
                                </div>
                              </div>
                            );
                          })}
                        </div>
                      </div>
                    )}
                  </div>

                  {/* Derived Customer Card */}
                  {wizardCol && derivedCustomer && (
                    <div className="p-3.5 bg-[#EFF5FB] border border-[#B9D3EB] rounded-lg space-y-2">
                      <div className="flex justify-between items-center border-b border-[#B9D3EB]/60 pb-1.5">
                        <div className="font-bold text-[#00205B] text-xs flex items-center gap-1.5">
                          <ShieldCheck className="w-4 h-4 text-[#00205B]" />
                          Linked Customer Profile
                        </div>
                        <span className="text-[10px] font-bold text-emerald-800 bg-emerald-100 px-2 py-0.5 rounded">
                          1:1 Legal Linkage Verified
                        </span>
                      </div>
                      <div className="grid grid-cols-3 gap-3 text-xs pt-1">
                        <div>
                          <span className="text-[#5B6472] block text-[10px]">BORROWER NAME</span>
                          <strong className="text-[#101828]">{derivedCustomer.name}</strong>
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[10px]">CIF NUMBER</span>
                          <strong className="text-[#00205B] font-mono">{derivedCustomer.cif || derivedCustomer.id}</strong>
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[10px]">BUSINESS SEGMENT &amp; BRANCH</span>
                          <strong className="text-[#101828]">{derivedCustomer.segment} | {derivedCustomer.branch}</strong>
                        </div>
                      </div>
                      <div className="text-[10px] text-blue-900 bg-white/70 p-2 rounded border border-[#DCE9F5]">
                        🔒 <strong>Regulatory Assurance:</strong> The insurance policy will be registered strictly under CIF <strong>{derivedCustomer.cif || derivedCustomer.id}</strong> tied to Collateral Asset <strong>{wizardCol.code}</strong>.
                      </div>
                    </div>
                  )}
                </div>
              )}

              {/* STEP 2 & 3 RECAPS REMOVED IN 3-STEP FLOW */}

              {/* STEP 2: INSURANCE INFORMATION */}
              {wizardStep === 2 && (
                <div className="space-y-4">
                  <div>
                    <h4 className="font-bold text-[#101828] text-sm flex items-center gap-1.5">
                      <FileCheck className="w-4 h-4 text-[#00205B]" />
                      Step 2: Insurance Policy Terms &amp; Approved Insurer Selection
                    </h4>
                    <p className="text-[#5B6472] text-[11px]">
                      Enter authentic policy terms. Insurer must be selected from the active approved insurers registry. No silent fallback defaults.
                    </p>
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-semibold text-[#101828] mb-1">
                        Policy Number <span className="text-red-500">*</span>
                      </label>
                      <input
                        type="text"
                        required
                        placeholder="Enter official insurer policy number"
                        value={wizardPolicy.policyNumber || ''}
                        onChange={(e) => setWizardPolicy({ ...wizardPolicy, policyNumber: e.target.value })}
                        className="w-full p-2 border border-[#E2E8F0] rounded font-mono font-bold text-[#00205B]"
                      />
                      {(!wizardPolicy.policyNumber || !wizardPolicy.policyNumber.trim()) && (
                        <div className="text-[10px] text-amber-700 font-semibold mt-0.5">Policy Number is required before submission.</div>
                      )}
                      {isDuplicatePolicy(wizardPolicy.policyNumber) && (
                        <div className="text-[11px] text-red-600 font-semibold mt-1 flex items-center gap-1">
                          <AlertTriangle className="w-3 h-3" /> Duplicate Policy Error: This policy number is already registered.
                        </div>
                      )}
                    </div>

                    <div>
                      <label className="block font-semibold text-[#101828] mb-1">
                        Approved Insurer (Strict Enforcement) <span className="text-red-500">*</span>
                      </label>
                      <select
                        value={wizardPolicy.insurerId || ''}
                        onChange={(e) => {
                          const insId = e.target.value;
                          const found = activeApprovedInsurers.find((i) => i.id === insId);
                          setWizardPolicy({
                            ...wizardPolicy,
                            insurerId: insId,
                            insurerName: found?.name || '',
                          });
                        }}
                        className="w-full p-2 border border-[#E2E8F0] rounded font-semibold bg-white"
                      >
                        <option value="">-- Choose Approved Insurer --</option>
                        {activeApprovedInsurers.map((ins) => (
                          <option key={ins.id} value={ins.id}>
                            {ins.name} ({ins.rating || 'Tier-1 Approved'})
                          </option>
                        ))}
                      </select>
                      {!wizardPolicy.insurerId && !wizardPolicy.insurerName && (
                        <div className="text-[10px] text-amber-700 font-semibold mt-0.5">Approved Insurer selection is required.</div>
                      )}
                    </div>
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-semibold text-[#101828] mb-1">
                        Coverage Type (Taxonomy-Driven) <span className="text-red-500">*</span>
                      </label>
                      <select
                        value={wizardPolicy.coverageType || availableCoverageTypes[0] || ''}
                        onChange={(e) => setWizardPolicy({ ...wizardPolicy, coverageType: e.target.value })}
                        className="w-full p-2 border border-[#E2E8F0] rounded font-semibold bg-white"
                      >
                        {availableCoverageTypes.map((cov, idx) => (
                          <option key={idx} value={cov}>
                            {cov}
                          </option>
                        ))}
                      </select>
                    </div>

                    <div>
                      <div className="flex justify-between items-center mb-1">
                        <label className="font-semibold text-[#101828]">
                          Insured Amount ({defaultCurrency}) <span className="text-red-500">*</span>
                        </label>
                        {requiredInsuranceAmount > 0 && (
                          <button
                            type="button"
                            onClick={() => {
                              setWizardPolicy((prev) => ({
                                ...prev,
                                insuredAmount: requiredInsuranceAmount,
                                premium: prev.premium && prev.premium > 0 ? prev.premium : Math.round(requiredInsuranceAmount * 0.0045),
                              }));
                              setWizardCollateralAllocations((prev) => {
                                const keys = Object.keys(prev);
                                if (keys.length === 1) {
                                  return { [keys[0]]: requiredInsuranceAmount };
                                }
                                return prev;
                              });
                            }}
                            className="text-[10px] text-blue-700 hover:text-blue-900 underline font-semibold cursor-pointer"
                          >
                            Set to Required: ETB {formatEtbNumber(requiredInsuranceAmount)}
                          </button>
                        )}
                      </div>
                      <input
                        type="number"
                        min="1"
                        placeholder="e.g. 15000000"
                        value={wizardPolicy.insuredAmount ?? ''}
                        onChange={(e) => {
                          const val = e.target.value === '' ? undefined : Number(e.target.value);
                          setWizardPolicy((prev) => ({
                            ...prev,
                            insuredAmount: val,
                            premium: val !== undefined && (!prev.premium || prev.premium === 0) ? Math.round(val * 0.0045) : prev.premium,
                          }));
                          setWizardCollateralAllocations((prev) => {
                            const keys = Object.keys(prev);
                            if (keys.length === 1) {
                              return { [keys[0]]: Number(val) || 0 };
                            }
                            return prev;
                          });
                        }}
                        className="w-full p-2 border border-[#E2E8F0] rounded font-bold tabular-nums text-emerald-700"
                      />
                    </div>
                  </div>

                  <div className="grid grid-cols-3 gap-3">
                    <div>
                      <div className="flex justify-between items-center mb-1">
                        <label className="font-semibold text-[#101828]">
                          Annual Premium ({defaultCurrency}) <span className="text-red-500">*</span>
                        </label>
                      </div>
                      <input
                        type="number"
                        min="0"
                        placeholder="e.g. 67500"
                        value={wizardPolicy.premium ?? ''}
                        onChange={(e) => setWizardPolicy({ ...wizardPolicy, premium: e.target.value === '' ? undefined : Number(e.target.value) })}
                        className="w-full p-2 border border-[#E2E8F0] rounded font-bold tabular-nums"
                      />
                      {(wizardPolicy.premium === undefined || wizardPolicy.premium === null || Number(wizardPolicy.premium) <= 0) && (
                        <div className="text-[10px] text-amber-700 font-semibold mt-0.5">Annual Premium must be greater than zero.</div>
                      )}
                    </div>

                    <div>
                      <label className="block font-semibold text-[#101828] mb-1">
                        Effective Date <span className="text-red-500">*</span>
                      </label>
                      <input
                        type="date"
                        value={wizardPolicy.effectiveDate || defaultEffectiveDate}
                        onChange={(e) => {
                          const newEff = e.target.value;
                          const newExp = newEff ? addDaysIso(newEff, MAX_POLICY_COVERAGE_DAYS) : wizardPolicy.expiryDate;
                          setWizardPolicy({ ...wizardPolicy, effectiveDate: newEff, expiryDate: newExp });
                        }}
                        className="w-full p-2 border border-[#E2E8F0] rounded"
                      />
                    </div>

                    <div>
                      <label className="block font-semibold text-[#101828] mb-1">
                        Expiry Date <span className="text-red-500">*</span>
                      </label>
                      <input
                        type="date"
                        value={wizardPolicy.expiryDate || defaultExpiryDate}
                        onChange={(e) => setWizardPolicy({ ...wizardPolicy, expiryDate: e.target.value })}
                        className="w-full p-2 border border-[#E2E8F0] rounded"
                      />
                      {(() => {
                        const days = getPolicyDurationDays(wizardPolicy.effectiveDate || defaultEffectiveDate, wizardPolicy.expiryDate || defaultExpiryDate);
                        if (days === null) return null;
                        if (days <= 0) return <div className="text-[10px] text-red-600 font-semibold mt-0.5">Expiry date must be after effective date.</div>;
                        if (days > MAX_POLICY_COVERAGE_DAYS) return <div className="text-[10px] text-red-600 font-semibold mt-0.5">Coverage period ({days} days) exceeds maximum {MAX_POLICY_COVERAGE_DAYS} days.</div>;
                        return <div className="text-[10px] text-slate-500 mt-0.5">Coverage duration: {days} / {MAX_POLICY_COVERAGE_DAYS} max days</div>;
                      })()}
                    </div>
                  </div>

                  {/* Real-time Adequacy Gauge */}
                  <div className="p-3 bg-slate-50 border border-[#E2E8F0] rounded-lg flex items-center justify-between">
                    <div>
                      <div className="text-[10px] font-bold text-[#5B6472] uppercase">Coverage Adequacy Percentage</div>
                      <div className="text-base font-extrabold text-[#00205B] tabular-nums">
                        {wizardCoveragePct.toFixed(1)}% (Required Threshold: {effectiveCoverageThreshold}%)
                      </div>
                      {isUnderinsured && (
                        <div className="text-[11px] text-red-600 font-semibold mt-0.5">
                          ⚠️ Shortfall: Deficit of ETB {formatEtbNumber(Math.max(0, requiredInsuranceAmount - totalActiveCoverage))}. Under-insurance is strictly prohibited.
                        </div>
                      )}
                    </div>
                    <CircularProgress value={Math.min(100, wizardCoveragePct)} size={44} strokeWidth={5} />
                  </div>
                </div>
              )}

              {/* STEP 3: DOCUMENT INGESTION + PRE-FLIGHT REVIEW & SUBMISSION */}
              {wizardStep === 3 && (
                <div id="wizard-step3-documents" className="space-y-4">
                  <div>
                    <h4 className="font-bold text-[#101828] text-sm flex items-center gap-1.5">
                      <FileBadge className="w-4 h-4 text-[#00205B]" />
                      Step 3: Mandatory &amp; Supporting Policy Documents Ingestion
                    </h4>
                    <p className="text-[#5B6472] text-[11px]">
                      Attach authentic digital policy documents (Insurance Policy Schedule, Premium Payment Settlement Receipt, Endorsements) and complete pre-flight compliance review below.
                    </p>
                  </div>

                  {/* Exception Guidance Banner */}
                  <div className="p-3 bg-amber-50/80 border border-amber-300 rounded-lg flex items-center justify-between text-xs text-amber-950">
                    <div className="flex items-center gap-2.5">
                      <Shield className="w-4 h-4 text-amber-700 flex-shrink-0" />
                      <div>
                        <strong>Don't have a mandatory document right now?</strong>
                        <div className="text-[11px] text-amber-800">
                          You do not need to attach it now. You can review the pre-flight compliance checks below and submit as an <strong>Authorized Exception</strong>, or click <strong>"Request Exception Now"</strong>.
                        </div>
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleOpenExceptionModal()}
                      className="px-3 py-1.5 bg-[#F59E0B] hover:bg-[#D97706] text-white rounded font-bold text-xs flex items-center gap-1 shadow-xs cursor-pointer shrink-0 ml-3"
                    >
                      <Shield className="w-3.5 h-3.5" />
                      Request Exception Now
                    </button>
                  </div>

                  {/* Mandatory Documents Checklist & Uploads */}
                  <div id="wizard-documents-section" className="space-y-3">
                    <div className="flex justify-between items-center bg-slate-50 p-2.5 rounded-lg border border-slate-200">
                      <div>
                        <h5 className="font-bold text-[#101828] text-xs flex items-center gap-1.5">
                          <FileBadge className="w-4 h-4 text-[#00205B]" />
                          Mandatory &amp; Supporting Policy Documents ({wizardDocuments.length})
                        </h5>
                        <p className="text-[#5B6472] text-[11px]">
                          {(() => {
                            const reqNames = wizardDocuments.filter((d) => d.isMandatory).map((d) => d.type);
                            const optNames = wizardDocuments.filter((d) => !d.isMandatory).map((d) => d.type);
                            return reqNames.length > 0
                              ? `Mandatory: ${reqNames.join(', ')}${optNames.length > 0 ? ` (Optional: ${optNames.join(', ')})` : ''}.`
                              : 'All document slots configured in Admin Document Rules are optional for this selection.';
                          })()}
                        </p>
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          const newDoc: WizardDocItem = {
                            id: `doc-pol-extra-${Date.now()}-${wizardDocuments.length}`,
                            name: '',
                            type: 'Other Policy Document',
                            expiryDate: wizardPolicy.expiryDate || defaultExpiryDate,
                            remarks: 'Additional policy document',
                            fileName: '',
                            fileSize: '',
                            fileSizeNum: 0,
                            contentType: 'application/pdf',
                            fileContent: '',
                            isMandatory: false,
                          };
                          setWizardDocuments([...wizardDocuments, newDoc]);
                        }}
                        className="btn-primary py-1 px-2.5 text-xs flex items-center gap-1 font-bold shadow-xs cursor-pointer"
                      >
                        <Plus className="w-3.5 h-3.5" />
                        Add Document
                      </button>
                    </div>

                    {/* Batch Drag-and-Drop Ingestion Zone */}
                    <div
                      onDragOver={(e) => {
                        e.preventDefault();
                        setBatchDragOver(true);
                      }}
                      onDragLeave={() => setBatchDragOver(false)}
                      onDrop={(e) => {
                        e.preventDefault();
                        setBatchDragOver(false);
                        if (e.dataTransfer.files && e.dataTransfer.files.length > 0) {
                          handleBatchDropFiles(e.dataTransfer.files);
                        }
                      }}
                      className={`p-4 border-2 border-dashed rounded-xl text-center transition-all ${batchDragOver
                        ? 'border-[#00205B] bg-slate-100 scale-[1.01]'
                        : 'border-slate-300 bg-slate-50/70 hover:bg-slate-50 hover:border-[#00205B]/50'
                        }`}
                    >
                      <div className="flex flex-col items-center justify-center gap-1.5">
                        <UploadCloud className={`w-7 h-7 ${batchDragOver ? 'text-[#00205B] animate-bounce' : 'text-slate-400'}`} />
                        <div className="text-xs font-bold text-[#00205B]">
                          Drag &amp; drop policy documents here, or{' '}
                          <label htmlFor="batch-policy-file-input" className="text-blue-700 underline cursor-pointer hover:text-blue-900">
                            browse files
                          </label>
                        </div>
                        <div className="text-[11px] text-[#5B6472]">
                          Supports PDF, DOC, DOCX, JPG, PNG (automatically populates Policy Schedule &amp; Premium Receipt)
                        </div>
                        <input
                          id="batch-policy-file-input"
                          type="file"
                          multiple
                          className="hidden"
                          onChange={(e) => {
                            if (e.target.files && e.target.files.length > 0) {
                              handleBatchDropFiles(e.target.files);
                              e.target.value = '';
                            }
                          }}
                        />
                      </div>
                    </div>

                    {policyDocUploadError && (
                      <div className="p-2.5 bg-red-50 border border-red-200 rounded text-red-800 text-[11px] flex items-center justify-between">
                        <span>{policyDocUploadError}</span>
                        <button type="button" onClick={() => setPolicyDocUploadError('')} className="font-bold">✕</button>
                      </div>
                    )}

                    <div className="space-y-2">
                      {wizardDocuments.map((doc, idx) => {
                        const hasFile = Boolean((doc.fileContent || doc.persistedDocId) && doc.fileName);
                        const isSlotDragging = draggingSlotId === doc.id;
                        const isPdf = doc.fileName?.toLowerCase().endsWith('.pdf');
                        const isImg = doc.fileName?.match(/\.(jpg|jpeg|png)$/i);

                        return (
                          <div
                            key={doc.id}
                            onDragOver={(e) => {
                              e.preventDefault();
                              setDraggingSlotId(doc.id);
                            }}
                            onDragLeave={() => {
                              if (draggingSlotId === doc.id) setDraggingSlotId(null);
                            }}
                            onDrop={(e) => {
                              e.preventDefault();
                              setDraggingSlotId(null);
                              if (e.dataTransfer.files && e.dataTransfer.files[0]) {
                                handleFileForSlot(e.dataTransfer.files[0], idx);
                              }
                            }}
                            className={`p-3 rounded-lg border space-y-2 transition-all ${isSlotDragging
                              ? 'bg-slate-50 border-[#00205B] ring-2 ring-[#00205B]/30'
                              : hasFile
                                ? 'bg-white border-emerald-300 shadow-2xs'
                                : doc.isMandatory
                                  ? 'bg-amber-50/50 border-amber-300'
                                  : 'bg-white border-[#E2E8F0]'
                              }`}
                          >
                            <div className="flex items-center justify-between gap-3">
                              <div className="flex items-center gap-2.5 flex-1">
                                <Paperclip
                                  className={`w-4 h-4 flex-shrink-0 ${hasFile ? 'text-emerald-600' : doc.isMandatory ? 'text-amber-600' : 'text-slate-400'
                                    }`}
                                />
                                <div className="flex-1 grid grid-cols-3 gap-2">
                                  <div>
                                    <div className="flex items-center justify-between mb-0.5">
                                      <label className="block text-[10px] font-semibold text-[#5B6472]">Document Type</label>
                                      {doc.isMandatory && (
                                        <span className="text-[9px] px-1 py-0.2 rounded bg-amber-100 text-amber-900 font-bold">
                                          Mandatory
                                        </span>
                                      )}
                                    </div>
                                    <select
                                      value={doc.type}
                                      onChange={(e) => {
                                        const nextType = e.target.value;
                                        const nextNorm = normDocType(nextType);
                                        const alreadyUploadedElsewhere = getUploadedDocTypes(wizardDocuments, idx).has(nextNorm);
                                        if (alreadyUploadedElsewhere) {
                                          setSlotDuplicateNotices((prev) => ({ ...prev, [doc.id]: 'Already uploaded' }));
                                          setPolicyDocUploadError(`Already uploaded: "${nextType}" has already been uploaded for this policy registration.`);
                                          if (!isPolicySlotUploaded(doc)) {
                                            const updated = [...wizardDocuments];
                                            updated[idx] = { ...updated[idx], type: nextType };
                                            setWizardDocuments(updated);
                                          }
                                          return;
                                        }
                                        setSlotDuplicateNotices((prev) => {
                                          const copy = { ...prev };
                                          delete copy[doc.id];
                                          return copy;
                                        });
                                        setPolicyDocUploadError('');
                                        const updated = [...wizardDocuments];
                                        updated[idx] = { ...updated[idx], type: nextType };
                                        setWizardDocuments(updated);
                                      }}
                                      className="w-full p-1 border border-[#E2E8F0] rounded text-xs font-semibold"
                                    >
                                      {availableInsuranceDocumentTypes.map((docTypeOption) => {
                                        const takenElsewhere = getUploadedDocTypes(wizardDocuments, idx).has(normDocType(docTypeOption));
                                        const baseLabel = docTypeOption === 'Insurance Policy Schedule'
                                          ? 'Insurance Policy Schedule (with Loss Payee Clause)'
                                          : docTypeOption === 'Premium Payment Receipt'
                                            ? 'Premium Payment Settlement Receipt'
                                            : docTypeOption;
                                        return (
                                          <option key={docTypeOption} value={docTypeOption}>
                                            {takenElsewhere ? `${baseLabel} (Already uploaded)` : baseLabel}
                                          </option>
                                        );
                                      })}
                                    </select>
                                    {(slotDuplicateNotices[doc.id] || (!isPolicySlotUploaded(doc) && getUploadedDocTypes(wizardDocuments, idx).has(normDocType(doc.type)))) && (
                                      <div className="text-[10px] font-bold text-red-700 mt-0.5 flex items-center gap-1">
                                        <AlertTriangle className="w-3 h-3 shrink-0" />
                                        <span>Already uploaded</span>
                                      </div>
                                    )}
                                  </div>

                                  <div>
                                    <label className="block text-[10px] font-semibold text-[#5B6472]">Document Title / Ref</label>
                                    <input
                                      type="text"
                                      placeholder="e.g. Policy Schedule #POL-9921"
                                      value={doc.name}
                                      onChange={(e) => {
                                        const updated = [...wizardDocuments];
                                        updated[idx].name = e.target.value;
                                        setWizardDocuments(updated);
                                      }}
                                      className="w-full p-1 border border-[#E2E8F0] rounded text-xs"
                                    />
                                  </div>

                                  <div>
                                    <label className="block text-[10px] font-semibold text-[#5B6472]">Expiry Date</label>
                                    <input
                                      type="date"
                                      value={doc.expiryDate}
                                      onChange={(e) => {
                                        const updated = [...wizardDocuments];
                                        updated[idx].expiryDate = e.target.value;
                                        setWizardDocuments(updated);
                                      }}
                                      className="w-full p-1 border border-[#E2E8F0] rounded text-xs"
                                    />
                                  </div>
                                </div>
                              </div>

                              {!doc.isMandatory && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    setSlotDuplicateNotices((prev) => {
                                      const next = { ...prev };
                                      delete next[doc.id];
                                      return next;
                                    });
                                    setPolicyDocUploadError('');
                                    setWizardDocuments(wizardDocuments.filter((_, i) => i !== idx));
                                  }}
                                  className="text-red-500 hover:text-red-700 p-1"
                                  title="Remove slot"
                                >
                                  <Trash2 className="w-4 h-4" />
                                </button>
                              )}
                            </div>

                            {/* Digital File Attachment Trigger & Drag Feedback */}
                            <div className="flex items-center justify-between pt-2 border-t border-slate-100 text-[11px] bg-slate-50 p-2 rounded">
                              <div className="flex items-center gap-2 flex-wrap">
                                {(() => {
                                  const typeAlreadyUploaded = !hasFile && getUploadedDocTypes(wizardDocuments, idx).has(normDocType(doc.type));
                                  const slotBlockedByDup = Boolean(slotDuplicateNotices[doc.id]) || typeAlreadyUploaded;
                                  return (
                                    <>
                                      <input
                                        type="file"
                                        id={`file-pol-wizard-${doc.id}`}
                                        disabled={slotBlockedByDup}
                                        className="hidden"
                                        onChange={(e) => {
                                          if (e.target.files && e.target.files[0]) {
                                            handleFileForSlot(e.target.files[0], idx);
                                            e.target.value = '';
                                          }
                                        }}
                                      />
                                      <label
                                        htmlFor={slotBlockedByDup ? undefined : `file-pol-wizard-${doc.id}`}
                                        onClick={(e) => {
                                          if (slotBlockedByDup) {
                                            e.preventDefault();
                                            setPolicyDocUploadError(`Already uploaded: "${doc.type}" has already been uploaded. Choose another document type or remove the existing upload.`);
                                          }
                                        }}
                                        className={`py-1 px-3 rounded font-semibold flex items-center gap-1.5 text-xs shadow-2xs transition-colors ${slotBlockedByDup
                                          ? 'bg-slate-200 text-slate-500 cursor-not-allowed'
                                          : hasFile
                                            ? 'cursor-pointer bg-white border border-emerald-400 text-emerald-900 hover:bg-emerald-50'
                                            : doc.isMandatory
                                              ? 'cursor-pointer bg-[#00205B] text-white hover:bg-[#173F63]'
                                              : 'cursor-pointer bg-slate-700 text-white hover:bg-slate-800'
                                          }`}
                                      >
                                        <UploadCloud className="w-3.5 h-3.5" />
                                        {slotBlockedByDup
                                          ? 'Already uploaded'
                                          : hasFile
                                            ? 'Replace File'
                                            : 'Attach Digital File (or Drag & Drop)'}
                                      </label>
                                    </>
                                  );
                                })()}

                                {hasFile ? (
                                  <div className="flex items-center gap-2">
                                    <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-slate-200 text-slate-800 uppercase">
                                      {isPdf ? 'PDF' : isImg ? 'IMG' : 'DOC'}
                                    </span>
                                    <span className="font-mono text-emerald-700 font-bold flex items-center gap-1">
                                      <CheckCircle className="w-3.5 h-3.5 text-emerald-600" />
                                      {doc.fileName} ({doc.fileSize})
                                    </span>
                                    <button
                                      type="button"
                                      onClick={() =>
                                        setPreviewPolicyDoc({
                                          fileName: doc.fileName || doc.name || doc.type,
                                          fileSize: doc.fileSizeNum || 0,
                                          fileContent: doc.fileContent || '',
                                          mimeType: doc.contentType || 'application/octet-stream',
                                          requirementName: doc.name || doc.type,
                                          documentId: doc.persistedDocId,
                                        })
                                      }
                                      className="inline-flex items-center gap-1 px-2 py-0.5 border border-blue-300 text-[#00205B] rounded text-[11px] font-semibold hover:bg-blue-50"
                                      title="Preview attached file"
                                    >
                                      <Eye className="w-3 h-3" />
                                      Preview
                                    </button>
                                    <span className="text-[10px] text-[#5B6472] bg-emerald-50 px-1.5 py-0.5 rounded border border-emerald-200 font-semibold">
                                      Pending DMS Verification
                                    </span>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        const removedType = normDocType(wizardDocuments[idx]?.type);
                                        const updated = [...wizardDocuments];
                                        updated[idx].persistedDocId = undefined;
                                        updated[idx].fileName = '';
                                        updated[idx].fileContent = '';
                                        updated[idx].fileSize = '';
                                        updated[idx].fileSizeNum = 0;
                                        setWizardDocuments(updated);
                                        setPolicyDocUploadError('');
                                        setSlotDuplicateNotices((prev) => {
                                          const next: Record<string, string> = {};
                                          updated.forEach((slotItem) => {
                                            if (prev[slotItem.id] && normDocType(slotItem.type) !== removedType) {
                                              next[slotItem.id] = prev[slotItem.id];
                                            }
                                          });
                                          return next;
                                        });
                                      }}
                                      className="text-gray-400 hover:text-red-600 text-xs ml-1"
                                      title="Remove uploaded file"
                                    >
                                      ✕
                                    </button>
                                  </div>
                                ) : (
                                  <span className="text-amber-800 font-semibold text-[11px] flex items-center gap-1">
                                    <AlertTriangle className="w-3.5 h-3.5 text-amber-600" />
                                    <span>File not uploaded yet — <span className="text-slate-600 font-normal">Attach file or proceed to submit as Exception</span></span>
                                  </span>
                                )}
                              </div>
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                </div>
              )}

              {/* PRE-FLIGHT VALIDATION & SUBMISSION (shown in Step 3) */}
              {wizardStep === 3 && (
                <div className="space-y-4">
                  <div>
                    <h4 className="font-bold text-[#101828] text-sm flex items-center gap-1.5">
                      <CheckCircle className="w-4 h-4 text-emerald-700" />
                      Pre-Flight Compliance Validation &amp; Final Review
                    </h4>
                    <p className="text-[#5B6472] text-[11px]">
                      Under the Four-Eyes Principle, the policy will be submitted in <strong>Pending Approval</strong> state for Branch Manager checker sign-off.
                    </p>
                  </div>

                  {/* Real-time Enterprise Pre-Validation Card */}
                  <div className="space-y-3">
                    {isValidating && (
                      <div className="p-4 bg-blue-50 border border-blue-200 rounded-xl flex items-center gap-3 text-xs text-blue-900">
                        <RefreshCw className="w-5 h-5 animate-spin text-[#00205B] flex-shrink-0" />
                        <div>
                          <strong>Evaluating Enterprise Pre-Validation Rules...</strong>
                          <div className="text-[11px] text-blue-700">
                            Validating customer KYC, collateral asset, approved insurer, coverage adequacy, validity dates, mandatory documents, and duplicate policy registers.
                          </div>
                        </div>
                      </div>
                    )}

                    {!isValidating && preValidationResult && !preValidationResult.valid && (() => {
                      const failedChecks = (preValidationResult.checks || []).filter((c) => !c.passed);
                      const docChecks = failedChecks.filter((c) => String(c.category || '').toLowerCase() === 'documents');
                      const fieldChecks = failedChecks.filter((c) => String(c.category || '').toLowerCase() !== 'documents');
                      return (
                        <div className={`p-4 rounded-xl border space-y-3 ${preValidationResult.hasHardBlock ? 'bg-red-50/80 border-red-300' : 'bg-amber-50/80 border-amber-300'}`}>
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                              <AlertTriangle className={`w-5 h-5 ${preValidationResult.hasHardBlock ? 'text-red-600' : 'text-amber-600'}`} />
                              <span className={`font-bold text-sm ${preValidationResult.hasHardBlock ? 'text-red-900' : 'text-amber-900'}`}>
                                Missing Mandatory Requirements
                              </span>
                            </div>
                          </div>

                          <div className="space-y-2 text-xs text-slate-800">
                            {docChecks.length > 0 && (
                              <div className="p-2.5 bg-white/80 rounded border border-slate-200 space-y-1">
                                <div className="font-bold text-[#101828]">Missing Mandatory Documents (as configured by Admin):</div>
                                <ul className="list-disc pl-5 space-y-0.5">
                                  {docChecks.map((dc, dIdx) => (
                                    <li key={dIdx}>
                                      <strong>{dc.failedRequirement || dc.checkName || dc.ruleName || dc.name}</strong>
                                      {dc.message ? ` — ${dc.message}` : ''}
                                    </li>
                                  ))}
                                </ul>
                              </div>
                            )}

                            {fieldChecks.length > 0 && (
                              <div className="p-2.5 bg-white/80 rounded border border-slate-200 space-y-1">
                                <div className="font-bold text-[#101828]">Missing or Invalid Mandatory Fields / Policy Rules:</div>
                                <ul className="list-disc pl-5 space-y-0.5">
                                  {fieldChecks.map((fc, fIdx) => (
                                    <li key={fIdx}>
                                      <strong>{fc.checkName || fc.ruleName || fc.category}:</strong> {fc.message}
                                    </li>
                                  ))}
                                </ul>
                              </div>
                            )}

                            {failedChecks.length === 0 && preValidationResult.summaryMessage && (
                              <p className="text-xs text-slate-700">{preValidationResult.summaryMessage}</p>
                            )}
                          </div>

                          <div className="flex items-center justify-between pt-2 border-t border-slate-200/60 flex-wrap gap-2">
                            <div className="flex items-center gap-2 flex-wrap">
                              {docChecks.length > 0 && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    setWizardStep(3);
                                    document.getElementById('wizard-step3-documents')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                                  }}
                                  className="px-3 py-1.5 bg-white border border-slate-300 hover:bg-slate-50 text-slate-800 rounded font-semibold text-xs flex items-center gap-1.5 shadow-2xs cursor-pointer"
                                >
                                  <Upload className="w-3.5 h-3.5 text-[#00205B]" />
                                  Upload Missing Document ↑
                                </button>
                              )}
                              {fieldChecks.length > 0 && (
                                <button
                                  type="button"
                                  onClick={() => setWizardStep(2)}
                                  className="px-3 py-1.5 bg-white border border-slate-300 hover:bg-slate-50 text-slate-800 rounded font-semibold text-xs flex items-center gap-1.5 shadow-2xs cursor-pointer"
                                >
                                  ← Fix Fields in Step 2
                                </button>
                              )}
                            </div>

                            {!preValidationResult.hasHardBlock && preValidationResult.canSubmitAsException && (
                              <button
                                type="button"
                                onClick={() => handleOpenExceptionModal()}
                                className="px-4 py-1.5 bg-[#F59E0B] hover:bg-[#D97706] text-white rounded font-bold text-xs flex items-center gap-1.5 shadow-sm transition-colors cursor-pointer"
                              >
                                <Shield className="w-4 h-4" />
                                Submit as Exception
                              </button>
                            )}
                          </div>
                        </div>
                      );
                    })()}

                    {/* Pre-Flight Compliance Breakdown Summary */}
                    <div className="cims-card p-3 space-y-2 bg-[#EFF5FB]/60 border border-[#B9D3EB]">
                      <div className="grid grid-cols-3 gap-3 text-xs">
                        <div>
                          <span className="text-[#5B6472] block text-[10px] font-semibold">REQUIRED SUM INSURED</span>
                          <strong className="text-[#00205B] font-mono text-sm">
                            ETB {formatEtbNumber(requiredInsuranceAmount)}
                          </strong>
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[10px] font-semibold">PROPOSED SUM INSURED</span>
                          <strong className="text-emerald-700 font-mono text-sm">
                            ETB {formatEtbNumber(wizardInsAmount)}
                          </strong>
                        </div>
                        <div>
                          <span className="text-[#5B6472] block text-[10px] font-semibold">COVERAGE ADEQUACY</span>
                          <strong className={`text-sm ${isUnderinsured ? 'text-red-700 font-bold' : 'text-emerald-700 font-bold'}`}>
                            {wizardCoveragePct.toFixed(1)}%
                          </strong>
                        </div>
                      </div>
                      <div className="grid grid-cols-3 gap-2 pt-2 border-t border-[#B9D3EB]/50 text-[11px]">
                        <div>Insurer: <strong>✓ {wizardPolicy.insurerName}</strong></div>
                        <div>Validity: <strong>✓ {wizardPolicy.effectiveDate} to {wizardPolicy.expiryDate}</strong></div>
                        <div>Unique Number: <strong>✓ No Duplicates</strong></div>
                      </div>
                    </div>

                    {/* Summary of attached documents */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg space-y-1.5">
                      <div className="flex justify-between items-center text-xs">
                        <span className="font-bold text-[#00205B] flex items-center gap-1.5">
                          <FileBadge className="w-3.5 h-3.5 text-[#00205B]" />
                          Attached Documents ({wizardDocuments.filter(d => Boolean(d.fileContent || d.fileName)).length} / {wizardDocuments.length} files attached)
                        </span>
                        <button
                          type="button"
                          onClick={() => {
                            setWizardStep(3);
                            document.getElementById('wizard-step3-documents')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                          }}
                          className="text-blue-700 hover:text-blue-900 underline font-semibold text-[11px] cursor-pointer"
                        >
                          Modify Documents in Step 3 ↑
                        </button>
                      </div>
                      <div className="flex flex-wrap gap-2 pt-1 text-[11px]">
                        {wizardDocuments.map((d, i) => {
                          const has = Boolean(d.fileContent || d.persistedDocId || d.fileName);
                          return (
                            <span key={i} className={`px-2 py-0.5 rounded border text-[10px] font-semibold flex items-center gap-1 ${has ? 'bg-emerald-50 border-emerald-200 text-emerald-800' : d.isMandatory ? 'bg-amber-50 border-amber-200 text-amber-800' : 'bg-slate-50 border-slate-200 text-slate-600'
                              }`}>
                              {has ? '✓' : '⚠️'} {d.type}: {d.fileName || '(No file attached)'}
                            </span>
                          );
                        })}
                      </div>
                    </div>

                    {/* Optional ESG Risk Review Checkbox (#4) */}
                    <div className="p-3 bg-[#F8FAFC] border border-[#E2E8F0] rounded-lg">
                      <label className="flex items-start gap-2.5 cursor-pointer">
                        <input
                          type="checkbox"
                          checked={requiresEsgReview}
                          onChange={(e) => setRequiresEsgReview(e.target.checked)}
                          className="mt-0.5 h-4 w-4 rounded border-slate-300 text-[#00205B] focus:ring-[#00205B]"
                        />
                        <div className="text-xs">
                          <span className="font-bold text-[#101828]">Requires ESG Risk Review</span>
                          <p className="text-[11px] text-[#5B6472] mt-0.5">
                            Select this option if this transaction requires ESG review by the Risk Department.
                          </p>
                        </div>
                      </label>
                    </div>
                  </div>
                </div>
              )}
            </div>

            {wizardStep === 3 && !isValidating && !loadingCompliance && (isOverInsuredByTolerance || (preValidationResult && !preValidationResult.valid) || isUnderinsured || missingPolicyDocs.length > 0) && (
              <div className="px-4 py-2 bg-amber-50 border-t border-amber-200 text-[11px] text-amber-900">
                <strong>Submission blocked until resolved: </strong>
                {isOverInsuredByTolerance
                  ? `Insured amount exceeds maximum allowed range (Max ${defaultCurrency} ${formatEtbNumber(maxAllowedCoverageWithTolerance)}).`
                  : preValidationResult && !preValidationResult.valid
                    ? (preValidationResult.summaryMessage ||
                      preValidationResult.checks?.filter((c) => !c.passed).map((c) => c.message || c.checkName || c.ruleName).join(' • ') ||
                      'Mandatory requirements not satisfied.')
                    : isUnderinsured
                      ? `Under-insurance shortfall of ${defaultCurrency} ${formatEtbNumber(Math.max(0, requiredInsuranceAmount - totalActiveCoverage))}.`
                      : `Missing mandatory document(s): ${missingPolicyDocs.map((m) => m.type).join(', ')}.`}
              </div>
            )}

            {/* Navigation Footer */}
            <div className="p-4 bg-slate-50 border-t border-[#E2E8F0] flex justify-between items-center text-xs">
              <button
                type="button"
                onClick={() => {
                  if (wizardStep > 1) setWizardStep((wizardStep - 1) as any);
                  else closeWizardModal();
                }}
                className="btn-secondary"
              >
                {wizardStep === 1 ? 'Cancel' : 'Back'}
              </button>

              <div className="flex gap-2">
                {isMaker && !exceptionSubmitting && wizardPolicy.status !== 'Pending Exception Approval' && wizardPolicy.status !== 'Pending Approval' && (
                  <button
                    type="button"
                    disabled={savingDraft || wizardSubmitting}
                    onClick={handleSavePolicyDraft}
                    className="px-3.5 py-1.5 bg-white border border-slate-300 rounded text-slate-700 hover:bg-slate-50 font-semibold flex items-center gap-1.5 shadow-xs text-xs disabled:opacity-60"
                  >
                    <Save className="w-3.5 h-3.5 text-slate-500" />
                    {savingDraft ? 'Saving Draft…' : 'Save Draft'}
                  </button>
                )}
                {wizardStep < 3 ? (
                  <button
                    type="button"
                    onClick={() => {
                      if (wizardStep === 1) {
                        const errs = [...getStep1Errors(), ...getStep2Errors()];
                        if (errs.length > 0) {
                          showNotice('Cannot proceed:\n\n• ' + errs.join('\n• '));
                          return;
                        }
                      }
                      if (wizardStep === 2) {
                        const errs = getStep4Errors();
                        if (errs.length > 0) {
                          showNotice('Cannot proceed:\n\n• ' + errs.join('\n• '));
                          return;
                        }
                        evaluateWizardCompliance();
                      }
                      setWizardStep((wizardStep + 1) as 1 | 2 | 3);
                    }}
                    className="btn-primary"
                  >
                    Continue
                  </button>
                ) : (
                  <div className="flex items-center gap-2">
                    {!isOverInsuredByTolerance && ((preValidationResult && preValidationResult.canSubmitAsException) || isUnderinsured) && (
                      <button
                        type="button"
                        disabled={exceptionSubmitting}
                        onClick={() => handleOpenExceptionModal()}
                        className="btn-primary bg-[#F59E0B] hover:bg-[#D97706] text-white flex items-center gap-1.5 shadow-sm font-bold cursor-pointer"
                        title="Submit transaction as an authorized exception for management approval"
                      >
                        <Shield className="w-3.5 h-3.5" />
                        Submit as Exception
                      </button>
                    )}

                    <button
                      type="button"
                      disabled={
                        wizardSubmitting ||
                        isOverInsuredByTolerance ||
                        (preValidationResult
                          ? !preValidationResult.valid
                          : (isUnderinsured || missingPolicyDocs.length > 0))
                      }
                      onClick={handleFinishWizard}
                      className="btn-primary bg-emerald-700 hover:bg-emerald-800 disabled:opacity-60 flex items-center gap-1.5"
                      title={
                        isOverInsuredByTolerance
                          ? `Submission blocked: Enter between Min ${defaultCurrency} ${formatEtbNumber(requiredInsuranceAmount)} and Max ${defaultCurrency} ${formatEtbNumber(maxAllowedCoverageWithTolerance)}.`
                          : preValidationResult && !preValidationResult.valid
                            ? 'Submission blocked: Mandatory requirements not satisfied. Either upload missing documents or submit as an exception.'
                            : isUnderinsured
                              ? 'Submission blocked: Under-insurance is strictly prohibited unless submitted via Authorized Exception.'
                              : missingPolicyDocs.length > 0
                                ? 'Submission blocked: Attach digital files for all mandatory documents.'
                                : 'Submit for Checker Authorization'
                      }
                    >
                      <Send className="w-3.5 h-3.5" />
                      {wizardSubmitting ? 'Submitting to Checker…' : 'Submit for Checker Authorization'}
                    </button>
                  </div>
                )}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Exception Request Submission Modal */}
      {showExceptionModal && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-lg w-full overflow-hidden text-xs">
            {/* Header */}
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div className="flex items-center gap-2">
                <Shield className="w-4 h-4 text-amber-400" />
                <div>
                  <h3 className="text-sm font-bold">Exception Details</h3>
                  <p className="text-[11px] text-blue-200">
                    Request Authorized Management Override &amp; Approval
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setShowExceptionModal(false)}
                className="text-white hover:text-gray-300 cursor-pointer"
              >
                ✕
              </button>
            </div>

            {/* Form */}
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="p-3 bg-amber-50 border border-amber-200 rounded-lg text-amber-900 text-xs">
                <strong>Controlled Validation Override:</strong> Bank policy allows temporary waiver of specific requirements subject to authorized management review and full audit logging.
                {wizardColId && (
                  <div className="mt-1 text-[11px] font-semibold text-amber-800">
                    Selected Collateral: {(findCollateralById(wizardColId)?.code || wizardColId)}
                  </div>
                )}
              </div>

              {(() => {
                const failedChecks = (preValidationResult?.checks || []).filter((c) => !c.passed && c.overrideable);
                if (failedChecks.length === 0) return null;
                return (
                  <div>
                    <label className="block font-semibold text-[#101828] mb-1.5">
                      Failed Validation Checks to Exception-Route ({selectedExceptionChecks.length} selected)
                    </label>
                    <div className="space-y-1.5 max-h-40 overflow-y-auto border border-slate-200 rounded-lg p-2 bg-slate-50">
                      {failedChecks.map((chk) => {
                        const key = getValidationCheckKey(chk);
                        const checked = selectedExceptionChecks.includes(key);
                        return (
                          <label
                            key={key}
                            className={`flex items-start gap-2 p-2 rounded border cursor-pointer text-[11px] ${checked ? 'bg-amber-50 border-amber-300 text-slate-900' : 'bg-white border-slate-200 text-slate-600'
                              }`}
                          >
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={() => {
                                const nextKeys = checked
                                  ? selectedExceptionChecks.filter((k) => k !== key)
                                  : [...selectedExceptionChecks, key];
                                setSelectedExceptionChecks(nextKeys);
                                const nextChecks = failedChecks.filter((c) => nextKeys.includes(getValidationCheckKey(c)));
                                if (nextChecks.length > 0) {
                                  setExceptionForm((prev) => ({
                                    ...prev,
                                    exceptionType: nextChecks[0].exceptionType || prev.exceptionType,
                                    failedRequirement: nextChecks
                                      .map((c) => c.failedRequirement || c.ruleName)
                                      .filter(Boolean)
                                      .join('; '),
                                  }));
                                }
                              }}
                              className="mt-0.5"
                            />
                            <div className="flex-1">
                              <div className="font-bold text-slate-900">
                                {chk.ruleName || chk.failedRequirement}
                                {chk.exceptionType ? ` (${chk.exceptionType})` : ''}
                              </div>
                              {chk.message && <div className="text-[10px] text-slate-600">{chk.message}</div>}
                            </div>
                          </label>
                        );
                      })}
                    </div>
                  </div>
                );
              })()}

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Primary Exception Type <span className="text-red-600">*</span>
                </label>
                <select
                  value={exceptionForm.exceptionType}
                  onChange={(e) => setExceptionForm({ ...exceptionForm, exceptionType: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded bg-white text-xs font-semibold"
                >
                  <option value="Missing Mandatory Document">Missing Mandatory Document</option>
                  <option value="Underinsured Collateral">Underinsured Collateral</option>
                  <option value="Unapproved Insurer">Unapproved Insurer</option>
                  <option value="Policy Inconsistency">Policy Inconsistency</option>
                  <option value="Expired Policy Exception">Expired Policy Exception</option>
                  <option value="Other Exception">Other Business Exception</option>
                </select>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Failed Requirement
                </label>
                <input
                  type="text"
                  value={exceptionForm.failedRequirement}
                  onChange={(e) => setExceptionForm({ ...exceptionForm, failedRequirement: e.target.value })}
                  placeholder="e.g. Title Deed / Coverage Adequacy Threshold"
                  className="w-full p-2 border border-[#E2E8F0] rounded bg-slate-50 text-xs font-mono"
                />
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Reason / Justification <span className="text-red-600">*</span>
                </label>
                <textarea
                  rows={3}
                  value={exceptionForm.reason}
                  onChange={(e) => setExceptionForm({ ...exceptionForm, reason: e.target.value })}
                  placeholder="Provide detailed business justification, credit memo sanction reference, or temporary waiver rationale..."
                  className="w-full p-2 border border-[#E2E8F0] rounded text-xs"
                />
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Supporting Document / Evidence (Optional)
                </label>
                <div className="flex items-center gap-2">
                  <input
                    type="file"
                    id="exception-evidence-file"
                    className="hidden"
                    onChange={(e) => {
                      if (e.target.files && e.target.files[0]) {
                        const file = e.target.files[0];
                        const reader = new FileReader();
                        reader.onload = () => {
                          setExceptionForm({
                            ...exceptionForm,
                            evidenceDocument: file.name,
                            evidenceFileContent: reader.result as string,
                          });
                        };
                        reader.readAsDataURL(file);
                      }
                    }}
                  />
                  <label
                    htmlFor="exception-evidence-file"
                    className="cursor-pointer py-1.5 px-3 bg-white border border-slate-300 hover:bg-slate-50 rounded text-xs font-semibold flex items-center gap-1.5 shadow-2xs"
                  >
                    <UploadCloud className="w-3.5 h-3.5 text-[#00205B]" />
                    {exceptionForm.evidenceDocument ? 'Replace Evidence File' : 'Attach Supporting Memo'}
                  </label>
                  {exceptionForm.evidenceDocument && (
                    <span className="text-emerald-700 font-mono text-xs flex items-center gap-1">
                      <CheckCircle className="w-3.5 h-3.5" />
                      {exceptionForm.evidenceDocument}
                    </span>
                  )}
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Exception Comments <span className="text-red-600">*</span>
                </label>
                <textarea
                  rows={2}
                  value={exceptionForm.comments}
                  onChange={(e) => setExceptionForm({ ...exceptionForm, comments: e.target.value })}
                  placeholder="Additional operational remarks or conditions for the assigned approval authority..."
                  className="w-full p-2 border border-[#E2E8F0] rounded text-xs"
                />
              </div>

              <div className="p-2.5 bg-blue-50 border border-blue-200 rounded text-[11px] text-blue-900 space-y-1">
                <div className="font-semibold flex items-center gap-1">
                  <ShieldCheck className="w-3.5 h-3.5 text-blue-700" />
                  Approval Hierarchy Routing:
                </div>
                <div>
                  This request will be dynamically assigned to the configured approver according to Exception Type + Business Segment + Branch Hierarchy. Once approved, the transaction automatically resumes in the normal workflow without requiring re-entry.
                </div>
              </div>
            </div>

            {/* Footer */}
            <div className="p-4 bg-slate-50 border-t border-[#E2E8F0] flex justify-between items-center text-xs">
              <button
                type="button"
                onClick={() => setShowExceptionModal(false)}
                className="btn-secondary cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={exceptionSubmitting || !exceptionForm.reason.trim() || !exceptionForm.comments.trim()}
                onClick={handleSubmitExceptionRequest}
                className="btn-primary bg-[#F59E0B] hover:bg-[#D97706] text-white disabled:opacity-50 flex items-center gap-1.5 font-bold cursor-pointer"
              >
                <Send className="w-3.5 h-3.5" />
                {exceptionSubmitting ? 'Submitting Exception…' : 'Submit Exception for Approval'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Upload Policy Document Modal */}
      {showUploadDocModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Upload Policy Document (DMS)</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} — Direct File Attachment</p>
              </div>
              <button onClick={() => setShowUploadDocModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Document Title <span className="text-red-600">*</span></label>
                <input
                  type="text"
                  placeholder="e.g. Endorsement Certificate / Policy Schedule"
                  value={uploadDocName}
                  onChange={(e) => setUploadDocName(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Document Type</label>
                <select
                  value={uploadDocType}
                  onChange={(e) => setUploadDocType(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded bg-white text-xs"
                >
                  <option value="Insurance Policy Schedule">Insurance Policy Schedule (with Loss Payee Clause)</option>
                  <option value="Premium Payment Receipt">Premium Payment Receipt</option>
                  <option value="Endorsement Certificate">Endorsement Certificate</option>
                  <option value="Insurer Coverage Confirmation Letter">Insurer Coverage Confirmation Letter</option>
                  <option value="Other Policy Document">Other Policy Document</option>
                </select>
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Expiry Date</label>
                <input
                  type="date"
                  value={uploadDocExpiry}
                  onChange={(e) => setUploadDocExpiry(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Drop Zone */}
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Attach Digital File <span className="text-red-600">*</span></label>
                <div
                  className="border-2 border-dashed border-[#CBD5E1] bg-slate-50 hover:bg-[#EFF5FB]/60 rounded-xl p-3.5 text-center cursor-pointer transition-all"
                  onClick={() => document.getElementById('upload-modal-file-input')?.click()}
                >
                  <input
                    id="upload-modal-file-input"
                    type="file"
                    className="hidden"
                    onChange={(e) => {
                      if (e.target.files && e.target.files[0]) {
                        const f = e.target.files[0];
                        setUploadFile(f);
                        if (!uploadDocName.trim()) setUploadDocName(f.name.replace(/\.[^/.]+$/, ''));
                        const r = new FileReader();
                        r.onload = () => setUploadFileContent(r.result as string);
                        r.readAsDataURL(f);
                      }
                    }}
                  />
                  {uploadFile ? (
                    <div className="flex items-center justify-between bg-white p-2 border border-emerald-300 rounded-lg">
                      <div className="flex items-center gap-2 text-left">
                        <CheckCircle className="w-4 h-4 text-emerald-600 shrink-0" />
                        <div>
                          <div className="font-bold text-slate-900 truncate max-w-[220px]">{uploadFile.name}</div>
                          <div className="text-[10px] text-slate-500">{(uploadFile.size / (1024 * 1024)).toFixed(2)} MB</div>
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          setUploadFile(null);
                          setUploadFileContent('');
                        }}
                        className="text-slate-400 hover:text-red-600 p-1"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>
                  ) : (
                    <div className="flex flex-col items-center justify-center gap-1">
                      <UploadCloud className="w-5 h-5 text-[#00205B]" />
                      <div className="font-bold text-[#00205B]">Click to select PDF or image file</div>
                      <div className="text-[10px] text-slate-500">PDF, JPG, PNG up to 25MB</div>
                    </div>
                  )}
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Remarks / Notes</label>
                <input
                  type="text"
                  placeholder="Optional archival remarks or memo reference..."
                  value={uploadDocRemarks}
                  onChange={(e) => setUploadDocRemarks(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded text-xs"
                />
              </div>

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button
                  onClick={() => {
                    setShowUploadDocModal(false);
                    setUploadFile(null);
                    setUploadFileContent('');
                  }}
                  className="btn-secondary"
                >
                  Cancel
                </button>
                <button
                  disabled={uploadingDoc || !uploadDocName.trim()}
                  onClick={async () => {
                    if (!uploadDocName.trim()) {
                      showNotice('Please enter a document title.');
                      return;
                    }
                    if (!uploadFile) {
                      showNotice('Please attach a digital file before uploading.');
                      return;
                    }
                    setUploadingDoc(true);
                    try {
                      let resolvedContent = uploadFileContent;
                      if (!resolvedContent && uploadFile) {
                        resolvedContent = await new Promise<string>((resolve) => {
                          const r = new FileReader();
                          r.onload = () => resolve((r.result as string) || '');
                          r.readAsDataURL(uploadFile);
                        });
                      }
                      await cimsApi.uploadDocument(
                        'Insurance Policy',
                        selectedPolicy.id,
                        uploadDocName,
                        uploadDocType,
                        uploadDocExpiry || undefined,
                        currentUser.username || 'COLLDOCOFF_USER',
                        {
                          fileName: uploadFile.name,
                          fileSize: uploadFile.size,
                          contentType: uploadFile.type || 'application/pdf',
                          fileContent: resolvedContent,
                          remarks: uploadDocRemarks,
                        }
                      );
                      if (onReload) await onReload();
                      showNotice('Policy document uploaded to DMS successfully (Status: Pending Verification).');
                      setShowUploadDocModal(false);
                      setUploadDocName('');
                      setUploadFile(null);
                      setUploadFileContent('');
                      setUploadDocRemarks('');
                    } catch (e: any) {
                      showNotice(`Failed to upload document: ${e?.message || e}`);
                    } finally {
                      setUploadingDoc(false);
                    }
                  }}
                  className="btn-primary disabled:opacity-60"
                >
                  {uploadingDoc ? 'Uploading…' : 'Upload File to DMS'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Amend Policy Modal */}
      {showAmendModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-lg w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Amend Insurance Policy</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} — Modify Terms &amp; Attach Proof</p>
              </div>
              <button onClick={() => setShowAmendModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="bg-[#EFF5FB] p-3 rounded-lg border border-[#E2E8F0]">
                <div className="grid grid-cols-2 gap-3 text-[11px] font-semibold text-[#5B6472] border-b border-[#E2E8F0] pb-1 mb-2">
                  <span>CURRENT VALUE</span>
                  <span>NEW VALUE</span>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5 border-b border-[#E2E8F0]/60">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Approved Insurer</div>
                    <div className="font-semibold text-[#101828]">{selectedPolicy.insurerName}</div>
                  </div>
                  <div>
                    <select
                      value={amendData.insurerId || activeApprovedInsurers.find(i => i.name === selectedPolicy.insurerName)?.id || ''}
                      onChange={(e) => {
                        const found = activeApprovedInsurers.find(i => i.id === e.target.value);
                        setAmendData({
                          ...amendData,
                          insurerId: e.target.value,
                          insurerName: found?.name || selectedPolicy.insurerName,
                        });
                      }}
                      className="w-full p-1.5 border border-[#E2E8F0] rounded text-xs bg-white"
                    >
                      {activeApprovedInsurers.map((i) => (
                        <option key={i.id} value={i.id}>
                          {i.name}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5 border-b border-[#E2E8F0]/60">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Coverage Type</div>
                    <div className="font-semibold text-[#101828]">{selectedPolicy.coverageType}</div>
                  </div>
                  <div>
                    <select
                      value={amendData.coverageType || selectedPolicy.coverageType}
                      onChange={(e) => setAmendData({ ...amendData, coverageType: e.target.value })}
                      className="w-full p-1.5 border border-[#E2E8F0] rounded text-xs bg-white"
                    >
                      {getCoverageOptionsForPolicy(selectedPolicy).map((cov, idx) => (
                        <option key={idx} value={cov}>
                          {cov}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5 border-b border-[#E2E8F0]/60">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Insured Amount</div>
                    <div className="font-semibold text-emerald-700">
                      {defaultCurrency} {formatEtbNumber(selectedPolicy.insuredAmount)}
                    </div>
                  </div>
                  <div>
                    <AmountInput
                      value={amendData.insuredAmount !== undefined ? amendData.insuredAmount : selectedPolicy.insuredAmount}
                      onChange={(val) => setAmendData({ ...amendData, insuredAmount: val })}
                      placeholder="Enter insured amount"
                      required
                    />
                    {renderInsuredRangeHint(
                      amendData.insuredAmount !== undefined ? amendData.insuredAmount : selectedPolicy.insuredAmount,
                      selectedPolicy,
                      amendData.effectiveDate || selectedPolicy.effectiveDate,
                      amendData.expiryDate || selectedPolicy.expiryDate
                    )}
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5 border-b border-[#E2E8F0]/60">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Annual Premium</div>
                    <div className="font-semibold text-[#101828]">
                      {defaultCurrency} {formatEtbNumber(selectedPolicy.premium)}
                    </div>
                  </div>
                  <div>
                    <AmountInput
                      value={amendData.premium !== undefined ? amendData.premium : selectedPolicy.premium}
                      onChange={(val) => setAmendData({ ...amendData, premium: val })}
                      placeholder="Enter annual premium"
                      required
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5 border-b border-[#E2E8F0]/60">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Effective Date</div>
                    <div className="font-semibold text-[#101828]">{selectedPolicy.effectiveDate}</div>
                  </div>
                  <div>
                    <input
                      type="date"
                      value={amendData.effectiveDate || selectedPolicy.effectiveDate}
                      onChange={(e) => setAmendData({ ...amendData, effectiveDate: e.target.value })}
                      className="w-full p-1.5 border border-[#E2E8F0] rounded text-xs"
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-center py-1.5">
                  <div>
                    <div className="text-[10px] text-[#5B6472]">Expiry Date</div>
                    <div className="font-semibold text-[#101828]">{selectedPolicy.expiryDate}</div>
                  </div>
                  <div>
                    <input
                      type="date"
                      value={amendData.expiryDate || selectedPolicy.expiryDate}
                      onChange={(e) => setAmendData({ ...amendData, expiryDate: e.target.value })}
                      className="w-full p-1.5 border border-[#E2E8F0] rounded text-xs"
                    />
                  </div>
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Amendment Reason <span className="text-red-600">*</span>
                </label>
                <input
                  type="text"
                  required
                  placeholder="e.g. Valuation increase adjustment / updated cover terms"
                  value={amendReason}
                  onChange={(e) => setAmendReason(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Amendment Document(s)"
                description="Upload amended policy schedule, revised endorsement letter, or adjustment memo"
                defaultDocType="Policy Amendment Document"
                documents={amendDocuments}
                onChange={setAmendDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowAmendModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={amendSubmitting || !amendReason.trim()}
                  onClick={async () => {
                    if (!amendReason.trim()) {
                      showNotice('Amendment reason is mandatory.');
                      return;
                    }
                    const nextAmt = Number(amendData.insuredAmount ?? selectedPolicy.insuredAmount);
                    const nextPrem = Number(amendData.premium ?? selectedPolicy.premium);
                    const nextEff = (amendData.effectiveDate || selectedPolicy.effectiveDate || '').trim();
                    const nextExp = (amendData.expiryDate || selectedPolicy.expiryDate || '').trim();
                    if (!nextAmt || nextAmt <= 0) {
                      showNotice('Amended insured amount must be greater than zero.');
                      return;
                    }
                    if (!nextPrem || nextPrem <= 0) {
                      showNotice('Amended annual premium must be greater than zero.');
                      return;
                    }
                    if (!nextEff || !nextExp || nextExp <= nextEff) {
                      showNotice('Amended expiry date must be strictly after the effective date.');
                      return;
                    }
                    const amendDurationDays = getPolicyDurationDays(nextEff, nextExp);
                    if (amendDurationDays !== null && amendDurationDays > MAX_POLICY_COVERAGE_DAYS) {
                      showNotice(`Amended policy coverage period (${amendDurationDays} days) cannot exceed ${MAX_POLICY_COVERAGE_DAYS} days.`);
                      return;
                    }
                    if (nextExp < defaultEffectiveDate) {
                      showNotice('Amended policy expiry date cannot be in the past.');
                      return;
                    }
                    setAmendSubmitting(true);
                    try {
                      await onAmendPolicy(
                        selectedPolicy.id,
                        {
                          ...amendData,
                          insuredAmount: nextAmt,
                          premium: nextPrem,
                          effectiveDate: nextEff,
                          expiryDate: nextExp,
                        },
                        amendReason.trim(),
                        serializePolicyDocuments(amendDocuments)
                      );
                      showNotice('Policy amendment submitted for checker authorization.');
                      setShowAmendModal(false);
                      setShowDetailModal(false);
                    } catch (e: any) {
                      showNotice(`Amendment failed: ${e?.message || e}`);
                    } finally {
                      setAmendSubmitting(false);
                    }
                  }}
                  className="btn-primary disabled:opacity-60"
                >
                  {amendSubmitting ? 'Submitting…' : 'Submit Amendment'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Renew Policy Modal */}
      {showRenewModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-lg w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Renew Insurance Policy</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} — Annual Extension &amp; Lifecycle Record</p>
              </div>
              <button onClick={() => setShowRenewModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              {/* Previous Policy Lifecycle Summary */}
              <div className="bg-[#EFF5FB] p-3 rounded-lg border border-[#B9D5F0] space-y-1.5">
                <div className="text-[11px] font-bold text-[#00205B] uppercase tracking-wider mb-1">
                  Master Policy Being Renewed (Renewed From)
                </div>
                <div className="grid grid-cols-2 gap-2 text-[11px]">
                  <div><span className="text-[#5B6472]">Policy Number:</span> <span className="font-semibold text-[#101828] font-mono">{selectedPolicy.policyNumber}</span></div>
                  <div><span className="text-[#5B6472]">Insurer:</span> <span className="font-semibold text-[#101828]">{selectedPolicy.insurerName}</span></div>
                  <div><span className="text-[#5B6472]">Coverage Type:</span> <span className="font-semibold text-[#101828]">{selectedPolicy.coverageType}</span></div>
                  <div><span className="text-[#5B6472]">Current Expiry:</span> <span className="font-semibold text-amber-700">{selectedPolicy.expiryDate}</span></div>
                  <div><span className="text-[#5B6472]">Current Insured:</span> <span className="font-semibold text-[#101828]">{defaultCurrency} {formatEtbNumber(selectedPolicy.insuredAmount)}</span></div>
                  <div><span className="text-[#5B6472]">Current Premium:</span> <span className="font-semibold text-[#101828]">{defaultCurrency} {formatEtbNumber(selectedPolicy.premium)}</span></div>
                </div>
                <div className="text-[10px] text-blue-700 pt-1 border-t border-[#B9D5F0]">
                  🔗 New policy record will be linked with <code className="font-mono bg-blue-100 px-1 rounded">renewedFromPolicyId: {selectedPolicy.id}</code> retaining full renewal history.
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Insurance Company (Approved Insurer) <span className="text-red-600">*</span></label>
                <select
                  value={renewInsurerId}
                  onChange={(e) => {
                    const nextId = e.target.value;
                    const found = activeApprovedInsurers.find((i) => i.id === nextId);
                    setRenewInsurerId(nextId);
                    setRenewInsurerName(found?.name || '');
                  }}
                  className="w-full p-2 border border-[#E2E8F0] rounded font-semibold bg-white"
                  required
                >
                  <option value="">-- Choose Approved Insurer --</option>
                  {activeApprovedInsurers.map((ins) => (
                    <option key={ins.id} value={ins.id}>
                      {ins.name} ({ins.rating || 'Approved'})
                    </option>
                  ))}
                  {!activeApprovedInsurers.some((i) => i.id === renewInsurerId) && renewInsurerName && (
                    <option value={renewInsurerId || renewInsurerName}>{renewInsurerName}</option>
                  )}
                </select>
                <span className="text-[10px] text-[#5B6472] block mt-0.5">
                  Retain the existing insurer or select a different approved insurer for this renewal.
                </span>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">New Renewal Policy Number <span className="text-red-600">*</span></label>
                <input
                  type="text"
                  value={renewPolicyNumber}
                  onChange={(e) => setRenewPolicyNumber(e.target.value)}
                  placeholder="Enter official insurer renewal policy number"
                  className="w-full p-2 border border-[#E2E8F0] rounded font-mono font-bold"
                  required
                />
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Renewed Insured Amount ({defaultCurrency}) <span className="text-red-600">*</span></label>
                <AmountInput
                  value={renewAmount !== undefined ? (typeof renewAmount === 'number' ? renewAmount : undefined) : selectedPolicy.insuredAmount}
                  onChange={(val) => setRenewAmount(val ?? 0)}
                  placeholder="Enter renewed insured amount"
                  required
                />
                {renderInsuredRangeHint(
                  typeof renewAmount === 'number' ? renewAmount : selectedPolicy.insuredAmount,
                  selectedPolicy,
                  renewEffectiveDate,
                  renewExpiryDate
                )}
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Renewed Annual Premium ({defaultCurrency}) <span className="text-red-600">*</span></label>
                <AmountInput
                  value={renewPremium !== undefined ? (typeof renewPremium === 'number' ? renewPremium : undefined) : selectedPolicy.premium}
                  onChange={(val) => setRenewPremium(val ?? 0)}
                  placeholder="Enter renewed annual premium"
                  required
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Effective Date <span className="text-red-600">*</span></label>
                  <input
                    type="date"
                    value={renewEffectiveDate}
                    onChange={(e) => setRenewEffectiveDate(e.target.value)}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-semibold"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Expiry Date <span className="text-red-600">*</span></label>
                  <input
                    type="date"
                    value={renewExpiryDate}
                    onChange={(e) => setRenewExpiryDate(e.target.value)}
                    className="w-full p-2 border border-[#E2E8F0] rounded font-semibold"
                  />
                </div>
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Renewal Document(s)"
                description="Upload renewed policy schedule, certificate of cover, or premium payment receipt"
                defaultDocType="Policy Renewal Schedule"
                documents={renewDocuments}
                onChange={setRenewDocuments}
              />

              {renewDocuments.length === 0 && !policyDocs.some((d) => {
                const dt = `${d.type || ''} ${d.name || ''}`.toLowerCase();
                return dt.includes('schedule') || dt.includes('certificate') || dt.includes('policy doc');
              }) && (
                  <div className="p-2.5 bg-amber-50 border border-amber-200 rounded text-[11px] text-amber-900">
                    <strong>Heads up:</strong> Neither this policy nor its pledged collateral currently has an active Policy Schedule / Certificate on file in DMS. Attach the renewed Policy Schedule here so Checker activation succeeds cleanly.
                  </div>
                )}

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowRenewModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={renewSubmitting || !renewInsurerName.trim() || !renewPolicyNumber.trim() || !renewExpiryDate || (renewAmount || selectedPolicy.insuredAmount) <= 0 || (renewPremium || selectedPolicy.premium) <= 0}
                  onClick={async () => {
                    const finalAmount = renewAmount || selectedPolicy.insuredAmount;
                    const finalPremium = renewPremium || selectedPolicy.premium;
                    const nextNum = renewPolicyNumber.trim();
                    const selectedIns = activeApprovedInsurers.find((i) => i.id === renewInsurerId);
                    const finalInsurerId = selectedIns?.id || renewInsurerId || undefined;
                    const finalInsurerName = selectedIns?.name || renewInsurerName.trim();
                    if (!finalInsurerName) {
                      showNotice('Approved insurer selection is mandatory.');
                      return;
                    }
                    if (!nextNum) {
                      showNotice('New renewal policy number is mandatory.');
                      return;
                    }
                    const duplicateOtherPolicy = policies.some(
                      (p) =>
                        p.id !== selectedPolicy.id &&
                        p.replacesPolicyId !== selectedPolicy.id &&
                        p.renewedFromPolicyId !== selectedPolicy.id &&
                        (p.policyNumber || '').trim().toLowerCase() === nextNum.toLowerCase() &&
                        !['Cancelled', 'Closed', 'Rejected', 'Renewed', 'Replaced'].includes(String(p.status || ''))
                    );
                    if (duplicateOtherPolicy) {
                      showNotice(`Policy number "${nextNum}" is already used by another active/pending policy.`);
                      return;
                    }
                    if (finalAmount <= 0) {
                      showNotice('Renewed insured amount must be greater than 0.');
                      return;
                    }
                    if (finalPremium <= 0) {
                      showNotice('Renewed annual premium must be greater than 0.');
                      return;
                    }
                    if (!renewEffectiveDate || !renewExpiryDate) {
                      showNotice('New effective date and expiry date are required.');
                      return;
                    }
                    const renewDurationDays = getPolicyDurationDays(renewEffectiveDate, renewExpiryDate);
                    if (renewDurationDays === null || renewDurationDays <= 0) {
                      showNotice('New expiry date must be strictly after the effective date.');
                      return;
                    }
                    if (renewDurationDays > MAX_POLICY_COVERAGE_DAYS) {
                      showNotice(`Renewed policy coverage period (${renewDurationDays} days) cannot exceed ${MAX_POLICY_COVERAGE_DAYS} days.`);
                      return;
                    }
                    if (renewExpiryDate < defaultEffectiveDate) {
                      showNotice('Renewed policy expiry date cannot be in the past.');
                      return;
                    }
                    setRenewSubmitting(true);
                    try {
                      await onRenewPolicy(selectedPolicy.id, finalAmount, finalPremium, renewExpiryDate, serializePolicyDocuments(renewDocuments), nextNum, renewEffectiveDate, finalInsurerId, finalInsurerName);
                      showNotice('Policy renewal submitted for checker authorization.');
                      setShowRenewModal(false);
                      setShowDetailModal(false);
                    } catch (e: any) {
                      showNotice(`Renewal failed: ${e?.message || e}`);
                    } finally {
                      setRenewSubmitting(false);
                    }
                  }}
                  className="btn-primary bg-emerald-700 hover:bg-emerald-800 disabled:opacity-60"
                >
                  {renewSubmitting ? 'Renewing…' : 'Authorize Renewal'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Endorse Policy Modal */}
      {showEndorseModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-lg w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Issue Policy Endorsement</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} — Schedule Addition &amp; Document Evidence</p>
              </div>
              <button onClick={() => setShowEndorseModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Endorsement Number <span className="text-red-600">*</span></label>
                <input
                  type="text"
                  value={endorsementNo}
                  onChange={(e) => setEndorsementNo(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded font-mono font-bold"
                />
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Endorsement Description <span className="text-red-600">*</span></label>
                <textarea
                  rows={3}
                  value={endorsementDesc}
                  onChange={(e) => setEndorsementDesc(e.target.value)}
                  placeholder="e.g. Bank sole loss payee clause endorsement"
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Effective Date</label>
                <input
                  type="date"
                  value={endorsementEffDate}
                  onChange={(e) => setEndorsementEffDate(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Link Existing Document from Repository (Optional)</label>
                <select
                  value={endorsementDocId}
                  onChange={(e) => setEndorsementDocId(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded bg-white text-xs"
                >
                  <option value="">-- Associate Document from Repository (Optional) --</option>
                  {(documents || [])
                    .filter(d => d.entityId === selectedPolicy.id || d.entityId === selectedPolicy.collateralId || d.type?.toLowerCase().includes('endorsement'))
                    .map((d) => (
                      <option key={d.id} value={d.id}>
                        {d.name || d.type} ({d.type} — v{d.version || 1})
                      </option>
                    ))}
                </select>
                <p className="text-[10px] text-[#5B6472] mt-1">Associates endorsement certificate with the document repository record.</p>
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Or Attach New Endorsement Certificate (Digital File)"
                description="Upload the signed endorsement schedule or bank sole loss payee endorsement"
                defaultDocType="Policy Endorsement Certificate"
                documents={endorseDocuments}
                onChange={setEndorseDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowEndorseModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={endorseSubmitting || !endorsementNo.trim() || !endorsementDesc.trim()}
                  onClick={async () => {
                    if (onEndorsePolicy) {
                      setEndorseSubmitting(true);
                      try {
                        await onEndorsePolicy(selectedPolicy.id, endorsementNo.trim(), endorsementDesc.trim(), endorsementEffDate, endorsementDocId || undefined, serializePolicyDocuments(endorseDocuments));
                        await loadPolicyHistory(selectedPolicy.id);
                        showNotice('Endorsement submitted for checker authorization.');
                        setShowEndorseModal(false);
                      } catch (e: any) {
                        showNotice(`Endorsement failed: ${e?.message || e}`);
                      } finally {
                        setEndorseSubmitting(false);
                      }
                    }
                  }}
                  className="btn-primary disabled:opacity-60"
                >
                  {endorseSubmitting ? 'Issuing…' : 'Issue Endorsement'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Replace Policy Modal */}
      {showReplaceModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-lg w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Replace Insurance Policy (Novation)</h3>
                <p className="text-[11px] text-blue-200">Replaces {selectedPolicy.policyNumber}</p>
              </div>
              <button onClick={() => setShowReplaceModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="bg-[#EFF5FB] p-3 rounded-lg border border-[#B9D5F0] space-y-1">
                <div className="text-[11px] font-bold text-[#00205B] uppercase tracking-wider">
                  Replaced Policy (Will be linked via replacesPolicyId)
                </div>
                <div className="grid grid-cols-2 gap-2 text-[11px]">
                  <div><span className="text-[#5B6472]">Old Policy:</span> <span className="font-mono font-semibold">{selectedPolicy.policyNumber}</span></div>
                  <div><span className="text-[#5B6472]">Old Insurer:</span> <span className="font-semibold">{selectedPolicy.insurerName}</span></div>
                  <div><span className="text-[#5B6472]">Old Amount:</span> <span className="font-semibold">{defaultCurrency} {formatEtbNumber(selectedPolicy.insuredAmount)}</span></div>
                  <div><span className="text-[#5B6472]">Old Expiry:</span> <span className="font-semibold">{selectedPolicy.expiryDate}</span></div>
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">New Policy Number <span className="text-red-600">*</span></label>
                <input
                  type="text"
                  required
                  placeholder="Enter official replacement policy number"
                  value={replacementPolicy.policyNumber || ''}
                  onChange={(e) => setReplacementPolicy({ ...replacementPolicy, policyNumber: e.target.value })}
                  className="w-full p-2 border border-[#E2E8F0] rounded font-mono font-bold"
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Approved Insurer <span className="text-red-600">*</span></label>
                  <select
                    value={replacementPolicy.insurerId || activeApprovedInsurers.find(i => i.name === (replacementPolicy.insurerName || selectedPolicy.insurerName))?.id || ''}
                    onChange={(e) => {
                      const ins = activeApprovedInsurers.find(i => i.id === e.target.value);
                      setReplacementPolicy({
                        ...replacementPolicy,
                        insurerId: e.target.value,
                        insurerName: ins?.name || replacementPolicy.insurerName,
                      });
                    }}
                    className="w-full p-2 border border-[#E2E8F0] rounded bg-white text-xs"
                  >
                    {activeApprovedInsurers.map((i) => (
                      <option key={i.id} value={i.id}>
                        {i.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Coverage Type <span className="text-red-600">*</span></label>
                  <select
                    value={replacementPolicy.coverageType || selectedPolicy.coverageType}
                    onChange={(e) => setReplacementPolicy({ ...replacementPolicy, coverageType: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded bg-white text-xs"
                  >
                    {getCoverageOptionsForPolicy(selectedPolicy).map((cov, idx) => (
                      <option key={idx} value={cov}>
                        {cov}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Insured Amount ({defaultCurrency}) <span className="text-red-600">*</span></label>
                  <AmountInput
                    value={replacementPolicy.insuredAmount !== undefined ? replacementPolicy.insuredAmount : selectedPolicy.insuredAmount}
                    onChange={(val) => setReplacementPolicy({ ...replacementPolicy, insuredAmount: val })}
                    placeholder="Enter insured amount"
                    required
                  />
                  {renderInsuredRangeHint(
                    replacementPolicy.insuredAmount !== undefined ? replacementPolicy.insuredAmount : selectedPolicy.insuredAmount,
                    selectedPolicy,
                    replacementPolicy.effectiveDate || defaultEffectiveDate,
                    replacementPolicy.expiryDate || defaultExpiryDate
                  )}
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Premium ({defaultCurrency})</label>
                  <AmountInput
                    value={replacementPolicy.premium !== undefined ? replacementPolicy.premium : selectedPolicy.premium}
                    onChange={(val) => setReplacementPolicy({ ...replacementPolicy, premium: val })}
                    placeholder="Enter premium amount"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Effective Date <span className="text-red-600">*</span></label>
                  <input
                    type="date"
                    value={replacementPolicy.effectiveDate || defaultEffectiveDate}
                    onChange={(e) => setReplacementPolicy({ ...replacementPolicy, effectiveDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded text-xs"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-[#101828] mb-1">New Expiry Date <span className="text-red-600">*</span></label>
                  <input
                    type="date"
                    value={replacementPolicy.expiryDate || defaultExpiryDate}
                    onChange={(e) => setReplacementPolicy({ ...replacementPolicy, expiryDate: e.target.value })}
                    className="w-full p-2 border border-[#E2E8F0] rounded text-xs"
                  />
                </div>
              </div>

              <div>
                <label className="block font-semibold text-[#101828] mb-1">Replacement Reason <span className="text-red-600">*</span></label>
                <input
                  type="text"
                  required
                  placeholder="e.g. Changed to lower premium approved insurer"
                  value={replacementReason}
                  onChange={(e) => setReplacementReason(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Replacement / Novation Schedule"
                description="Attach replacement policy schedule, transition memo, or insurer confirmation"
                defaultDocType="Policy Replacement Schedule"
                documents={replaceDocuments}
                onChange={setReplaceDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowReplaceModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={replaceSubmitting || !replacementPolicy.policyNumber?.trim() || !replacementReason.trim()}
                  onClick={async () => {
                    if (!replacementPolicy.policyNumber?.trim()) {
                      showNotice('New policy number is mandatory.');
                      return;
                    }
                    if (!replacementReason.trim()) {
                      showNotice('Replacement reason is mandatory.');
                      return;
                    }
                    if (onReplacePolicy) {
                      const nextAmt = Number(replacementPolicy.insuredAmount ?? selectedPolicy.insuredAmount);
                      const nextPrem = Number(replacementPolicy.premium ?? selectedPolicy.premium);
                      const nextEff = (replacementPolicy.effectiveDate || defaultEffectiveDate).trim();
                      const nextExp = (replacementPolicy.expiryDate || defaultExpiryDate).trim();
                      if (!nextAmt || nextAmt <= 0 || !nextPrem || nextPrem <= 0) {
                        showNotice('Replacement insured amount and annual premium must be greater than zero.');
                        return;
                      }
                      if (!nextEff || !nextExp || nextExp <= nextEff || nextExp < defaultEffectiveDate) {
                        showNotice('Replacement expiry date must be strictly after effective date and cannot be in the past.');
                        return;
                      }
                      const replaceDurationDays = getPolicyDurationDays(nextEff, nextExp);
                      if (replaceDurationDays !== null && replaceDurationDays > MAX_POLICY_COVERAGE_DAYS) {
                        showNotice(`Replacement policy coverage period (${replaceDurationDays} days) cannot exceed ${MAX_POLICY_COVERAGE_DAYS} days.`);
                        return;
                      }
                      setReplaceSubmitting(true);
                      try {
                        const targetInsName = (replacementPolicy.insurerName || selectedPolicy.insurerName || '').trim().toLowerCase();
                        const ins = activeApprovedInsurers.find(i => i.id === replacementPolicy.insurerId)
                          || activeApprovedInsurers.find(i => i.name.trim().toLowerCase() === targetInsName);
                        const fullReplacement = {
                          policyNumber: replacementPolicy.policyNumber.trim(),
                          insurerId: ins?.id,
                          insurerName: ins?.name || replacementPolicy.insurerName || selectedPolicy.insurerName,
                          coverageType: replacementPolicy.coverageType || selectedPolicy.coverageType,
                          insuredAmount: nextAmt,
                          premium: nextPrem,
                          effectiveDate: nextEff,
                          expiryDate: nextExp,
                          replacesPolicyId: selectedPolicy.id,
                          collateralId: selectedPolicy.collateralId,
                          customerId: selectedPolicy.customerId,
                          status: 'Pending Approval',
                        };
                        await onReplacePolicy(selectedPolicy.id, fullReplacement, replacementReason.trim(), serializePolicyDocuments(replaceDocuments));
                        showNotice('Replacement policy submitted for approval.');
                        setShowReplaceModal(false);
                        setShowDetailModal(false);
                      } catch (e: any) {
                        showNotice(`Replacement failed: ${e?.message || e}`);
                      } finally {
                        setReplaceSubmitting(false);
                      }
                    }
                  }}
                  className="btn-primary disabled:opacity-60"
                >
                  {replaceSubmitting ? 'Replacing…' : 'Submit Replacement'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Cancel Policy Modal */}
      {showCancelModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Cancel Policy Cover</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber}</p>
              </div>
              <button onClick={() => setShowCancelModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Cancellation Reason <span className="text-red-600">*</span>
                </label>
                <textarea
                  rows={3}
                  required
                  placeholder="Mandatory cancellation reason"
                  value={cancelReason}
                  onChange={(e) => setCancelReason(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Cancellation Notice / Memo"
                description="Attach borrower cancellation request, facility release memo, or insurer cancellation notice"
                defaultDocType="Policy Cancellation Notice"
                documents={cancelDocuments}
                onChange={setCancelDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowCancelModal(false)} className="btn-secondary">
                  Keep Policy
                </button>
                <button
                  disabled={cancelSubmitting || !cancelReason.trim()}
                  onClick={async () => {
                    if (!cancelReason.trim()) {
                      showNotice('Cancellation reason is mandatory.');
                      return;
                    }
                    if (onCancelPolicy) {
                      setCancelSubmitting(true);
                      try {
                        await onCancelPolicy(selectedPolicy.id, cancelReason, serializePolicyDocuments(cancelDocuments));
                        showNotice('Policy cancellation request submitted for checker authorization.');
                        setShowCancelModal(false);
                        setShowDetailModal(false);
                      } catch (e: any) {
                        showNotice(`Cancellation failed: ${e?.message || e}`);
                      } finally {
                        setCancelSubmitting(false);
                      }
                    }
                  }}
                  className="btn-primary bg-red-700 hover:bg-red-800 disabled:opacity-60"
                >
                  {cancelSubmitting ? 'Cancelling…' : 'Submit Cancellation'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Close Policy Modal */}
      {showCloseModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Close Policy (Matured / Settled)</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber}</p>
              </div>
              <button onClick={() => setShowCloseModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Closure Reason <span className="text-red-600">*</span>
                </label>
                <input
                  type="text"
                  required
                  placeholder="Mandatory closure reason"
                  value={closeReason}
                  onChange={(e) => setCloseReason(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Settlement / Closure Proof"
                description="Attach loan payoff confirmation, certificate of maturity, or discharge letter"
                defaultDocType="Policy Closure Proof"
                documents={closeDocuments}
                onChange={setCloseDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowCloseModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={closeSubmitting || !closeReason.trim()}
                  onClick={async () => {
                    if (!closeReason.trim()) {
                      showNotice('Closure reason is mandatory.');
                      return;
                    }
                    if (onClosePolicy) {
                      setCloseSubmitting(true);
                      try {
                        await onClosePolicy(selectedPolicy.id, closeReason, serializePolicyDocuments(closeDocuments));
                        showNotice('Policy closure request submitted for checker authorization.');
                        setShowCloseModal(false);
                        setShowDetailModal(false);
                      } catch (e: any) {
                        showNotice(`Closure failed: ${e?.message || e}`);
                      } finally {
                        setCloseSubmitting(false);
                      }
                    }
                  }}
                  className="btn-primary bg-slate-700 hover:bg-slate-800 disabled:opacity-60"
                >
                  {closeSubmitting ? 'Closing…' : 'Submit Closure'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Resolve Overdue Renewal Case Modal */}
      {showResolveCaseModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Resolve Overdue Renewal Case</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} &bull; Routed via Maker-Checker Workflow</p>
              </div>
              <button onClick={() => setShowResolveCaseModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Resolution Outcome <span className="text-red-600">*</span></label>
                <select
                  value={resolutionType}
                  onChange={(e) => setResolutionType(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded bg-white font-semibold"
                >
                  <option value="MANUAL_RESOLUTION">Manual Renewal Case Resolution</option>
                  <option value="RENEWED">Renewed Offline / Verified</option>
                  <option value="REPLACED">Replaced by Active Coverage</option>
                  <option value="WAIVED_BY_EXCEPTION">Waived by Approved Exception</option>
                  <option value="LOAN_SETTLED">Underlying Facility Settled</option>
                  <option value="COLLATERAL_RELEASED">Collateral Released</option>
                </select>
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">Resolution Justification / Audit Notes <span className="text-red-600">*</span></label>
                <textarea
                  rows={3}
                  value={resolutionNotes}
                  onChange={(e) => setResolutionNotes(e.target.value)}
                  placeholder="Provide detailed justification and documentary reference..."
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                  required
                />
              </div>
              <DocumentAttachmentZone
                title="Supporting Resolution Evidence"
                description="Optional proof, waiver memo, or settlement receipt"
                defaultDocType="Overdue Case Resolution Evidence"
                documents={resolveDocuments}
                onChange={setResolveDocuments}
              />
              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowResolveCaseModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={resolveSubmitting || !resolutionNotes.trim()}
                  onClick={async () => {
                    if (!resolutionNotes.trim()) {
                      showNotice('Resolution notes are mandatory.');
                      return;
                    }
                    setResolveSubmitting(true);
                    try {
                      if (onResolveOverdueCase) {
                        await onResolveOverdueCase(selectedPolicy.id, resolutionType, resolutionNotes.trim(), serializePolicyDocuments(resolveDocuments));
                      } else {
                        await cimsApi.resolveOverduePolicyCase(selectedPolicy.id, resolutionType, resolutionNotes.trim(), serializePolicyDocuments(resolveDocuments));
                      }
                      showNotice('Overdue renewal case resolution submitted for checker authorization.');
                      setShowResolveCaseModal(false);
                      setShowDetailModal(false);
                    } catch (e: any) {
                      showNotice(`Resolution submission failed: ${e?.message || e}`);
                    } finally {
                      setResolveSubmitting(false);
                    }
                  }}
                  className="btn-primary bg-teal-700 hover:bg-teal-800 disabled:opacity-60"
                >
                  {resolveSubmitting ? 'Submitting…' : 'Submit Resolution for Approval'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Reopen Policy Modal */}
      {showReopenModal && selectedPolicy && (
        <div className="fixed inset-0 bg-[#00205B]/50 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-[#E2E8F0] shadow-2xl max-w-md w-full overflow-hidden text-xs">
            <div className="p-4 bg-[#00205B] text-white flex justify-between items-center">
              <div>
                <h3 className="text-sm font-bold">Reopen Closed Policy</h3>
                <p className="text-[11px] text-blue-200">{selectedPolicy.policyNumber} — Request Reactivation</p>
              </div>
              <button onClick={() => setShowReopenModal(false)} className="text-white hover:text-gray-300">
                ✕
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="p-3 bg-blue-50 border border-blue-200 rounded text-blue-800 text-[11px]">
                Reopening a closed policy requires checker authorization and validation of coverage adequacy.
              </div>
              <div>
                <label className="block font-semibold text-[#101828] mb-1">
                  Reopening Reason <span className="text-red-600">*</span>
                </label>
                <textarea
                  rows={3}
                  required
                  placeholder="e.g. Reopened for active facility coverage"
                  value={reopenReason}
                  onChange={(e) => setReopenReason(e.target.value)}
                  className="w-full p-2 border border-[#E2E8F0] rounded"
                />
              </div>

              {/* Digital File Attachment Zone */}
              <DocumentAttachmentZone
                title="Supporting Reopening Authorization"
                description="Attach management reactivation authorization or compliance approval letter"
                defaultDocType="Policy Reopening Authorization"
                documents={reopenDocuments}
                onChange={setReopenDocuments}
              />

              <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
                <button onClick={() => setShowReopenModal(false)} className="btn-secondary">
                  Cancel
                </button>
                <button
                  disabled={reopenSubmitting || !reopenReason.trim()}
                  onClick={async () => {
                    if (!reopenReason.trim()) {
                      showNotice('Reopening reason is mandatory.');
                      return;
                    }
                    setReopenSubmitting(true);
                    try {
                      if (onReopenPolicy) {
                        await onReopenPolicy(selectedPolicy.id, reopenReason, serializePolicyDocuments(reopenDocuments));
                      } else {
                        await cimsApi.reopenPolicy(selectedPolicy.id, reopenReason, currentUser.username, serializePolicyDocuments(reopenDocuments));
                      }
                      showNotice('Policy reopening request submitted for checker authorization.');
                      setShowReopenModal(false);
                      setShowDetailModal(false);
                    } catch (e: any) {
                      showNotice(`Reopening failed: ${e?.message || e}`);
                    } finally {
                      setReopenSubmitting(false);
                    }
                  }}
                  className="btn-primary bg-emerald-700 hover:bg-emerald-800 disabled:opacity-60"
                >
                  {reopenSubmitting ? 'Submitting…' : 'Submit Reopen Request'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Insurance Registration Pre-Attach / Attached Document Preview Modal */}
      <DocumentAttachmentPreviewModal
        attachment={pendingSlotUpload || previewPolicyDoc}
        onCancel={() => {
          setPendingSlotUpload(null);
          setPreviewPolicyDoc(null);
          setPolicyDocUploadError('');
        }}
        onConfirm={pendingSlotUpload ? confirmPendingSlotUpload : undefined}
        confirmDisabled={!isMaker}
        error={pendingSlotUpload ? policyDocUploadError : ''}
      />

      {/* Embedded Document Preview Modal */}
      {showDocPreviewModal && docPreviewTarget && (
        <DocumentPreviewModal
          document={docPreviewTarget}
          isOpen={showDocPreviewModal}
          collaterals={collaterals}
          onClose={() => {
            setShowDocPreviewModal(false);
            setDocPreviewTarget(null);
          }}
          onDownload={(doc) => {
            if (doc.fileContent && doc.fileContent.startsWith('data:') && !doc.fileContent.includes('dummyContent')) {
              const link = document.createElement('a');
              link.href = doc.fileContent;
              link.download = doc.fileName || `${doc.name}.pdf`;
              document.body.appendChild(link);
              link.click();
              document.body.removeChild(link);
            } else {
              const link = document.createElement('a');
              link.href = `/api/documents/${encodeURIComponent(doc.id)}/download`;
              link.download = doc.fileName || `${doc.name}.pdf`;
              document.body.appendChild(link);
              link.click();
              document.body.removeChild(link);
            }
          }}
        />
      )}

      {/* Manage Covered Collaterals Modal (Add/Edit/Remove Collaterals on Existing Policy) */}
      {showAllocationsModal && selectedPolicy && (() => {
        const primaryColId = allocModalItems[0]?.collateralId || selectedPolicy.collateralId;
        const primaryCol = collaterals.find((c) => c.id === primaryColId || c.code === primaryColId);
        const policyBranch = (primaryCol?.branch || '').trim();
        const selectedIds = new Set(allocModalItems.map((a) => a.collateralId));
        const availableSameBranchCols = approvedEligibleCollaterals.filter((c) => {
          if (selectedIds.has(c.id)) return false;
          if (!policyBranch) return true;
          return (c.branch || '').trim().toLowerCase() === policyBranch.toLowerCase();
        });
        const totalAlloc = allocModalItems.reduce((s, a) => s + (Number(a.allocatedInsuredAmount) || 0), 0);
        const remainingCap = Math.max(0, (Number(selectedPolicy.insuredAmount) || 0) - totalAlloc);

        return (
          <div className="fixed inset-0 z-50 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4">
            <div className="bg-white rounded-xl shadow-2xl border border-slate-200 max-w-2xl w-full overflow-hidden">
              <div className="bg-[#00205B] text-white px-5 py-3.5 flex items-center justify-between">
                <div>
                  <h3 className="text-sm font-bold">Manage Covered Collaterals — {selectedPolicy.policyNumber}</h3>
                  <p className="text-[11px] text-blue-200">
                    Branch: {policyBranch || 'All'} | Sum Insured: ETB {formatEtbNumber(selectedPolicy.insuredAmount)}
                  </p>
                </div>
                <button onClick={() => setShowAllocationsModal(false)} className="text-blue-200 hover:text-white cursor-pointer text-base font-bold leading-none px-1">
                  ✕
                </button>
              </div>
              <div className="p-5 space-y-4 max-h-[75vh] overflow-y-auto text-xs">
                {allocError && (
                  <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 rounded font-medium">
                    {allocError}
                  </div>
                )}

                <div className="grid grid-cols-3 gap-3 bg-slate-50 p-3 rounded-lg border border-slate-200">
                  <div>
                    <div className="text-[10px] text-slate-500 uppercase font-semibold">Policy Sum Insured</div>
                    <div className="font-bold text-[#00205B]">ETB {formatEtbNumber(selectedPolicy.insuredAmount)}</div>
                  </div>
                  <div>
                    <div className="text-[10px] text-slate-500 uppercase font-semibold">Total Allocated</div>
                    <div className={`font-bold ${totalAlloc > selectedPolicy.insuredAmount + 0.01 ? 'text-red-600' : 'text-emerald-700'}`}>
                      ETB {formatEtbNumber(totalAlloc)}
                    </div>
                  </div>
                  <div>
                    <div className="text-[10px] text-slate-500 uppercase font-semibold">Remaining Capacity</div>
                    <div className="font-bold text-slate-700">ETB {formatEtbNumber(remainingCap)}</div>
                  </div>
                </div>

                <div className="space-y-2">
                  <div className="font-bold text-slate-700">Currently Covered Collaterals ({allocModalItems.length})</div>
                  {allocModalItems.map((item, idx) => {
                    const col = collaterals.find((c) => c.id === item.collateralId || c.code === item.collateralId);
                    return (
                      <div key={item.collateralId} className="flex items-center justify-between gap-3 p-2.5 bg-white border border-slate-200 rounded-lg">
                        <div className="min-w-0 flex-1">
                          <div className="font-semibold text-[#00205B] truncate">
                            {col ? `${col.code} — ${col.type && col.category && col.type !== col.category ? `${col.type} (${col.category})` : (col.type || col.category)}` : item.collateralId}
                          </div>
                          <div className="text-[11px] text-slate-500">
                            Branch: {col?.branch || '—'} | Market Value: ETB {formatEtbNumber(col?.valuationAmount || 0)}
                          </div>
                        </div>
                        <div className="flex items-center gap-2 shrink-0">
                          <span className="text-[11px] text-slate-500">Allocated (ETB):</span>
                          <input
                            type="number"
                            min="1"
                            value={item.allocatedInsuredAmount || ''}
                            onChange={(e) => {
                              const val = Number(e.target.value) || 0;
                              setAllocModalItems((prev) => prev.map((x, i) => (i === idx ? { ...x, allocatedInsuredAmount: val } : x)));
                            }}
                            className="w-32 px-2 py-1 border border-slate-300 rounded text-right font-mono font-semibold"
                          />
                          {allocModalItems.length > 1 && (
                            <button
                              type="button"
                              onClick={() => setAllocModalItems((prev) => prev.filter((_, i) => i !== idx))}
                              className="p-1 text-red-600 hover:bg-red-50 rounded cursor-pointer"
                              title="Remove collateral from this policy"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>

                <div className="pt-3 border-t border-slate-200 space-y-2">
                  <div className="font-bold text-slate-700">Add Another Collateral (Same Branch)</div>
                  <div className="flex flex-wrap items-center gap-2">
                    <select
                      value={allocAddCollateralId}
                      onChange={(e) => {
                        const cid = e.target.value;
                        setAllocAddCollateralId(cid);
                        if (cid && remainingCap > 0 && allocAddAmount <= 0) {
                          setAllocAddAmount(remainingCap);
                        }
                      }}
                      className="flex-1 min-w-[220px] p-2 border border-slate-300 rounded bg-white"
                    >
                      <option value="">-- Select Collateral ({availableSameBranchCols.length} eligible) --</option>
                      {availableSameBranchCols.map((c) => (
                        <option key={c.id} value={c.id}>
                          {c.code} — {c.type && c.category && c.type !== c.category ? `${c.type} (${c.category})` : (c.type || c.category)} ({c.branch}) — ETB {formatEtbNumber(c.valuationAmount)}
                        </option>
                      ))}
                    </select>
                    <input
                      type="number"
                      min="1"
                      placeholder="Allocated ETB"
                      value={allocAddAmount || ''}
                      onChange={(e) => setAllocAddAmount(Number(e.target.value) || 0)}
                      className="w-36 p-2 border border-slate-300 rounded text-right font-mono font-semibold"
                    />
                    <button
                      type="button"
                      onClick={() => {
                        if (!allocAddCollateralId) {
                          setAllocError('Select a collateral to add.');
                          return;
                        }
                        if (allocAddAmount <= 0) {
                          setAllocError('Enter an allocated insured amount greater than zero.');
                          return;
                        }
                        setAllocError(null);
                        setAllocModalItems((prev) => [...prev, { collateralId: allocAddCollateralId, allocatedInsuredAmount: allocAddAmount }]);
                        setAllocAddCollateralId('');
                        setAllocAddAmount(0);
                      }}
                      className="px-3 py-2 bg-[#00205B] text-white rounded font-semibold hover:bg-blue-900 cursor-pointer flex items-center gap-1"
                    >
                      <Plus className="w-3.5 h-3.5" /> Add
                    </button>
                  </div>
                </div>
              </div>

              <div className="px-5 py-3 bg-slate-50 border-t border-slate-200 flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setShowAllocationsModal(false)}
                  className="px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-200 rounded cursor-pointer"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  disabled={allocSubmitting}
                  onClick={async () => {
                    if (allocModalItems.length === 0) {
                      setAllocError('At least one collateral must be covered.');
                      return;
                    }
                    if (allocModalItems.some((a) => !a.allocatedInsuredAmount || a.allocatedInsuredAmount <= 0)) {
                      setAllocError('Every collateral must have an allocated amount greater than zero.');
                      return;
                    }
                    if (selectedPolicy.insuredAmount > 0 && totalAlloc > selectedPolicy.insuredAmount + 0.01) {
                      setAllocError(`Total allocated (ETB ${formatEtbNumber(totalAlloc)}) exceeds policy Sum Insured (ETB ${formatEtbNumber(selectedPolicy.insuredAmount)}).`);
                      return;
                    }
                    setAllocSubmitting(true);
                    setAllocError(null);
                    try {
                      await cimsApi.updatePolicyAllocations(selectedPolicy.id, allocModalItems);
                      if (onReload) await onReload();
                      setShowAllocationsModal(false);
                    } catch (err: any) {
                      setAllocError(err?.message || 'Failed to update policy collateral allocations.');
                    } finally {
                      setAllocSubmitting(false);
                    }
                  }}
                  className="px-4 py-1.5 text-xs font-bold bg-emerald-600 text-white hover:bg-emerald-700 rounded cursor-pointer disabled:opacity-50"
                >
                  {allocSubmitting ? 'Saving...' : 'Save Allocations'}
                </button>
              </div>
            </div>
          </div>
        );
      })()}
    </div>
  );
};
