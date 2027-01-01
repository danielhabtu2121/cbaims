import React, { useState, useMemo, useEffect, useRef } from 'react';
import {
  User,
  Building,
  FileText,
  CheckCircle2,
  AlertTriangle,
  XCircle,
  Shield,
  Link2,
  Upload,
  Search,
  ArrowLeft,
  ArrowRight,
  Save,
  Check,
  Calendar,
  DollarSign,
  Layers,
  Briefcase,
  Clock,
  Plus,
  Trash2,
  HelpCircle,
  Info,
  Eye,
  Download,
  RefreshCw,
  Truck,
  Scale,
  Award,
  Users,
  ChevronRight,
  Lock,
} from 'lucide-react';
import {
  Collateral,
  Customer,
  LoanAccount,
  LoanCollateralLink,
  OwnershipDocument,
  CollateralTaxonomy,
  MandatoryDocumentRule,
  BusinessSegment,
  Branch,
  SystemParameter,
  UserSession,
  PolicyPreValidationResultDto,
  ValidationCheckItemDto,
  CollateralOwner,
  EntryTimeExceptionRequest,
} from '../../../types';
import { authenticatedFetch, cimsApi } from '../../../api/cimsApi';
import { toUserFriendlyError } from '../../../utils/errorUtils';
import { canMutate, findScreenPermission, isReadOnlyUser } from '../../../auth/session';
import { formatEtbNumber, parseEtb } from '../../../utils/format';
import { canonicalDocKey, resolveApplicableMandatoryDocumentRules } from '../../../utils/mandatoryDocRules';
import {
  findMatchingTaxonomy,
  getDynamicCategoriesForType,
  getDynamicCollateralTypes,
  resolveCollateralFieldProfile,
  supportsLandValuationProfile,
  supportsUnderConstructionProfile,
} from '../../../utils/collateralFieldProfiles';
import { AmountInput } from '../../common/AmountInput';
import { dispatchInAppToast } from '../../../context/NotificationContext';
import {
  DocumentAttachmentPreviewModal,
  PendingDocumentAttachment,
  SUPPORTED_ATTACHMENT_EXTENSIONS,
} from '../../documents/DocumentAttachmentPreviewModal';
import { EthiopianLocationFields } from '../../common/EthiopianLocationFields';

export interface CollateralRegistrationWizardProps {
  currentUser: UserSession;
  customers: Customer[];
  facilities: LoanAccount[];
  branches: Branch[];
  segments: BusinessSegment[];
  taxonomies?: CollateralTaxonomy[];
  mandatoryDocRules?: MandatoryDocumentRule[];
  systemParameters?: SystemParameter[];
  initialDraft?: Collateral | null;
  initialLinks?: LoanCollateralLink[];
  initialDocuments?: OwnershipDocument[];
  onClose: () => void;
  /** persisted=true means the wizard has already saved the record via the backend API. */
  onSuccess: (collateral: Collateral, persisted?: boolean) => void;
  onDraftSaved?: (collateral: Collateral) => void | Promise<void>;
  onNavigate?: (page: string, params?: any) => void;
}

export interface WizardDocItem {
  id: string;
  persistedDocId?: string;
  name: string;
  type: string;
  fileName?: string;
  fileSize?: number;
  fileContent?: string;
  mimeType?: string;
  referenceNumber?: string;
  documentDate?: string;
  expiryDate?: string;
  issuingAuthority?: string;
  remarks?: string;
  verificationStatus: string;
  isMandatory: boolean;
  ruleId?: string;
  exceptionAllowed?: boolean;
}

export interface SupportingDocItem {
  id: string;
  persistedDocId?: string;
  name: string;
  type: string;
  fileName?: string;
  fileSize?: number;
  fileContent?: string;
  mimeType?: string;
  referenceNumber?: string;
  documentDate?: string;
  expiryDate?: string;
  issuingAuthority?: string;
  remarks?: string;
  verificationStatus: string;
}

const RELATIONSHIP_TYPES = [
  'Shareholder',
  'Parent Company',
  'Director',
  'Guarantor',
  'Spouse',
  'Family Member',
  'Business Partner',
  'Other',
];

// Canonical requirement-key and rule-filtering helpers live in utils/mandatoryDocRules.ts

interface PendingDocumentUpload extends PendingDocumentAttachment {
  docIndex: number;
}

function parseEarTagRange(tagSpec: string): { count: number | null; error: string | null } {
  const trimmed = (tagSpec || '').trim();
  if (!trimmed) return { count: null, error: null };
  const m = /^([A-Za-z-]*?)(\d+)\s*(?:through|thru|to|\.\.|\s*-\s*|–|—)\s*([A-Za-z-]*?)(\d+)$/i.exec(trimmed);
  if (!m) return { count: null, error: null };
  const prefix1 = (m[1] || '').replace(/-$/, '').trim();
  const prefix2 = (m[3] || '').replace(/-$/, '').trim();
  if (prefix1 && prefix2 && prefix1.toLowerCase() !== prefix2.toLowerCase()) {
    return { count: null, error: `Prefix mismatch in ear tag range ("${prefix1}" vs "${prefix2}").` };
  }
  const start = parseInt(m[2], 10);
  const end = parseInt(m[4], 10);
  if (end < start) {
    return { count: null, error: `Invalid ear tag range: end (${end}) cannot be less than start (${start}).` };
  }
  const count = end - start + 1;
  if (count > 100000) {
    return { count: null, error: `Ear tag range (${count}) exceeds single-batch limit.` };
  }
  return { count, error: null };
}

function isSupportedDocumentFile(file: File): boolean {
  return Boolean(file && file.name);
}

function isDuplicateUpload(
  existing: Array<{ fileName?: string; fileSize?: number; fileContent?: string }>,
  fileName: string,
  fileSize: number,
  fileContent: string
): boolean {
  return existing.some((doc) =>
    (String(doc.fileName || '').toLowerCase() === fileName.toLowerCase() && Number(doc.fileSize || 0) === fileSize)
    || (!!doc.fileContent && doc.fileContent === fileContent)
  );
}

function parseDraftPayload(raw?: string): Record<string, any> {
  if (!raw) return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

async function parseJsonResponse<T = any>(res: Response, fallbackMessage: string): Promise<T> {
  const text = await res.text();
  let parsed: any = null;
  if (text) {
    try {
      parsed = JSON.parse(text);
    } catch {
      if (res.status === 413) {
        throw new Error('Uploaded attachments exceed the allowed size limit. Please upload smaller files or fewer documents at once.');
      }
      const snippet = text.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 180);
      throw new Error(toUserFriendlyError(snippet, fallbackMessage));
    }
  }
  if (!res.ok || parsed?.success === false) {
    throw new Error(toUserFriendlyError(parsed?.error || parsed?.message, fallbackMessage));
  }
  return (parsed ?? {}) as T;
}

export const CollateralRegistrationWizard: React.FC<CollateralRegistrationWizardProps> = ({
  currentUser,
  customers,
  facilities,
  branches,
  segments,
  taxonomies = [],
  mandatoryDocRules = [],
  systemParameters = [],
  initialDraft = null,
  initialLinks = [],
  initialDocuments = [],
  onClose,
  onSuccess,
  onDraftSaved,
  onNavigate,
}) => {
  const draftState = useMemo(() => parseDraftPayload(initialDraft?.draftPayloadJson), [initialDraft?.draftPayloadJson]);
  const [fallbackMandatoryDocRules, setFallbackMandatoryDocRules] = useState<MandatoryDocumentRule[]>([]);
  useEffect(() => {
    if (mandatoryDocRules && mandatoryDocRules.length > 0) return;
    let cancelled = false;
    cimsApi.getMandatoryDocRules()
      .then((rules) => {
        if (!cancelled && Array.isArray(rules) && rules.length > 0) {
          setFallbackMandatoryDocRules(rules);
        }
      })
      .catch(() => {});
    return () => { cancelled = true; };
  }, [mandatoryDocRules]);
  const effectiveMandatoryDocRules = useMemo(
    () => (mandatoryDocRules && mandatoryDocRules.length > 0 ? mandatoryDocRules : fallbackMandatoryDocRules),
    [mandatoryDocRules, fallbackMandatoryDocRules]
  );
  const skipNextCategoryResetRef = useRef<boolean>(Boolean(initialDraft));
  const isReadOnly = isReadOnlyUser(currentUser);
  const isOriginalDraftCreator = Boolean(
    initialDraft && (
      !initialDraft.makerId ||
      String(initialDraft.makerId).trim().toLowerCase() === String(currentUser.username || '').trim().toLowerCase() ||
      String(initialDraft.makerId).trim().toLowerCase() === String((currentUser as any).id || '').trim().toLowerCase()
    )
  );
  const collateralScreenPerm = findScreenPermission(currentUser.permissions || [], currentUser.role || '', 'collateral');
  const hasCollateralCreateOrEdit = collateralScreenPerm
    ? Boolean(collateralScreenPerm.canCreate || (initialDraft && collateralScreenPerm.canEdit))
    : (canMutate(currentUser, 'canCreate') || (Boolean(initialDraft) && canMutate(currentUser, 'canEdit')));
  const isMaker = isOriginalDraftCreator || hasCollateralCreateOrEdit;
  const canSubmitWizard = isMaker && !isReadOnly;

  // Branch and segment are assignment data from the authenticated backend user.
  // A restricted user never sees another branch/segment in this wizard.
  const authorizedBranches = useMemo(() => {
    if (currentUser.bankWide === true) return branches;
    const allowed = currentUser.allowedBranches?.length
      ? currentUser.allowedBranches
      : (currentUser.branchCode || currentUser.branch ? [currentUser.branchCode || currentUser.branch] : []);
    const normalized = allowed.map((v) => String(v).trim().toLowerCase());
    const scoped = branches.filter((b) =>
      normalized.includes(String(b.code || '').toLowerCase())
      || normalized.includes(String(b.name || '').toLowerCase())
      || normalized.includes(String(b.id || '').toLowerCase())
    );
    return scoped.length ? scoped : branches.filter((b) => String(b.name) === currentUser.branch || String(b.code) === currentUser.branchCode);
  }, [branches, currentUser.allowedBranches, currentUser.bankWide, currentUser.branch, currentUser.branchCode]);

  const activeSegments = useMemo(() => {
    const act = segments.filter((s) => s.active !== false);
    return act.length > 0 ? act : segments;
  }, [segments]);

  const authorizedSegments = useMemo(() => {
    if (currentUser.bankWide === true) return activeSegments;
    const canonicalGroup = (val?: string) => {
      const n = String(val || '').trim().toLowerCase().replace(/\s+/g, ' ');
      if (n.includes('ifb') || n.includes('interest-free') || n.includes('interest free')) return 'IFB';
      if (n === 'corporate' || n === 'corporate banking' || n === 'conventional corporate' || n === 'conventional corporate banking') return 'CORPORATE';
      if (n === 'msme' || n === 'sme' || n === 'msme banking' || n === 'conventional msme' || n === 'conventional msme banking') return 'MSME';
      if (n === 'retail' || n === 'retail banking' || n === 'conventional retail' || n === 'conventional retail banking') return 'RETAIL';
      return n;
    };
    const allowed = currentUser.allowedSegments?.length
      ? currentUser.allowedSegments
      : (currentUser.segment ? [currentUser.segment] : []);
    const normalized = allowed.map((v) => String(v).trim().toLowerCase());
    const allowedGroups = allowed.map((v) => canonicalGroup(v)).filter(Boolean);
    const scoped = activeSegments.filter((s) =>
      normalized.includes(String(s.name || '').toLowerCase())
      || normalized.includes(String(s.id || '').toLowerCase())
      || allowedGroups.includes(canonicalGroup(s.name))
    );
    if (scoped.length > 0) return scoped;
    const exactPrimary = activeSegments.filter((s) => canonicalGroup(s.name) === canonicalGroup(currentUser.segment));
    return exactPrimary.length > 0 ? exactPrimary : activeSegments;
  }, [activeSegments, currentUser.allowedSegments, currentUser.bankWide, currentUser.segment]);

  const resolveActiveSegmentName = (candidate?: string | null): string => {
    const trimmed = String(candidate || '').trim();
    if (trimmed) {
      const match = authorizedSegments.find(
        (s) =>
          s.active !== false &&
          (String(s.name || '').trim().toLowerCase() === trimmed.toLowerCase()
            || String(s.id || '').trim().toLowerCase() === trimmed.toLowerCase())
      );
      if (match?.name) return match.name;
    }
    return authorizedSegments[0]?.name || activeSegments[0]?.name || 'Corporate Banking';
  };

  const initialBranch = initialDraft?.branch || draftState.selectedBranch || currentUser.branch || currentUser.branchCode || authorizedBranches[0]?.name || '';
  const initialSegment = resolveActiveSegmentName(initialDraft?.owningSegment || draftState.selectedSegment || currentUser.segment);

  // 11 Wizard Steps
  const [currentStep, setCurrentStep] = useState<number>(() => Number(draftState.currentStep) || 1);

  const availableTypes = useMemo(
    () => getDynamicCollateralTypes(taxonomies),
    [taxonomies]
  );

  // Reference Code & Initiation
  const [draftCollateralId, setDraftCollateralId] = useState<string>(() => initialDraft?.id || '');
  const [regCode] = useState<string>(() => initialDraft?.code || draftState.regCode || `COL-${Math.floor(100000 + Math.random() * 900000)}`);
  const [regDate] = useState<string>(() => draftState.regDate || new Date().toISOString().substring(0, 10));
  const [selectedBranch, setSelectedBranch] = useState<string>(initialBranch);
  const [selectedSegment, setSelectedSegment] = useState<string>(initialSegment);
  const initialResolvedType = (() => {
    const lowerTypes = availableTypes.map((t) => t.toLowerCase());
    const candidates = [
      initialDraft?.type,
      draftState.selectedType,
      initialDraft?.category,
      draftState.selectedCategory,
    ].filter(Boolean) as string[];
    for (const cand of candidates) {
      const idx = lowerTypes.indexOf(cand.trim().toLowerCase());
      if (idx >= 0) return availableTypes[idx];
    }
    return availableTypes[0] || 'Property';
  })();
  const [selectedType, setSelectedType] = useState<string>(() => initialResolvedType);
  const [selectedCategory, setSelectedCategory] = useState<string>(() => {
    const cats = getDynamicCategoriesForType(taxonomies, initialResolvedType);
    const lowerCats = cats.map((c) => c.toLowerCase());
    const candidates = [
      initialDraft?.category,
      draftState.selectedCategory,
      draftState.selectedSubtype,
      initialDraft?.type,
    ].filter(Boolean) as string[];
    for (const cand of candidates) {
      const idx = lowerCats.indexOf(cand.trim().toLowerCase());
      if (idx >= 0) return cats[idx];
    }
    return cats[0] || 'Building';
  });
  const [regStatus, setRegStatus] = useState<string>(() => initialDraft?.status || 'Draft');
  const [requiresEsgReview, setRequiresEsgReview] = useState<boolean>(
    () => Boolean(draftState.requiresEsgReview ?? initialDraft?.requiresEsgReview ?? false)
  );

  // Borrower Selection (Page 2)
  const [borrowerSearchQuery, setBorrowerSearchQuery] = useState<string>('');
  const [selectedBorrowerId, setSelectedBorrowerId] = useState<string>(() => initialDraft?.customerId || draftState.selectedBorrowerId || '');

  // Legal Collateral Owner (Page 3)
  const [ownershipType, setOwnershipType] = useState<'Borrower-owned' | 'Third-party-owned' | 'Jointly-owned'>(
    () => (initialDraft?.ownerType as any) || draftState.ownershipType || 'Borrower-owned'
  );
  const [tpIsExistingCustomer, setTpIsExistingCustomer] = useState<boolean>(() => Boolean(draftState.tpIsExistingCustomer));
  const [tpCustomerSearchQuery, setTpCustomerSearchQuery] = useState<string>('');
  const [tpSelectedCustomerId, setTpSelectedCustomerId] = useState<string>(() => draftState.tpSelectedCustomerId || '');
  const [tpOwnerForm, setTpOwnerForm] = useState<{
    ownerType: 'Individual' | 'Business Organization';
    name: string;
    idNumber: string;
    businessRegNo: string;
    tin: string;
    contactPerson: string;
    phone: string;
    email: string;
    address: string;
    percentage: number;
    relationshipToBorrower: string;
    relationshipDescription: string;
  }>(() => ({
    ownerType: 'Individual',
    name: '',
    idNumber: '',
    businessRegNo: '',
    tin: '',
    contactPerson: '',
    phone: '',
    email: '',
    address: '',
    percentage: 100,
    relationshipToBorrower: 'Guarantor',
    relationshipDescription: '',
    ...(draftState.tpOwnerForm || {}),
  }));

  // Joint Owners list
  const [jointOwners, setJointOwners] = useState<CollateralOwner[]>(() =>
    Array.isArray(draftState.jointOwners)
      ? draftState.jointOwners
      : (initialDraft?.ownerType === 'Jointly-owned' ? (initialDraft?.owners || []) : [])
  );
  const [newJointOwner, setNewJointOwner] = useState<Partial<CollateralOwner>>({
    name: '',
    ownerType: 'Individual',
    idNumber: '',
    tin: '',
    phone: '',
    relationshipToBorrower: 'Shareholder',
    percentage: undefined,
  });

  // Asset Details (Page 4) — only identifiers/flags are set here; all descriptive
  // values are either entered by the maker or derived from the selected asset type.
  const [assetDetails, setAssetDetails] = useState<Partial<Collateral>>(() => ({
    description: initialDraft?.description || '',
    location: initialDraft?.location || '',
    locationRegion: initialDraft?.locationRegion || '',
    locationZone: initialDraft?.locationZone || '',
    locationCity: initialDraft?.locationCity || '',
    locationSubcity: initialDraft?.locationSubcity || '',
    locationWoreda: initialDraft?.locationWoreda || '',
    locationKebele: initialDraft?.locationKebele || '',
    locationAddress: initialDraft?.locationAddress || '',
    gpsCoordinates: initialDraft?.gpsCoordinates || '',
    propertyCertNumber: initialDraft?.propertyCertNumber || '',
    titleDeedNumber: initialDraft?.titleDeedNumber || '',
    lhcNumber: (initialDraft as any)?.lhcNumber || '',
    registrationNumber: initialDraft?.registrationNumber || '',
    tinNumber: initialDraft?.tinNumber || '',
    buildingType: initialDraft?.buildingType || '',
    buildingUse: initialDraft?.buildingUse || '',
    isUnderConstruction: initialDraft?.isUnderConstruction || false,
    constructionCompletionPct: initialDraft?.constructionCompletionPct || 0,
    constructionRemainingPct: initialDraft?.constructionRemainingPct || 0,
    constructionInspectionDate: initialDraft?.constructionInspectionDate || '',
    expectedCompletionDate: initialDraft?.expectedCompletionDate || '',
    engineeringReportDocId: initialDraft?.engineeringReportDocId || '',
    // Movables & Machineries
    vehicleType: initialDraft?.vehicleType || '',
    vehicleMake: initialDraft?.vehicleMake || '',
    vehicleModel: initialDraft?.vehicleModel || '',
    vehicleYear: initialDraft?.vehicleYear || 0,
    vehiclePlateNumber: initialDraft?.vehiclePlateNumber || '',
    vehicleChassisNumber: initialDraft?.vehicleChassisNumber || '',
    vehicleEngineNumber: initialDraft?.vehicleEngineNumber || '',
    machineryType: initialDraft?.machineryType || '',
    machineryManufacturer: initialDraft?.machineryManufacturer || '',
    machineryModel: initialDraft?.machineryModel || '',
    machinerySerialNo: initialDraft?.machinerySerialNo || '',
    machineryPurchaseDate: initialDraft?.machineryPurchaseDate || '',
    machineryOwnershipCertRef: initialDraft?.machineryOwnershipCertRef || '',
    machineryPurchaseDocRef: initialDraft?.machineryPurchaseDocRef || '',
    furnitureType: initialDraft?.furnitureType || '',
    furnitureQuantity: initialDraft?.furnitureQuantity || 0,
    // Financial Assets
    shareIssuer: initialDraft?.shareIssuer || '',
    shareType: initialDraft?.shareType || '',
    shareQuantity: initialDraft?.shareQuantity || 0,
    shareFaceValue: initialDraft?.shareFaceValue || 0,
    shareCertRef: initialDraft?.shareCertRef || '',
    billDrawer: initialDraft?.billDrawer || '',
    billDrawee: initialDraft?.billDrawee || '',
    billIssueDate: initialDraft?.billIssueDate || '',
    billMaturityDate: initialDraft?.billMaturityDate || '',
    billFaceValue: initialDraft?.billFaceValue || 0,
    billReference: initialDraft?.billReference || '',
    billPaymentPlace: initialDraft?.billPaymentPlace || '',
    blockedAccountNumber: initialDraft?.blockedAccountNumber || '',
    depositAmount: initialDraft?.depositAmount || 0,
    depositCurrency: initialDraft?.depositCurrency || '',
    depositMaturityDate: initialDraft?.depositMaturityDate || '',
    pledgeConfirmationRef: initialDraft?.pledgeConfirmationRef || '',
    treasuryBillSeries: initialDraft?.treasuryBillSeries || '',
    treasuryBillFaceValue: initialDraft?.treasuryBillFaceValue || 0,
    treasuryBillIssueDate: initialDraft?.treasuryBillIssueDate || '',
    treasuryBillMaturityDate: initialDraft?.treasuryBillMaturityDate || '',
    custodyAccountRef: initialDraft?.custodyAccountRef || '',
    // Agricultural / Other
    livestockTagNumber: initialDraft?.livestockTagNumber || '',
    livestockBreed: initialDraft?.livestockBreed || '',
    livestockQuantity: initialDraft?.livestockQuantity || 0,
    veterinaryHealthCertDate: initialDraft?.veterinaryHealthCertDate || '',
    farmCropType: initialDraft?.farmCropType || '',
    farmLandHoldingCert: initialDraft?.farmLandHoldingCert || '',
    farmQuantity: initialDraft?.farmQuantity || 0,
    farmStorageLocation: initialDraft?.farmStorageLocation || '',
    farmHarvestSeason: initialDraft?.farmHarvestSeason || '',
    warehouseReceiptNumber: initialDraft?.warehouseReceiptNumber || '',
    warehouseName: initialDraft?.warehouseName || '',
    warehouseCommodityType: initialDraft?.warehouseCommodityType || '',
    warehouseQuantity: initialDraft?.warehouseQuantity || 0,
    warehouseReceiptDate: initialDraft?.warehouseReceiptDate || '',
    warehouseExpiryDate: initialDraft?.warehouseExpiryDate || '',
    warehouseInspectionRef: initialDraft?.warehouseInspectionRef || '',
    ipRegistrationNumber: initialDraft?.ipRegistrationNumber || '',
    ipTitle: initialDraft?.ipTitle || '',
    ipType: initialDraft?.ipType || '',
    ipFilingDate: initialDraft?.ipFilingDate || '',
    ipRegistrationDate: initialDraft?.ipRegistrationDate || '',
    ipExpiryDate: initialDraft?.ipExpiryDate || '',
    ipAuthority: initialDraft?.ipAuthority || '',
    // Guarantees
    guarantorName: initialDraft?.guarantorName || '',
    guarantorCif: initialDraft?.guarantorCif || '',
    guarantorIdNumber: initialDraft?.guarantorIdNumber || '',
    guarantorTin: initialDraft?.guarantorTin || '',
    // Precious Metals
    preciousMetalType: initialDraft?.preciousMetalType || '',
    metalPurity: initialDraft?.metalPurity || '',
    metalWeightGrams: initialDraft?.metalWeightGrams || 0,
    custodyVaultRef: initialDraft?.custodyVaultRef || '',
    approvedValuatorName: initialDraft?.approvedValuatorName || '',
    guarantorContact: initialDraft?.guarantorContact || '',
    guarantorAddress: initialDraft?.guarantorAddress || '',
    guaranteeAgreementRef: initialDraft?.guaranteeAgreementRef || '',
    guaranteeAmount: initialDraft?.guaranteeAmount || 0,
    guaranteeEffectiveDate: initialDraft?.guaranteeEffectiveDate || '',
    guaranteeExpiryDate: initialDraft?.guaranteeExpiryDate || '',
    boardResolutionRef: initialDraft?.boardResolutionRef || '',
    // Coffee Sites & Land Use Rights
    coffeeSiteLocation: initialDraft?.coffeeSiteLocation || '',
    coffeeSiteCertRef: initialDraft?.coffeeSiteCertRef || '',
    landUseRightCertRef: initialDraft?.landUseRightCertRef || '',
    ...(draftState.assetDetails || {}),
  }));

  // Valuation (Page 5) — all monetary values are entered by the maker.
  const [estimatedValue, setEstimatedValue] = useState<number>(() => Number(draftState.estimatedValue ?? initialDraft?.estimatedValue ?? 0));
  const [estimatedValueSource, setEstimatedValueSource] = useState<string>(() => draftState.estimatedValueSource ?? initialDraft?.estimatedValueSource ?? '');
  const [bankAssessedValue, setBankAssessedValue] = useState<number>(() => Number(draftState.bankAssessedValue ?? initialDraft?.valuationAmount ?? 0));
  // Text state preserves pasted values such as "1,250,000" before parsing to a number.
  const [landValueInput, setLandValueInput] = useState<string>(() => {
    const val = draftState.landValue ?? initialDraft?.landValue;
    return val ? String(val) : '';
  });
  const [insuranceValue, setInsuranceValue] = useState<number>(() => Number(draftState.insuranceValue ?? initialDraft?.insuredAmount ?? 0));
  const [haircutPct, setHaircutPct] = useState<number>(() => Number(draftState.haircutPct ?? initialDraft?.haircut ?? 0));
  const [valuationDate, setValuationDate] = useState<string>(() => draftState.valuationDate || initialDraft?.valuationDate || '');
  const registrationDateIso = useMemo(() => {
    const raw = initialDraft?.makerDtStamp;
    if (raw && raw.trim().length >= 10 && /^\d{4}-\d{2}-\d{2}/.test(raw.trim())) {
      return raw.trim().slice(0, 10);
    }
    return new Date().toISOString().slice(0, 10);
  }, [initialDraft?.makerDtStamp]);
  const [valuationReportRef, setValuationReportRef] = useState<string>(() => draftState.valuationReportRef || '');
  const [valuatorOfficer, setValuatorOfficer] = useState<string>(() => draftState.valuatorOfficer || '');
  const [valuationReviewDate, setValuationReviewDate] = useState<string>(() => draftState.valuationReviewDate || '');

  const matchedTaxonomy = useMemo(
    () => findMatchingTaxonomy(taxonomies, selectedType, selectedCategory),
    [taxonomies, selectedType, selectedCategory]
  );

  const resolvedFieldProfile = useMemo(
    () => resolveCollateralFieldProfile(selectedType, selectedCategory, taxonomies),
    [selectedType, selectedCategory, taxonomies]
  );

  const showLandValuation = supportsLandValuationProfile(resolvedFieldProfile);
  const showUnderConstruction = supportsUnderConstructionProfile(resolvedFieldProfile);
  const isInsuranceRequiredByTaxonomy = matchedTaxonomy ? matchedTaxonomy.insuranceMandatory !== false : (
    resolvedFieldProfile !== 'CASH_EQUIVALENT' &&
    resolvedFieldProfile !== 'MARKETABLE_SHARE' &&
    resolvedFieldProfile !== 'GUARANTEE' &&
    resolvedFieldProfile !== 'CLEAN' &&
    resolvedFieldProfile !== 'LAND' &&
    resolvedFieldProfile !== 'INTELLECTUAL_PROPERTY'
  );

  const landValue = useMemo(
    () => (showLandValuation ? parseEtb(landValueInput) : 0),
    [landValueInput, showLandValuation]
  );

  // Net Collateral Value Calculation: Valuation Amount * (1 - Haircut / 100)
  const netCollateralValue = useMemo(() => {
    const val = Number(bankAssessedValue) || 0;
    const rawHc = Number(haircutPct) || 0;
    const hc = Math.max(0, Math.min(100, rawHc));
    return Math.round(val * (1.0 - hc / 100.0) * 100.0) / 100.0;
  }, [bankAssessedValue, haircutPct]);

  // Page 8 linking capacity includes the net security value plus the land/location value.
  const locationValue = landValue;
  const collateralValueForAllocation = useMemo(() => {
    return Math.round((netCollateralValue + locationValue) * 100.0) / 100.0;
  }, [netCollateralValue, locationValue]);

  // Security Rank (1st Degree taken by Dashen Bank vs 2nd Degree taken by another bank; secondary always means external).
  const [securityRank, setSecurityRank] = useState<'1st' | '2nd' | ''>(() => (draftState.securityRank as any) || (initialDraft?.collateralRank as any) || '');
  const isFirstDegreeInternal = false;
  const [firstDegreeCollateralId] = useState<string>('');
  const [firstDegreeHolderName, setFirstDegreeHolderName] = useState<string>(() => draftState.firstDegreeHolderName || initialDraft?.firstDegreeHolderName || '');
  const [firstDegreeFacilityRef, setFirstDegreeFacilityRef] = useState<string>(() => draftState.firstDegreeFacilityRef || initialDraft?.firstDegreeFacilityRef || '');
  const [firstDegreeOutstandingBalance, setFirstDegreeOutstandingBalance] = useState<number | undefined>(() => draftState.firstDegreeOutstandingBalance ?? initialDraft?.firstDegreeOutstandingBalance);
  const [firstDegreeBalanceAsOfDate, setFirstDegreeBalanceAsOfDate] = useState<string>(() => draftState.firstDegreeBalanceAsOfDate || initialDraft?.firstDegreeBalanceAsOfDate || '');
  const [registeredMortgageAmount, setRegisteredMortgageAmount] = useState<number | undefined>(() => draftState.registeredMortgageAmount ?? initialDraft?.registeredMortgageAmount);
  const [mortgageRegistrationNumber, setMortgageRegistrationNumber] = useState<string>(() => draftState.mortgageRegistrationNumber || initialDraft?.mortgageRegistrationNumber || '');
  const [mortgageRegistrationDate, setMortgageRegistrationDate] = useState<string>(() => draftState.mortgageRegistrationDate || initialDraft?.mortgageRegistrationDate || '');
  const [firstDegreePolicyNumber, setFirstDegreePolicyNumber] = useState<string>(() => draftState.firstDegreePolicyNumber || initialDraft?.firstDegreePolicyNumber || '');
  const [firstDegreeInsurer, setFirstDegreeInsurer] = useState<string>(() => draftState.firstDegreeInsurer || initialDraft?.firstDegreeInsurer || '');
  const [firstDegreePolicyExpiry, setFirstDegreePolicyExpiry] = useState<string>(() => draftState.firstDegreePolicyExpiry || initialDraft?.firstDegreePolicyExpiry || '');
  const [bankNotedAsSecondMortgagee, setBankNotedAsSecondMortgagee] = useState<boolean>(() => Boolean(draftState.bankNotedAsSecondMortgagee ?? initialDraft?.bankNotedAsSecondMortgagee));

  // Documents (Page 7)
  const [documentsList, setDocumentsList] = useState<WizardDocItem[]>(() => {
    if (!initialDraft) return [];
    const draftDocs = (initialDocuments || []).filter((d) => !String(d.remarks || '').includes('Supporting Document'));
    return draftDocs.map((d) => ({
      id: d.id,
      persistedDocId: d.id,
      name: d.name || d.type,
      type: d.type,
      fileName: d.fileName || d.name,
      fileSize: d.fileSize,
      mimeType: d.contentType,
      referenceNumber: d.dmsRef,
      documentDate: d.uploadDate || d.uploadedAt,
      expiryDate: d.expiryDate,
      issuingAuthority: '',
      remarks: d.remarks,
      verificationStatus: d.verificationStatus || 'Pending Verification',
      isMandatory: true,
    }));
  });
  const [supportingDocumentsList, setSupportingDocumentsList] = useState<SupportingDocItem[]>(() => {
    if (!initialDraft) return [];
    const extraDocs = (initialDocuments || []).filter((d) => String(d.remarks || '').includes('Supporting Document'));
    return extraDocs.map((d) => ({
      id: d.id,
      persistedDocId: d.id,
      name: d.name || d.type,
      type: d.type,
      fileName: d.fileName || d.name,
      fileSize: d.fileSize,
      mimeType: d.contentType,
      referenceNumber: d.dmsRef,
      documentDate: d.uploadDate || d.uploadedAt,
      expiryDate: d.expiryDate,
      issuingAuthority: '',
      remarks: d.remarks,
      verificationStatus: d.verificationStatus || 'Pending Verification',
    }));
  });
  const [pendingUpload, setPendingUpload] = useState<PendingDocumentUpload | null>(null);
  const [previewExistingAttachment, setPreviewExistingAttachment] = useState<PendingDocumentAttachment | null>(null);
  const [documentUploadError, setDocumentUploadError] = useState<string>('');
  const [supportingDocError, setSupportingDocError] = useState<string>('');
  const [showAddSupportingDocModal, setShowAddSupportingDocModal] = useState<boolean>(false);
  const [supportingDocForm, setSupportingDocForm] = useState<Partial<SupportingDocItem>>({
    name: '',
    type: 'Valuation Report',
    referenceNumber: '',
    documentDate: regDate,
    expiryDate: '',
    issuingAuthority: '',
    remarks: '',
    verificationStatus: 'Pending Verification',
  });

  // Facility Linkages & Allocations (Page 8)
  const [facilitySearchQuery, setFacilitySearchQuery] = useState<string>('');
  const [selectedFacilityIds, setSelectedFacilityIds] = useState<string[]>(() => {
    if (Array.isArray(draftState.selectedFacilityIds)) return draftState.selectedFacilityIds;
    return (initialLinks || []).map((l) => l.loanAccountId).filter(Boolean);
  });
  const [facilityAllocations, setFacilityAllocations] = useState<Record<string, number>>(() => {
    if (draftState.facilityAllocations && typeof draftState.facilityAllocations === 'object') {
      return draftState.facilityAllocations;
    }
    const map: Record<string, number> = {};
    (initialLinks || []).forEach((l) => {
      if (l.loanAccountId) map[l.loanAccountId] = Number(l.allocatedAmount || 0);
    });
    return map;
  });
  const [facilityLinkageTypes, setFacilityLinkageTypes] = useState<Record<string, string>>(() => {
    if (draftState.facilityLinkageTypes && typeof draftState.facilityLinkageTypes === 'object') {
      return draftState.facilityLinkageTypes;
    }
    const map: Record<string, string> = {};
    (initialLinks || []).forEach((l) => {
      if (l.loanAccountId) map[l.loanAccountId] = l.linkageType || 'Primary';
    });
    return map;
  });

  // Validation Results (Page 9)
  const [preValidationResult, setPreValidationResult] = useState<PolicyPreValidationResultDto | null>(null);
  const [isValidating, setIsValidating] = useState<boolean>(false);

  // Exception Request (Page 10)
  const [exceptionForm, setExceptionForm] = useState<{
    exceptionType: string;
    failedRequirement: string;
    reason: string;
    comments: string;
    validityDays: number;
    evidenceDocument: string;
    evidenceFileContent: string;
  }>({
    exceptionType: 'Missing Mandatory Document',
    failedRequirement: '',
    reason: '',
    comments: '',
    validityDays: 90,
    evidenceDocument: '',
    evidenceFileContent: '',
  });
  const [exceptionSubmitted, setExceptionSubmitted] = useState<boolean>(false);
  const [isSubmittingException, setIsSubmittingException] = useState<boolean>(false);
  const [exceptionMessage, setExceptionMessage] = useState<string>('');
  const [exceptionError, setExceptionError] = useState<string>('');
  const exceptionSubmitLockRef = useRef<boolean>(false);

  // Per-Requirement Exception Tracking (Page 7 & Page 11)
  const [collateralExceptions, setCollateralExceptions] = useState<{
    ruleId?: string;
    exceptionType?: string;
    failedRequirement: string;
    documentType: string;
    reason: string;
    comments?: string;
    validityDays?: number;
    evidenceDocument?: string;
  }[]>(() => (Array.isArray(draftState.collateralExceptions) ? draftState.collateralExceptions : []));
  const [activeModalException, setActiveModalException] = useState<{
    ruleId?: string;
    documentType: string;
    isEdit?: boolean;
  } | null>(null);
  const [modalExceptionReason, setModalExceptionReason] = useState<string>('');
  const [modalExceptionComments, setModalExceptionComments] = useState<string>('');
  const [modalExceptionDays, setModalExceptionDays] = useState<number>(30);
  const [modalExceptionEvidence, setModalExceptionEvidence] = useState<string>('');

  // Normalized document type matcher backed by canonical alias groups.
  const docTypeMatches = (ruleType?: string, actualType?: string): boolean => {
    const r = canonicalDocKey(ruleType);
    const a = canonicalDocKey(actualType);
    return !!r && !!a && r === a;
  };

  // Final Submission (Page 11)
  const [isSubmittingFinal, setIsSubmittingFinal] = useState<boolean>(false);
  const [showConfirmModal, setShowConfirmModal] = useState<boolean>(false);
  const [submissionResult, setSubmissionResult] = useState<any>(null);
  const [errorMessage, setErrorMessage] = useState<string>('');
  const finalSubmitLockRef = useRef<boolean>(false);
  const [searchedCustomers, setSearchedCustomers] = useState<Customer[]>([]);
  const [searchedFacilities, setSearchedFacilities] = useState<LoanAccount[]>([]);

  useEffect(() => {
    const q = (borrowerSearchQuery || tpCustomerSearchQuery || '').trim();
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
  }, [borrowerSearchQuery, tpCustomerSearchQuery]);

  useEffect(() => {
    const q = facilitySearchQuery.trim();
    if (q.length < 2) {
      setSearchedFacilities([]);
      return;
    }
    let cancelled = false;
    const timer = setTimeout(() => {
      cimsApi.getPagedFacilities(0, 50, q)
        .then((res) => { if (!cancelled) setSearchedFacilities(res?.content || []); })
        .catch(() => { });
    }, 250);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [facilitySearchQuery]);

  const mergedCustomers = useMemo(() => {
    const map = new Map<string, Customer>();
    [...customers, ...searchedCustomers].forEach((c) => {
      const k = c.id || c.cif;
      if (k && !map.has(k)) map.set(k, c);
    });
    return Array.from(map.values());
  }, [customers, searchedCustomers]);

  const mergedFacilities = useMemo(() => {
    const map = new Map<string, LoanAccount>();
    [...facilities, ...searchedFacilities].forEach((f) => {
      const k = f.id || f.loanReference;
      if (k && !map.has(k)) map.set(k, f);
    });
    return Array.from(map.values());
  }, [facilities, searchedFacilities]);

  // Selected Borrower Object
  const selectedBorrower = useMemo(() => {
    return mergedCustomers.find((c: Customer) => c.id === selectedBorrowerId || c.cif === selectedBorrowerId);
  }, [mergedCustomers, selectedBorrowerId]);

  // Selected Third-Party Owner Object (if existing customer)
  const selectedTpCustomer = useMemo(() => {
    return mergedCustomers.find((c: Customer) => c.id === tpSelectedCustomerId || c.cif === tpSelectedCustomerId);
  }, [mergedCustomers, tpSelectedCustomerId]);

  // Category catalog dynamically derived from Admin-configured Collateral Taxonomies for selectedType
  const availableCategories = useMemo(
    () => getDynamicCategoriesForType(taxonomies, selectedType),
    [selectedType, taxonomies]
  );

  // Ensure Collateral Category remains valid when Collateral Type changes
  useEffect(() => {
    if (availableCategories.length > 0 && !availableCategories.includes(selectedCategory)) {
      setSelectedCategory(availableCategories[0]);
    }
  }, [availableCategories, selectedCategory]);

  // Derive asset-class values cleanly from the resolved Admin Field Profile instead of
  // leaking unrelated fields across asset types.
  useEffect(() => {
    if (skipNextCategoryResetRef.current) {
      skipNextCategoryResetRef.current = false;
      return;
    }
    const propertyKeys: (keyof Collateral)[] = ['buildingType', 'buildingUse'];
    const vehicleKeys: (keyof Collateral)[] = ['vehicleType', 'vehicleMake', 'vehicleModel', 'vehicleYear', 'vehiclePlateNumber', 'vehicleChassisNumber', 'vehicleEngineNumber'];
    const machineryKeys: (keyof Collateral)[] = ['machineryType', 'machineryManufacturer', 'machineryModel', 'machinerySerialNo', 'machineryPurchaseDate', 'machineryOwnershipCertRef', 'machineryPurchaseDocRef'];
    const furnitureKeys: (keyof Collateral)[] = ['furnitureType', 'furnitureQuantity'];
    const financialKeys: (keyof Collateral)[] = ['shareIssuer', 'shareType', 'shareQuantity', 'shareFaceValue', 'shareCertRef', 'billDrawer', 'billDrawee', 'billIssueDate', 'billMaturityDate', 'billFaceValue', 'billReference', 'billPaymentPlace', 'blockedAccountNumber', 'depositAmount', 'depositCurrency', 'depositMaturityDate', 'pledgeConfirmationRef', 'treasuryBillSeries', 'treasuryBillFaceValue', 'treasuryBillIssueDate', 'treasuryBillMaturityDate', 'custodyAccountRef'];
    const agricultureKeys: (keyof Collateral)[] = ['livestockTagNumber', 'livestockBreed', 'livestockQuantity', 'veterinaryHealthCertDate', 'farmCropType', 'farmLandHoldingCert', 'farmQuantity', 'farmStorageLocation', 'farmHarvestSeason', 'warehouseReceiptNumber', 'warehouseName', 'warehouseCommodityType', 'warehouseQuantity', 'warehouseReceiptDate', 'warehouseExpiryDate', 'warehouseInspectionRef', 'ipRegistrationNumber', 'ipTitle', 'ipType', 'ipFilingDate', 'ipRegistrationDate', 'ipExpiryDate', 'ipAuthority'];
    const guaranteeKeys: (keyof Collateral)[] = ['guarantorName', 'guarantorCif', 'guarantorIdNumber', 'guarantorTin', 'guarantorContact', 'guarantorAddress', 'guaranteeAgreementRef', 'guaranteeAmount', 'guaranteeEffectiveDate', 'guaranteeExpiryDate', 'boardResolutionRef'];
    const preciousKeys: (keyof Collateral)[] = ['preciousMetalType', 'metalPurity', 'metalWeightGrams', 'custodyVaultRef', 'approvedValuatorName'];
    const coffeeKeys: (keyof Collateral)[] = ['coffeeSiteLocation', 'coffeeSiteCertRef', 'landUseRightCertRef'];

    const cleared: Partial<Collateral> = {};
    [...propertyKeys, ...vehicleKeys, ...machineryKeys, ...furnitureKeys, ...financialKeys, ...agricultureKeys, ...guaranteeKeys, ...preciousKeys, ...coffeeKeys]
      .forEach((key) => { (cleared as any)[key] = ''; });

    if (!supportsUnderConstructionProfile(resolvedFieldProfile)) {
      cleared.isUnderConstruction = false;
    }

    const isTangibleAsset =
      resolvedFieldProfile !== 'CASH_EQUIVALENT' &&
      resolvedFieldProfile !== 'MARKETABLE_SHARE' &&
      resolvedFieldProfile !== 'GUARANTEE' &&
      resolvedFieldProfile !== 'CLEAN' &&
      resolvedFieldProfile !== 'INTELLECTUAL_PROPERTY';

    const derived: Partial<Collateral> = {
      tangible: isTangibleAsset,
      chargeType:
        resolvedFieldProfile === 'GUARANTEE'
          ? 'Guarantee'
          : resolvedFieldProfile === 'CLEAN'
            ? 'Clean / Unsecured'
            : resolvedFieldProfile === 'BUILDING' || resolvedFieldProfile === 'LAND'
              ? 'Mortgage'
              : 'Pledge',
    };
    const catLower = selectedCategory.toLowerCase();

    if (resolvedFieldProfile === 'BUILDING') {
      derived.buildingType = catLower.includes('commercial') ? 'Commercial'
        : catLower.includes('residential') ? 'Residential'
          : catLower.includes('mixed') ? 'Mixed-use'
            : selectedCategory;
    } else if (resolvedFieldProfile === 'VEHICLE') {
      derived.vehicleType = selectedCategory;
    } else if (resolvedFieldProfile === 'MACHINERY' || resolvedFieldProfile === 'BUSINESS_MORTGAGE') {
      if (catLower.includes('furniture')) derived.furnitureType = selectedCategory;
      else derived.machineryType = selectedCategory;
    } else if (resolvedFieldProfile === 'MARKETABLE_SHARE') {
      if (catLower.includes('government') || catLower.includes('treasury')) derived.treasuryBillSeries = selectedCategory;
      else derived.shareType = selectedCategory;
    } else if (resolvedFieldProfile === 'CASH_EQUIVALENT') {
      derived.depositCurrency = 'ETB';
    } else if (resolvedFieldProfile === 'PRECIOUS_METAL') {
      derived.preciousMetalType = selectedCategory;
    } else if (resolvedFieldProfile === 'INVENTORY') {
      derived.warehouseCommodityType = selectedCategory;
    } else if (resolvedFieldProfile === 'LIVESTOCK') {
      derived.livestockBreed = selectedCategory;
    } else if (resolvedFieldProfile === 'FARM_PRODUCT') {
      derived.farmCropType = selectedCategory;
    } else if (resolvedFieldProfile === 'WAREHOUSE_RECEIPT') {
      derived.warehouseCommodityType = selectedCategory;
    } else if (resolvedFieldProfile === 'INTELLECTUAL_PROPERTY') {
      derived.ipType = selectedCategory;
    } else if (resolvedFieldProfile === 'GUARANTEE') {
      derived.guaranteeAgreementRef = '';
    }

    setAssetDetails((prev) => ({ ...prev, ...cleared, ...derived }));
  }, [selectedType, selectedCategory, resolvedFieldProfile]);

  // Build Dynamic Document Checklist exclusively from Admin-Configured Mandatory Rules (Directive 1)
  const dynamicDocumentChecklist = useMemo(() => {
    const isTp = ownershipType === 'Third-party-owned';
    const dedupedRules = resolveApplicableMandatoryDocumentRules(effectiveMandatoryDocRules, {
      category: selectedType,
      subtype: selectedCategory,
      segment: selectedSegment,
      ownershipType,
      isUnderConstruction: !!assetDetails.isUnderConstruction,
      isSecondDegree: securityRank === '2nd',
      propertyCertNumber: assetDetails.propertyCertNumber,
    });

    const seenKeys = new Set(
      dedupedRules.map((rule) => (canonicalDocKey(rule.documentType) || rule.documentType || '').toLowerCase().trim())
    );
    const rulesWithThirdParty = [...dedupedRules];
    if (isTp && !seenKeys.has('third-party-consent')) {
      rulesWithThirdParty.push({
        id: 'RULE-THIRDPARTY-CONSENT-AUTO',
        collateralCategory: selectedType || 'All Types',
        collateralSubtype: selectedCategory || 'All Categories',
        collateralType: selectedType || 'All Types',
        segment: 'All Segments',
        ownershipCondition: 'Third-party-owned',
        documentType: 'Third-Party Consent and Pledge Agreement / Letter of Consent',
        mandatory: true,
        exceptionAllowed: true,
      } as MandatoryDocumentRule);
    }

    return rulesWithThirdParty.map((rule) => ({
      name: rule.documentType,
      type: rule.documentType,
      isMandatory: rule.mandatory !== false,
      reason: rule.applicabilityCondition || rule.collateralCategory || 'Admin Mandatory Document Policy',
      ruleId: rule.id,
      exceptionAllowed: rule.exceptionAllowed !== false,
    }));
  }, [
    effectiveMandatoryDocRules,
    selectedType,
    selectedCategory,
    selectedSegment,
    assetDetails.isUnderConstruction,
    assetDetails.propertyCertNumber,
    ownershipType,
    securityRank,
  ]);

  // Synchronize documentsList when dynamic checklist changes
  useEffect(() => {
    setDocumentsList((prev) => {
      const existingMap = new Map(prev.map((d) => [canonicalDocKey(d.type) || d.type.toLowerCase(), d]));

      const updated: WizardDocItem[] = dynamicDocumentChecklist.map((item, idx) => {
        const existing = existingMap.get(canonicalDocKey(item.type) || item.type.toLowerCase());
        if (existing) {
          return {
            ...existing,
            name: item.name,
            remarks: item.reason,
            isMandatory: item.isMandatory,
            ruleId: item.ruleId,
            exceptionAllowed: item.exceptionAllowed,
          };
        }
        return {
          id: `doc-wiz-${Math.floor(10000 + Math.random() * 90000)}-${idx}`,
          name: item.name,
          type: item.type,
          referenceNumber: '',
          documentDate: regDate,
          expiryDate: '',
          issuingAuthority: '',
          remarks: item.reason,
          verificationStatus: 'Not Uploaded',
          isMandatory: item.isMandatory,
          ruleId: item.ruleId,
          exceptionAllowed: item.exceptionAllowed,
        };
      });

      // Preserve any custom user-added documents that have content
      prev
        .filter(
          (d) =>
            !dynamicDocumentChecklist.some((item) => docTypeMatches(item.type, d.type)) &&
            (d.fileName || d.fileContent)
        )
        .forEach((customDoc) => updated.push(customDoc));

      return updated;
    });
  }, [dynamicDocumentChecklist, regDate]);

  // Filter CBS loans for borrower
  const eligibleLoans = useMemo(() => {
    if (!selectedBorrowerId) return [];
    return mergedFacilities.filter((l: LoanAccount) => {
      const matchCust =
        l.customerId === selectedBorrowerId ||
        (selectedBorrower && l.customerId === selectedBorrower.cif) ||
        (selectedBorrower && l.customerId === selectedBorrower.id);
      if (!matchCust) return false;
      if (!facilitySearchQuery) return true;
      const q = facilitySearchQuery.toLowerCase();
      return (
        l.loanReference.toLowerCase().includes(q) ||
        (l.facilityType && l.facilityType.toLowerCase().includes(q))
      );
    });
  }, [mergedFacilities, selectedBorrowerId, selectedBorrower, facilitySearchQuery]);

  // Total allocated security amount
  const totalAllocated = useMemo(() => {
    return Object.values(facilityAllocations).reduce((sum, val) => sum + (Number(val) || 0), 0);
  }, [facilityAllocations]);

  const remainingCapacity = useMemo(() => {
    return Math.max(0, collateralValueForAllocation - totalAllocated);
  }, [collateralValueForAllocation, totalAllocated]);

  const isAllocationOverflow = useMemo(() => {
    return totalAllocated > collateralValueForAllocation + 0.01;
  }, [totalAllocated, collateralValueForAllocation]);

  // Construct Final Collateral Payload
  const buildCollateralPayload = (statusToSet: string): Collateral => {
    // Owners list
    const owners: CollateralOwner[] = [];
    if (ownershipType === 'Borrower-owned' && selectedBorrower) {
      owners.push({
        id: `own-${regCode}-borrower`,
        collateralId: regCode,
        name: selectedBorrower.name,
        ownershipType: 'Borrower-owned',
        ownerType: selectedBorrower.customerType || 'Corporate',
        phone: selectedBorrower.phone || '+251911000000',
        relationship: 'Borrower',
        relationshipToBorrower: 'Borrower',
        percentage: 100,
        verificationStatus: 'Recorded',
        makerId: currentUser.username,
      });
    } else if (ownershipType === 'Third-party-owned') {
      if (tpIsExistingCustomer && selectedTpCustomer) {
        owners.push({
          id: `own-${regCode}-tp-cbs`,
          collateralId: regCode,
          name: selectedTpCustomer.name,
          ownershipType: 'Third-party-owned',
          ownerType: selectedTpCustomer.customerType || 'Individual',
          phone: selectedTpCustomer.phone || '+251911000000',
          idNumber: selectedTpCustomer.nationalId || selectedTpCustomer.businessRegNo || '',
          tin: selectedTpCustomer.taxIdNo || '',
          relationship: tpOwnerForm.relationshipToBorrower,
          relationshipToBorrower: tpOwnerForm.relationshipToBorrower,
          relationshipDescription: tpOwnerForm.relationshipDescription,
          percentage: 100,
          consentInfo: 'Signed Tripartite Collateral Pledge',
          verificationStatus: 'Recorded',
          makerId: currentUser.username,
        });
      } else {
        owners.push({
          id: `own-${regCode}-tp-manual`,
          collateralId: regCode,
          name: tpOwnerForm.name || 'Third-Party Asset Owner',
          ownershipType: 'Third-party-owned',
          ownerType: tpOwnerForm.ownerType,
          phone: tpOwnerForm.phone || '+251911000000',
          idNumber: tpOwnerForm.idNumber,
          businessRegNo: tpOwnerForm.businessRegNo,
          tin: tpOwnerForm.tin,
          relationship: tpOwnerForm.relationshipToBorrower,
          relationshipToBorrower: tpOwnerForm.relationshipToBorrower,
          relationshipDescription: tpOwnerForm.relationshipDescription,
          percentage: tpOwnerForm.percentage || 100,
          consentInfo: 'Signed Notarized Third-Party Consent',
          verificationStatus: 'Recorded',
          makerId: currentUser.username,
        });
      }
    } else if (ownershipType === 'Jointly-owned') {
      jointOwners.forEach((jo, idx) => {
        owners.push({
          ...jo,
          id: jo.id || `own-${regCode}-joint-${idx + 1}`,
          collateralId: regCode,
          makerId: currentUser.username,
          verificationStatus: 'Recorded',
        });
      });
    }

    const normalizedCodeId = regCode.trim().toLowerCase();
    const resolvedCollateralId = draftCollateralId || (normalizedCodeId.startsWith('col-') ? normalizedCodeId : `col-${normalizedCodeId}`);
    const draftPayloadJson = statusToSet === 'Draft'
      ? JSON.stringify({
        currentStep,
        regCode,
        regDate,
        selectedBranch,
        selectedSegment,
        selectedType,
        selectedCategory,
        selectedBorrowerId,
        ownershipType,
        tpIsExistingCustomer,
        tpSelectedCustomerId,
        tpOwnerForm,
        jointOwners,
        assetDetails,
        estimatedValue,
        estimatedValueSource,
        bankAssessedValue,
        landValue,
        insuranceValue,
        haircutPct,
        valuationDate,
        valuationReportRef,
        valuatorOfficer,
        valuationReviewDate,
        securityRank,
        isFirstDegreeInternal,
        firstDegreeCollateralId,
        firstDegreeHolderName,
        firstDegreeFacilityRef,
        firstDegreeOutstandingBalance,
        firstDegreeBalanceAsOfDate,
        registeredMortgageAmount,
        mortgageRegistrationNumber,
        mortgageRegistrationDate,
        firstDegreePolicyNumber,
        firstDegreeInsurer,
        firstDegreePolicyExpiry,
        bankNotedAsSecondMortgagee,
        selectedFacilityIds,
        facilityAllocations,
        facilityLinkageTypes,
        collateralExceptions,
        requiresEsgReview,
      })
      : undefined;

    return {
      id: resolvedCollateralId,
      code: regCode,
      type: selectedType,
      category: selectedCategory,
      description: assetDetails.description || `${selectedCategory} (${selectedType}) secured under ${regCode}`,
      customerId: selectedBorrower ? (selectedBorrower.id || selectedBorrower.cif) : '',
      branch: selectedBranch,
      owningSegment: selectedSegment as any,
      currency: 'ETB',
      status: statusToSet,
      ownerType: ownershipType,
      tangible:
        resolvedFieldProfile !== 'CASH_EQUIVALENT' &&
        resolvedFieldProfile !== 'MARKETABLE_SHARE' &&
        resolvedFieldProfile !== 'GUARANTEE' &&
        resolvedFieldProfile !== 'CLEAN' &&
        resolvedFieldProfile !== 'INTELLECTUAL_PROPERTY',
      secured: true,
      chargeType:
        resolvedFieldProfile === 'GUARANTEE'
          ? 'Guarantee'
          : resolvedFieldProfile === 'CLEAN'
            ? 'Clean / Unsecured'
            : resolvedFieldProfile === 'BUILDING' || resolvedFieldProfile === 'LAND'
              ? 'Mortgage'
              : 'Pledge',
      valuationAmount: bankAssessedValue,
      haircut: haircutPct,
      nsv: netCollateralValue,
      limitContribution: collateralValueForAllocation,
      valuationDate: valuationDate,
      valuationMethod: 'Bank Approved Independent Valuation',
      insuredAmount: insuranceValue,
      netInsuranceCoveragePct: bankAssessedValue > 0 ? (insuranceValue / bankAssessedValue) * 100 : 0,
      insuranceStatus: insuranceValue >= bankAssessedValue ? 'Adequately Insured' : 'Underinsured',
      verificationStatus: statusToSet === 'Draft' ? 'Pending' : 'Recorded',
      makerId: currentUser.username,
      makerDtStamp: new Date().toISOString(),
      recordStat: 'U',
      authStat: 'U',
      owners: owners,
      // Valuation fields
      estimatedValue: estimatedValue,
      estimatedValueSource: estimatedValueSource,
      insurableValue: bankAssessedValue,
      landValue,
      locationValue,
      // Security rank fields
      collateralRank: securityRank,
      isFirstDegreeInternal: isFirstDegreeInternal,
      firstDegreeCollateralId: firstDegreeCollateralId,
      firstDegreeHolderName: firstDegreeHolderName,
      firstDegreeFacilityRef: firstDegreeFacilityRef,
      firstDegreeOutstandingBalance: firstDegreeOutstandingBalance || 0,
      firstDegreeBalanceAsOfDate: firstDegreeBalanceAsOfDate,
      registeredMortgageAmount: registeredMortgageAmount || 0,
      mortgageRegistrationNumber: mortgageRegistrationNumber,
      mortgageRegistrationDate: mortgageRegistrationDate,
      firstDegreePolicyNumber: firstDegreePolicyNumber,
      firstDegreeInsurer: firstDegreeInsurer,
      firstDegreePolicyExpiry: firstDegreePolicyExpiry,
      bankNotedAsSecondMortgagee: bankNotedAsSecondMortgagee,
      identifierSource: 'CIMS_WIZARD',
      draftPayloadJson,
      requiresEsgReview,
      // Asset details
      ...assetDetails,
    };
  };

  // Convert wizard documents for backend DMS payload
  const buildDocumentsPayload = () => {
    const mandatoryPayload = documentsList
      .filter((d) => !!d.fileContent || !!d.persistedDocId || !!d.fileName)
      .map((d) => ({
        id: d.persistedDocId || undefined,
        name: d.name,
        type: d.type,
        docName: d.name,
        docType: d.type,
        fileName: d.fileName || d.name || d.type,
        fileContent: d.fileContent,
        fileSize: d.fileSize || 0,
        referenceNumber: d.referenceNumber,
        expiryDate: d.expiryDate,
        remarks: d.remarks,
        verificationStatus: d.verificationStatus || 'Pending Verification',
      }));

    const supportingPayload = supportingDocumentsList
      .filter((d) => !!d.fileContent || !!d.persistedDocId || !!d.fileName)
      .map((d) => ({
        id: d.persistedDocId || undefined,
        name: d.name,
        type: d.type,
        docName: d.name,
        docType: d.type,
        fileName: d.fileName || d.name || d.type,
        fileContent: d.fileContent,
        fileSize: d.fileSize || 0,
        referenceNumber: d.referenceNumber,
        expiryDate: d.expiryDate,
        remarks: d.remarks || 'Supporting Document — Not a Mandatory Rule',
        verificationStatus: d.verificationStatus || 'Pending Verification',
      }));

    return [...mandatoryPayload, ...supportingPayload];
  };

  // Convert allocations for backend payload
  const buildAllocationsPayload = () => {
    const hasExistingPrimary = (initialLinks || []).some(
      (l) => l.status && !['Draft', 'Rejected', 'Released', 'Historical', 'Ended', 'Cancelled'].includes(l.status)
    );
    return selectedFacilityIds.map((facId, idx) => ({
      facilityId: facId,
      loanAccountId: facId,
      allocatedAmount: facilityAllocations[facId] || 0,
      linkageType: !hasExistingPrimary && idx === 0 ? 'Primary' : 'Secondary',
    }));
  };

  // Run Pre-Validation (Page 9)
  const runPreValidation = async () => {
    setIsValidating(true);
    setErrorMessage('');
    if (haircutPct < 0 || haircutPct > 100 || Number.isNaN(Number(haircutPct))) {
      dispatchInAppToast('Haircut percentage must be between 0% and 100%.', 'warning', 'Invalid Haircut');
      return;
    }
    if (valuationDate && valuationDate.slice(0, 10) > registrationDateIso) {
      dispatchInAppToast(`Valuation date (${valuationDate.slice(0, 10)}) cannot be later than collateral registration date (${registrationDateIso}).`, 'warning', 'Invalid Valuation Date');
      return;
    }
    try {
      const colPayload = buildCollateralPayload(regStatus);
      const docsPayload = buildDocumentsPayload();
      const allocsPayload = buildAllocationsPayload();
      const ownersPayload = colPayload.owners?.map((o: CollateralOwner) => ({
        name: o.name,
        ownerType: o.ownerType,
        idNumber: o.idNumber,
        businessRegistrationNumber: o.businessRegNo,
        tin: o.tin,
        relationshipToBorrower: o.relationshipToBorrower || o.relationship,
        percentage: o.percentage,
        status: 'Active',
      })) || [];

      const res = await authenticatedFetch('/api/collateral/pre-validate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          collateral: colPayload,
          documents: docsPayload,
          allocations: allocsPayload,
          owners: ownersPayload,
          exceptions: collateralExceptions,
        }),
      });

      const valResult = await parseJsonResponse<PolicyPreValidationResultDto>(res, 'Validation request failed');
      setPreValidationResult(valResult);

      // Auto-populate exception target if there are overrideable failures
      const firstOverrideable = valResult.checks?.find((c: ValidationCheckItemDto) => !c.passed && c.overrideable);
      if (firstOverrideable) {
        setExceptionForm((prev) => ({
          ...prev,
          exceptionType: firstOverrideable.exceptionType || 'Missing Mandatory Document',
          failedRequirement: firstOverrideable.failedRequirement || firstOverrideable.exceptionTarget || firstOverrideable.ruleName || firstOverrideable.name || 'Missing Requirement',
        }));
      }
    } catch (err: any) {
      setErrorMessage(err.message || 'Validation request failed');
    } finally {
      setIsValidating(false);
    }
  };

  // Submit Exception Request (Page 10) using the authenticated backend identity
  // and the Admin-configured approver. No client-side task ID fallback.
  const handleSubmitException = async () => {
    if (!canSubmitWizard) {
      setExceptionError('Your account is not authorized to request collateral exceptions.');
      return;
    }
    if (exceptionSubmitLockRef.current || isSubmittingException || exceptionSubmitted) return;
    if (!exceptionForm.reason.trim()) {
      setExceptionError('Business justification / reason is mandatory when requesting an exception.');
      return;
    }
    if (!exceptionForm.comments.trim()) {
      setExceptionError('Risk mitigation comments / remarks are mandatory.');
      return;
    }

    if (haircutPct < 0 || haircutPct > 100 || Number.isNaN(Number(haircutPct))) {
      const msg = `Haircut Rule Violation: Haircut percentage (${haircutPct}%) must be between 0% and 100%.`;
      setExceptionError(msg);
      dispatchInAppToast(msg, 'warning', 'Invalid Haircut');
      return;
    }
    if (valuationDate && valuationDate.slice(0, 10) > registrationDateIso) {
      const msg = `Valuation Date Rule Violation: Valuation date (${valuationDate.slice(0, 10)}) cannot be later than collateral registration date (${registrationDateIso}).`;
      setExceptionError(msg);
      dispatchInAppToast(msg, 'warning', 'Invalid Valuation Date');
      return;
    }

    exceptionSubmitLockRef.current = true;
    setIsSubmittingException(true);
    setExceptionMessage('');
    setExceptionError('');
    try {
      const colPayload = buildCollateralPayload('Pending Exception Approval');
      const docsPayload = buildDocumentsPayload();
      const allocsPayload = buildAllocationsPayload();
      const payload: EntryTimeExceptionRequest = {
        exceptionType: exceptionForm.exceptionType,
        failedRequirement: exceptionForm.failedRequirement || exceptionForm.exceptionType,
        reason: exceptionForm.reason.trim(),
        comments: exceptionForm.comments.trim(),
        entityType: 'Collateral',
        entityId: colPayload.id,
        customerId: colPayload.customerId,
        severity: 'HIGH',
        collateral: colPayload,
        documents: docsPayload,
        allocations: allocsPayload,
      };

      const response = await cimsApi.submitCollateralExceptionRequest(payload);
      const savedCol = (response as any)?.collateral || {
        ...colPayload,
        id: response?.collateralId || colPayload.id,
        status: 'Pending Exception Approval',
      };
      setRegStatus('Pending Exception Approval');
      setExceptionSubmitted(true);
      setSubmissionResult(response);
      setExceptionMessage(
        response.workflowTaskId
          ? `Exception requested successfully and routed to the configured approver (Task: ${response.workflowTaskId}).`
          : 'Exception requested successfully and routed to the configured approver.'
      );
      dispatchInAppToast(
        response.workflowTaskId
          ? `Collateral exception submitted for approval (Task: ${response.workflowTaskId}).`
          : 'Collateral exception submitted for approval.',
        'success',
        'Exception Submitted'
      );
      onSuccess(savedCol, true);
    } catch (err: any) {
      setExceptionError(err?.message || 'Failed to submit exception request');
      exceptionSubmitLockRef.current = false;
    } finally {
      setIsSubmittingException(false);
    }
  };

  // Save Draft Collateral
  const handleSaveDraft = async () => {
    if (!canSubmitWizard) {
      setErrorMessage('Your account is not authorized to save collateral drafts.');
      return;
    }
    if (submissionResult || exceptionSubmitted || regStatus === 'Pending Exception Approval' || regStatus === 'Pending Approval') {
      dispatchInAppToast('Records already submitted for approval or exception cannot be saved as drafts.', 'warning', 'Draft Save Not Allowed');
      return;
    }
    if (haircutPct < 0 || haircutPct > 100 || Number.isNaN(Number(haircutPct))) {
      dispatchInAppToast('Haircut percentage must be between 0% and 100%.', 'warning', 'Invalid Haircut');
      return;
    }
    if (valuationDate && valuationDate.slice(0, 10) > registrationDateIso) {
      dispatchInAppToast(`Valuation date (${valuationDate.slice(0, 10)}) cannot be later than collateral registration date (${registrationDateIso}).`, 'warning', 'Invalid Valuation Date');
      return;
    }
    try {
      const colPayload = buildCollateralPayload('Draft');
      const docsPayload = buildDocumentsPayload();
      const allocsPayload = buildAllocationsPayload();

      const res = await authenticatedFetch(`/api/collateral/register-with-allocations?userId=${encodeURIComponent(currentUser.username)}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          collateral: colPayload,
          documents: docsPayload,
          allocations: allocsPayload,
          exceptions: collateralExceptions,
          isDraft: true,
        }),
      });

      const data = await parseJsonResponse(res, 'Failed to save draft');

      if (data.collateral?.id) {
        setDraftCollateralId(data.collateral.id);
      }
      if (Array.isArray(data.documents)) {
        const persistedByType = new Map<string, any>();
        data.documents.forEach((doc: any) => {
          persistedByType.set(`${String(doc.type || '').toLowerCase()}::${String(doc.fileName || '').toLowerCase()}`, doc);
        });
        setDocumentsList((prev) => prev.map((d) => {
          const hit = persistedByType.get(`${String(d.type || '').toLowerCase()}::${String(d.fileName || '').toLowerCase()}`);
          return hit ? { ...d, persistedDocId: hit.id, fileContent: undefined } : d;
        }));
        setSupportingDocumentsList((prev) => prev.map((d) => {
          const hit = persistedByType.get(`${String(d.type || '').toLowerCase()}::${String(d.fileName || '').toLowerCase()}`);
          return hit ? { ...d, persistedDocId: hit.id, fileContent: undefined } : d;
        }));
      }

      dispatchInAppToast(`Collateral Draft saved successfully with reference: ${colPayload.code}`, 'success', 'Draft Saved');
      setRegStatus('Draft');
      cimsApi.invalidateState();
      if (onDraftSaved && data.collateral) {
        await onDraftSaved(data.collateral);
      }
    } catch (err: any) {
      dispatchInAppToast(err.message || 'Error saving collateral draft', 'error', 'Draft Save Error');
    }
  };

  // Submit Final Registration (Page 11). The backend record is created exactly once.
  const handleFinalSubmit = async () => {
    if (!canSubmitWizard) {
      setErrorMessage('Your account is not authorized to submit collateral registrations.');
      return;
    }
    if (finalSubmitLockRef.current || isSubmittingFinal || submissionResult) return;
    if (haircutPct < 0 || haircutPct > 100 || Number.isNaN(Number(haircutPct))) {
      const msg = `Haircut Rule Violation: Haircut percentage (${haircutPct}%) must be between 0% and 100%.`;
      setErrorMessage(msg);
      dispatchInAppToast(msg, 'warning', 'Invalid Haircut');
      return;
    }
    if (valuationDate && valuationDate.slice(0, 10) > registrationDateIso) {
      const msg = `Valuation Date Rule Violation: Valuation date (${valuationDate.slice(0, 10)}) cannot be later than collateral registration date (${registrationDateIso}).`;
      setErrorMessage(msg);
      dispatchInAppToast(msg, 'warning', 'Invalid Valuation Date');
      return;
    }
    finalSubmitLockRef.current = true;
    setIsSubmittingFinal(true);
    setErrorMessage('');
    try {
      const targetStatus = collateralExceptions.length > 0 ? 'Pending Exception Approval' : 'Pending Approval';
      const colPayload = buildCollateralPayload(targetStatus);
      const docsPayload = buildDocumentsPayload();
      const allocsPayload = buildAllocationsPayload();

      const res = await authenticatedFetch(`/api/collateral/register-with-allocations?userId=${encodeURIComponent(currentUser.username)}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          collateral: colPayload,
          documents: docsPayload,
          allocations: allocsPayload,
          exceptions: collateralExceptions,
          isDraft: false,
        }),
      });

      const data = await parseJsonResponse(res, 'Registration failed');

      setRegStatus(targetStatus);
      setSubmissionResult(data);
      setShowConfirmModal(false);
      cimsApi.invalidateState();
      if (data.collateral) {
        // The wizard already persisted the record; notify once and close the
        // entire registration flow, then land on the refreshed collateral list.
        onSuccess(data.collateral, true);
      } else {
        onClose();
      }
    } catch (err: any) {
      finalSubmitLockRef.current = false;
      setErrorMessage(err.message || 'Submission failed');
    } finally {
      setIsSubmittingFinal(false);
    }
  };

  // Section A: select a real file and hold it for preview/confirm before attaching.
  const handleDocumentFileChange = (docIndex: number, e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;

    setDocumentUploadError('');
    if (!canSubmitWizard) {
      setDocumentUploadError('Your account is read-only and cannot attach documents.');
      return;
    }
    if (!isSupportedDocumentFile(file)) {
      setDocumentUploadError(`Unsupported format "${file.name}". Supported formats: PDF, PNG, JPG, JPEG, TIFF.`);
      return;
    }

    const reader = new FileReader();
    reader.onload = () => {
      const base64 = (reader.result as string).split(',')[1] || '';
      const existing = [
        ...documentsList.filter((_, idx) => idx !== docIndex),
        ...supportingDocumentsList,
      ];
      if (isDuplicateUpload(existing, file.name, file.size, base64)) {
        setDocumentUploadError(`"${file.name}" is already attached to this registration. Remove the existing copy before replacing it.`);
        return;
      }
      setPendingUpload({
        docIndex,
        fileName: file.name,
        fileSize: file.size,
        fileContent: base64,
        mimeType: file.type || 'application/octet-stream',
      });
    };
    reader.onerror = () => setDocumentUploadError('The selected file could not be read. Please try again.');
    reader.readAsDataURL(file);
  };

  const confirmPendingUpload = () => {
    if (!pendingUpload || !canSubmitWizard) return;
    const { docIndex, fileName, fileSize, fileContent, mimeType } = pendingUpload;
    setDocumentsList((prev) => {
      const copy = [...prev];
      if (!copy[docIndex]) return prev;
      copy[docIndex] = {
        ...copy[docIndex],
        persistedDocId: undefined,
        fileName,
        fileSize,
        fileContent,
        mimeType,
        verificationStatus: 'Pending Verification',
      };
      return copy;
    });
    setPendingUpload(null);
    setDocumentUploadError('');
  };

  const removeMandatoryFile = (docIndex: number) => {
    setDocumentsList((prev) => prev.map((doc, idx) => idx === docIndex
      ? {
        ...doc,
        persistedDocId: undefined,
        fileName: undefined,
        fileSize: undefined,
        fileContent: undefined,
        mimeType: undefined,
        verificationStatus: 'Not Uploaded',
      }
      : doc));
    setDocumentUploadError('');
  };

  // Run validation automatically when arriving at Step 3 (Validation & Submit)
  useEffect(() => {
    if (currentStep === 3) {
      runPreValidation();
    }
  }, [currentStep]);

  return (
    <div className="fixed inset-0 bg-[#00205B]/70 backdrop-blur-xs flex items-center justify-center z-50 p-4">
      <div className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-5xl w-full max-h-[95vh] flex flex-col overflow-hidden text-xs">
        {/* Modal Top Header */}
        <div className="px-5 py-3.5 bg-gradient-to-r from-[#00205B] to-[#0E284E] text-white flex justify-between items-center border-b border-[#00205B]">
          <div className="flex items-center gap-3">
            <div className="p-2 bg-white/10 rounded-lg shadow-inner border border-white/15">
              <Building className="w-5 h-5 text-[#D48806]" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h3 className="text-sm font-bold tracking-tight">Collateral Registration</h3>
                <span className="px-2 py-0.5 rounded text-[10px] font-mono bg-black/30 text-slate-200 border border-white/20">
                  {regCode}
                </span>
                <span className="px-2 py-0.5 rounded text-[10px] font-semibold bg-[#D48806]/20 text-[#D48806] border border-[#D48806]/40">
                  {regStatus}
                </span>
              </div>
              <p className="text-[11px] text-slate-300">
                Step {currentStep} of 3: Collateral Registration &amp; Four-Eyes Dual Control
              </p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="text-slate-300 hover:text-white px-2 py-1 rounded hover:bg-white/10 transition"
          >
            ✕
          </button>
        </div>

        {/* 3-Step Clean Navigation Stepper */}
        <div className="grid grid-cols-3 bg-slate-50 border-b border-slate-200 text-xs font-semibold divide-x divide-slate-200 select-none">
          {[
            { step: 1, label: '1. Borrower, Asset & Valuation', sub: 'Borrower, owner, asset details & rank' },
            { step: 2, label: '2. Facilities & Documents', sub: 'Facility allocation & required uploads' },
            { step: 3, label: '3. Validation & Submit', sub: 'Policy checks, exceptions & review' },
          ].map((s) => (
            <button
              key={s.step}
              type="button"
              onClick={() => {
                if (s.step > 1 && !selectedBorrowerId) {
                  dispatchInAppToast('Please select a borrower first.', 'warning', 'Selection Required');
                  return;
                }
                setCurrentStep(s.step);
              }}
              className={`py-3 px-4 text-left transition-all flex items-center gap-3 ${currentStep === s.step
                ? 'bg-white text-[#00205B] font-bold shadow-xs border-b-2 border-[#D48806]'
                : currentStep > s.step
                  ? 'text-[#00205B] hover:bg-slate-100/80 font-semibold'
                  : 'text-slate-500 hover:bg-slate-100/50'
                }`}
            >
              <span className={`w-6 h-6 rounded-full flex items-center justify-center text-[11px] font-bold shrink-0 ${currentStep === s.step
                ? 'bg-[#00205B] text-white'
                : currentStep > s.step
                  ? 'bg-emerald-600 text-white'
                  : 'bg-slate-200 text-slate-600'
                }`}>
                {currentStep > s.step ? '✓' : s.step}
              </span>
              <div className="min-w-0">
                <div className="truncate">{s.label}</div>
                <div className="text-[10px] font-normal text-slate-500 truncate">{s.sub}</div>
              </div>
            </button>
          ))}
        </div>

        {/* Wizard Main Content Area */}
        <div className="p-6 space-y-6 max-h-[72vh] overflow-y-auto bg-slate-50/50">
          {errorMessage && (
            <div className="p-3 bg-red-50 border border-red-200 rounded text-red-700 flex items-center gap-2">
              <AlertTriangle className="w-4 h-4 shrink-0 text-red-600" />
              <span>{errorMessage}</span>
            </div>
          )}

          {!canSubmitWizard && (
            <div className="p-3 bg-amber-50 border border-amber-200 rounded text-amber-900 flex items-center gap-2">
              <Lock className="w-4 h-4 shrink-0 text-amber-600" />
              <span className="text-[11px]">
                {isReadOnly
                  ? 'Your audit/read-only account cannot save drafts, attach documents, request exceptions or submit registrations.'
                  : 'Your account is not authorized to create collateral registrations.'}
              </span>
            </div>
          )}

          {/* =========================================================================
              STEP 1A: REGISTRATION INITIATION
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <Shield className="w-4 h-4 text-[#00205B]" />
                  Registration Initiation &amp; Asset Classification
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Select category and subtype.
                </p>
              </div>

              <div className="grid grid-cols-2 md:grid-cols-4 gap-3 bg-white p-4 rounded-lg border border-slate-200 shadow-xs">
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Registration Reference</label>
                  <input
                    type="text"
                    disabled
                    value={regCode}
                    className="w-full p-2 bg-slate-100 border border-slate-200 rounded font-mono font-bold text-[#00205B]"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Registration Date</label>
                  <input
                    type="date"
                    disabled
                    value={regDate}
                    className="w-full p-2 bg-slate-100 border border-slate-200 rounded text-slate-700"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Initiator (Maker)</label>
                  <input
                    type="text"
                    disabled
                    value={`${currentUser.fullName || currentUser.username} (${currentUser.role})`}
                    className="w-full p-2 bg-slate-100 border border-slate-200 rounded text-slate-700"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Registration Status</label>
                  <span className="inline-block mt-1 px-2.5 py-1 rounded bg-blue-50 text-[#00205B] font-bold border border-blue-200">
                    {regStatus}
                  </span>
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-4 bg-white p-4 rounded-lg border border-slate-200 shadow-xs">
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Branch / Organizational Unit <span className="text-red-500">*</span>
                  </label>
                  <select
                    value={selectedBranch}
                    onChange={(e) => setSelectedBranch(e.target.value)} disabled title="Assigned from your authenticated user configuration"
                    className="w-full p-2 border border-slate-300 rounded focus:ring-1 focus:ring-blue-500 bg-white"
                  >
                    {authorizedBranches.map((b) => (
                      <option key={b.id || b.code} value={b.name}>
                        {b.name} ({b.code})
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Business Segment <span className="text-red-500">*</span>
                  </label>
                  <select
                    value={selectedSegment}
                    onChange={(e) => setSelectedSegment(e.target.value)}
                    disabled={authorizedSegments.length <= 1}
                    title={authorizedSegments.length <= 1 ? 'Assigned from your authenticated user configuration' : 'Select one of your authorized active business segments'}
                    className="w-full p-2 border border-slate-300 rounded focus:ring-1 focus:ring-blue-500 bg-white"
                  >
                    {authorizedSegments.map((s) => (
                      <option key={s.id || s.name} value={s.name}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Collateral Type <span className="text-red-500">*</span>
                  </label>
                  <select
                    value={selectedType}
                    onChange={(e) => {
                      const newType = e.target.value;
                      setSelectedType(newType);
                      const cats = getDynamicCategoriesForType(taxonomies, newType);
                      const nextCat = cats[0] || '';
                      setSelectedCategory(nextCat);
                      const taxMatch = findMatchingTaxonomy(taxonomies, newType, nextCat);
                      if (taxMatch?.defaultHaircut != null && !initialDraft) {
                        setHaircutPct(taxMatch.defaultHaircut);
                      }
                    }}
                    className="w-full p-2 border border-slate-300 rounded font-semibold text-[#00205B] focus:ring-1 focus:ring-blue-500 bg-white"
                  >
                    {availableTypes.map((tp) => (
                      <option key={tp} value={tp}>
                        {tp}
                      </option>
                    ))}
                    {selectedType && !availableTypes.some((t) => t.toLowerCase() === selectedType.toLowerCase()) && (
                      <option value={selectedType}>{selectedType}</option>
                    )}
                  </select>
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Collateral Category <span className="text-red-500">*</span>
                  </label>
                  <select
                    value={selectedCategory}
                    onChange={(e) => {
                      const nextCat = e.target.value;
                      setSelectedCategory(nextCat);
                      const taxMatch = findMatchingTaxonomy(taxonomies, selectedType, nextCat);
                      if (taxMatch?.defaultHaircut != null && !initialDraft) {
                        setHaircutPct(taxMatch.defaultHaircut);
                      }
                    }}
                    className="w-full p-2 border border-slate-300 rounded font-semibold text-[#00205B] focus:ring-1 focus:ring-blue-500 bg-white"
                  >
                    {availableCategories.map((cat) => (
                      <option key={cat} value={cat}>
                        {cat}
                      </option>
                    ))}
                    {selectedCategory && !availableCategories.some((c) => c.toLowerCase() === selectedCategory.toLowerCase()) && (
                      <option value={selectedCategory}>{selectedCategory}</option>
                    )}
                  </select>
                </div>
              </div>

              {matchedTaxonomy && (
                <div className="p-3 bg-slate-50 border border-slate-200 rounded text-[11px] flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-bold text-[#00205B]">Admin Policy Classification:</span>
                    {(matchedTaxonomy.cbsTypeCode || matchedTaxonomy.cbsCategoryCode) && (
                      <span className="px-2 py-0.5 rounded bg-white border border-slate-300 font-mono text-[10px]">
                        CBS Type: <strong>{matchedTaxonomy.cbsTypeCode || '—'}</strong> | Cat Code: <strong>{matchedTaxonomy.cbsCategoryCode || '—'}</strong>
                      </span>
                    )}
                    <span className="px-2 py-0.5 rounded bg-indigo-50 text-indigo-800 border border-indigo-200 font-mono text-[10px]">
                      Form Profile: {resolvedFieldProfile}
                    </span>
                    <span className={`px-2 py-0.5 rounded border text-[10px] font-bold ${
                      !isInsuranceRequiredByTaxonomy
                        ? 'bg-slate-100 text-slate-700 border-slate-300'
                        : matchedTaxonomy.insurancePolicyMode === 'BEST_PRACTICE'
                          ? 'bg-amber-50 text-amber-800 border-amber-300'
                          : 'bg-emerald-50 text-emerald-800 border-emerald-200'
                    }`}>
                      {!isInsuranceRequiredByTaxonomy
                        ? 'Insurance: Not Required (N/A)'
                        : matchedTaxonomy.insurancePolicyMode === 'BEST_PRACTICE'
                          ? 'Insurance: Best Practice (Recommended Yes)'
                          : 'Insurance: Mandatory'}
                    </span>
                  </div>
                  {isInsuranceRequiredByTaxonomy && matchedTaxonomy.mandatoryCoverageType && (
                    <div className="text-[10px] text-[#00205B]">
                      <strong>Required Cover:</strong> {matchedTaxonomy.mandatoryCoverageType}
                    </div>
                  )}
                </div>
              )}

              <div className="p-3 bg-blue-50/60 border border-blue-100 rounded text-blue-900 text-[11px] flex items-center gap-2">
                <Info className="w-4 h-4 text-blue-600 shrink-0" />
                <span>
                  The registration reference <strong className="font-mono">{regCode}</strong> is generated and locked for this registration. It will remain consistent across all registration steps.
                </span>
              </div>
            </div>
          )}

          {/* =========================================================================
              STEP 1B: BORROWER INFORMATION
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <User className="w-4 h-4 text-[#00205B]" />
                  Borrower Information (Core Banking System)
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Identify the borrower whose credit facility will be secured by this collateral asset.
                </p>
              </div>

              {/* CBS Customer Search Box */}
              <div className="relative">
                <Search className="w-4 h-4 text-slate-400 absolute left-3 top-2.5" />
                <input
                  type="text"
                  placeholder="Search CBS master records by Customer Name, CIF Number, TIN, or National ID..."
                  value={borrowerSearchQuery}
                  onChange={(e) => setBorrowerSearchQuery(e.target.value)}
                  className="w-full pl-9 pr-3 py-2 border border-slate-300 rounded text-xs bg-white focus:ring-1 focus:ring-blue-500"
                />
              </div>

              {/* Customer Dropdown */}
              <div>
                <label className="block font-semibold text-slate-700 mb-1">
                  Select Customer / Borrower Record <span className="text-red-500">*</span>
                </label>
                <select
                  value={selectedBorrowerId}
                  onChange={(e) => {
                    const id = e.target.value;
                    setSelectedBorrowerId(id);
                    setSelectedFacilityIds([]);
                    setFacilityAllocations({});
                  }}
                  className="w-full p-2 border border-slate-300 rounded bg-white font-medium"
                >
                  <option value="">-- Choose Borrower from CBS --</option>
                  {mergedCustomers
                    .filter((c) => {
                      if (!borrowerSearchQuery) return true;
                      const q = borrowerSearchQuery.toLowerCase();
                      return (
                        c.name.toLowerCase().includes(q) ||
                        (c.cif && c.cif.toLowerCase().includes(q)) ||
                        (c.taxIdNo && c.taxIdNo.toLowerCase().includes(q))
                      );
                    })
                    .map((c) => (
                      <option key={c.id || c.cif} value={c.id || c.cif}>
                        {c.name} (CIF: {c.cif || c.id}) · {c.customerType || 'Corporate'} · {c.branch || 'Bole'}
                      </option>
                    ))}
                </select>
              </div>

              {/* Borrower Details Card */}
              {selectedBorrower ? (
                <div className="bg-white p-4 rounded-lg border border-slate-200 shadow-xs space-y-3">
                  <div className="flex justify-between items-center border-b border-slate-100 pb-2">
                    <span className="font-bold text-[#00205B] text-sm">{selectedBorrower.name}</span>
                    <span className="px-2 py-0.5 rounded text-[11px] font-mono bg-blue-50 text-[#00205B] border border-blue-200">
                      CIF: {selectedBorrower.cif || selectedBorrower.id}
                    </span>
                  </div>

                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3 text-slate-700">
                    <div>
                      <span className="block text-[10px] text-slate-500">Customer Type</span>
                      <span className="font-semibold">{selectedBorrower.customerType || 'Corporate'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">National ID / Passport</span>
                      <span className="font-semibold">{selectedBorrower.nationalId || 'N/A'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">Business Registration No</span>
                      <span className="font-semibold">{selectedBorrower.businessRegNo || 'N/A'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">TIN (Tax ID)</span>
                      <span className="font-semibold font-mono">{selectedBorrower.taxIdNo || 'N/A'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">Mobile Phone</span>
                      <span className="font-semibold">{selectedBorrower.phone || 'N/A'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">Email Address</span>
                      <span className="font-semibold">{selectedBorrower.email || 'N/A'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">Customer Segment</span>
                      <span className="font-semibold">{selectedBorrower.segment || 'Corporate'}</span>
                    </div>
                    <div>
                      <span className="block text-[10px] text-slate-500">Home Branch</span>
                      <span className="font-semibold">{selectedBorrower.branch || currentUser.branch || 'Assigned Branch'}</span>
                    </div>
                  </div>

                  <div className="pt-2 border-t border-slate-100 text-[11px] text-slate-600">
                    <strong>Registered Address:</strong> {selectedBorrower.address || 'Bole Road, Addis Ababa, Ethiopia'}
                  </div>
                </div>
              ) : (
                <div className="p-8 text-center text-slate-400 border border-dashed border-slate-300 rounded-lg">
                  Please search and select a borrower to view Core Banking details.
                </div>
              )}

              <div className="p-3 bg-amber-50 border border-amber-200 rounded text-amber-800 text-[11px] flex items-center gap-2">
                <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0" />
                <span>
                  <strong>Strict Separation:</strong> The borrower is the credit obligor. The legal owner of the collateral is recorded separately below.
                </span>
              </div>
            </div>
          )}

          {/* =========================================================================
              STEP 1C: LEGAL COLLATERAL OWNER
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <Users className="w-4 h-4 text-[#00205B]" />
                  Legal Collateral Owner &amp; Ownership Distribution
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Capture who legally owns the asset (Borrower-owned, Third-Party owned, or Jointly owned).
                </p>
              </div>

              {/* Ownership Type Radio Selector */}
              <div className="grid grid-cols-3 gap-3">
                {[
                  { type: 'Borrower-owned', title: 'Borrower-owned', desc: 'Asset is 100% owned by the selected borrower' },
                  { type: 'Third-party-owned', title: 'Third-party-owned', desc: 'Asset is owned by an external third party' },
                  { type: 'Jointly-owned', title: 'Jointly-owned', desc: 'Asset is owned by two or more co-owners' },
                ].map((opt) => (
                  <button
                    key={opt.type}
                    type="button"
                    onClick={() => {
                      setOwnershipType(opt.type as any);
                      if (opt.type === 'Jointly-owned' && selectedBorrower && jointOwners.length === 0) {
                        setJointOwners([
                          {
                            id: `own-joint-1`,
                            name: selectedBorrower.name || 'Borrower Legal Owner',
                            ownershipType: 'Jointly-owned',
                            ownerType: selectedBorrower.customerType || 'Individual',
                            idNumber: selectedBorrower.nationalId || selectedBorrower.businessRegNo || '',
                            tin: selectedBorrower.taxIdNo || '',
                            phone: selectedBorrower.phone || '+251911000000',
                            relationship: 'Borrower',
                            relationshipToBorrower: 'Self',
                            percentage: 50,
                            verificationStatus: 'Recorded',
                          } as any,
                        ]);
                      }
                    }}
                    className={`p-3 rounded-lg border text-left transition ${ownershipType === opt.type
                      ? 'border-[#00205B] bg-slate-50 shadow-xs ring-1 ring-[#00205B]'
                      : 'border-slate-200 bg-white hover:border-slate-300'
                      }`}
                  >
                    <div className="font-bold text-slate-900 text-xs flex items-center gap-1.5">
                      <input
                        type="radio"
                        checked={ownershipType === opt.type}
                        onChange={() => { }}
                        className="text-[#00205B]"
                      />
                      {opt.title}
                    </div>
                    <div className="text-[10px] text-slate-500 mt-1">{opt.desc}</div>
                  </button>
                ))}
              </div>

              {/* 3.2 Borrower-owned view */}
              {ownershipType === 'Borrower-owned' && (
                <div className="p-4 bg-white border border-slate-200 rounded-lg space-y-2">
                  <div className="flex items-center gap-2 text-emerald-700 font-semibold text-xs">
                    <CheckCircle2 className="w-4 h-4 text-emerald-600" />
                    Borrower and Legal Owner are the same legal entity (100% Share)
                  </div>
                  {selectedBorrower ? (
                    <div className="p-3 bg-slate-50 rounded border border-slate-200 text-slate-700">
                      <div><strong>Legal Name:</strong> {selectedBorrower.name}</div>
                      <div><strong>CIF:</strong> {selectedBorrower.cif || selectedBorrower.id}</div>
                      <div><strong>Identification / TIN:</strong> {selectedBorrower.nationalId || selectedBorrower.taxIdNo || 'Verified CBS Profile'}</div>
                      <div><strong>Ownership Percentage:</strong> 100.00%</div>
                    </div>
                  ) : (
                    <div className="text-amber-700">Please select a borrower above first.</div>
                  )}
                </div>
              )}

              {/* 3.3 Third-Party Owned view */}
              {ownershipType === 'Third-party-owned' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-4">
                  <div className="flex items-center gap-4 border-b border-slate-100 pb-3">
                    <span className="font-semibold text-slate-700">Is the third-party owner an existing Bank customer?</span>
                    <label className="flex items-center gap-1.5 cursor-pointer font-medium">
                      <input
                        type="radio"
                        checked={tpIsExistingCustomer}
                        onChange={() => setTpIsExistingCustomer(true)}
                      />
                      Yes (Has CBS CIF)
                    </label>
                    <label className="flex items-center gap-1.5 cursor-pointer font-medium">
                      <input
                        type="radio"
                        checked={!tpIsExistingCustomer}
                        onChange={() => setTpIsExistingCustomer(false)}
                      />
                      No (Non-customer Owner)
                    </label>
                  </div>

                  {tpIsExistingCustomer ? (
                    <div className="space-y-3">
                      <div className="relative">
                        <Search className="w-4 h-4 text-slate-400 absolute left-3 top-2.5" />
                        <input
                          type="text"
                          placeholder="Search CBS for Third-Party Owner by Name or CIF..."
                          value={tpCustomerSearchQuery}
                          onChange={(e) => setTpCustomerSearchQuery(e.target.value)}
                          className="w-full pl-9 pr-3 py-2 border border-slate-300 rounded text-xs"
                        />
                      </div>
                      <select
                        value={tpSelectedCustomerId}
                        onChange={(e) => setTpSelectedCustomerId(e.target.value)}
                        className="w-full p-2 border border-slate-300 rounded"
                      >
                        <option value="">-- Choose Third-Party Owner from CBS --</option>
                        {mergedCustomers
                          .filter((c) => {
                            if (!tpCustomerSearchQuery) return true;
                            const q = tpCustomerSearchQuery.toLowerCase();
                            return c.name.toLowerCase().includes(q) || (c.cif && c.cif.toLowerCase().includes(q));
                          })
                          .map((c) => (
                            <option key={c.id || c.cif} value={c.id || c.cif}>
                              {c.name} (CIF: {c.cif || c.id}) · {c.customerType}
                            </option>
                          ))}
                      </select>

                      {selectedTpCustomer && (
                        <div className="p-3 bg-blue-50/50 rounded border border-blue-200 text-slate-700">
                          <div><strong>Selected Owner:</strong> {selectedTpCustomer.name} (CIF: {selectedTpCustomer.cif || selectedTpCustomer.id})</div>
                          <div><strong>TIN:</strong> {selectedTpCustomer.taxIdNo || 'N/A'} | <strong>National ID:</strong> {selectedTpCustomer.nationalId || 'N/A'}</div>
                        </div>
                      )}
                    </div>
                  ) : (
                    <div className="space-y-3">
                      <div className="flex gap-4">
                        <label className="flex items-center gap-1.5 font-medium">
                          <input
                            type="radio"
                            checked={tpOwnerForm.ownerType === 'Individual'}
                            onChange={() => setTpOwnerForm({ ...tpOwnerForm, ownerType: 'Individual' })}
                          />
                          Individual Owner
                        </label>
                        <label className="flex items-center gap-1.5 font-medium">
                          <input
                            type="radio"
                            checked={tpOwnerForm.ownerType === 'Business Organization'}
                            onChange={() => setTpOwnerForm({ ...tpOwnerForm, ownerType: 'Business Organization' })}
                          />
                          Business Organization / Corporate
                        </label>
                      </div>

                      <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                        <div>
                          <label className="block font-semibold mb-1">
                            {tpOwnerForm.ownerType === 'Individual' ? 'Full Legal Name' : 'Registered Entity Name'} <span className="text-red-500">*</span>
                          </label>
                          <input
                            type="text"
                            value={tpOwnerForm.name}
                            onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, name: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                            placeholder="Enter legal owner name"
                          />
                        </div>

                        {tpOwnerForm.ownerType === 'Individual' ? (
                          <div>
                            <label className="block font-semibold mb-1">National ID / Passport Number</label>
                            <input
                              type="text"
                              value={tpOwnerForm.idNumber}
                              onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, idNumber: e.target.value })}
                              className="w-full p-2 border border-slate-300 rounded"
                              placeholder="e.g. ET-ID-99214"
                            />
                          </div>
                        ) : (
                          <div>
                            <label className="block font-semibold mb-1">Business Registration Number</label>
                            <input
                              type="text"
                              value={tpOwnerForm.businessRegNo}
                              onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, businessRegNo: e.target.value })}
                              className="w-full p-2 border border-slate-300 rounded"
                              placeholder="e.g. BR-88210"
                            />
                          </div>
                        )}

                        <div>
                          <label className="block font-semibold mb-1">TIN (Tax ID Number)</label>
                          <input
                            type="text"
                            value={tpOwnerForm.tin}
                            onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, tin: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded font-mono"
                            placeholder="e.g. 0089218412"
                          />
                        </div>

                        <div>
                          <label className="block font-semibold mb-1">Mobile Contact Number</label>
                          <input
                            type="text"
                            value={tpOwnerForm.phone}
                            onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, phone: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                            placeholder="+251911..."
                          />
                        </div>

                        <div>
                          <label className="block font-semibold mb-1">Email Address</label>
                          <input
                            type="email"
                            value={tpOwnerForm.email}
                            onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, email: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                            placeholder="owner@domain.com"
                          />
                        </div>

                        <div>
                          <label className="block font-semibold mb-1">Registered Address</label>
                          <input
                            type="text"
                            value={tpOwnerForm.address}
                            onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, address: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                            placeholder="City, Woreda, Kebele"
                          />
                        </div>
                      </div>
                    </div>
                  )}

                  {/* Relationship to Borrower */}
                  <div className="grid grid-cols-2 gap-3 pt-3 border-t border-slate-100">
                    <div>
                      <label className="block font-semibold text-slate-700 mb-1">
                        Relationship to Borrower <span className="text-red-500">*</span>
                      </label>
                      <select
                        value={tpOwnerForm.relationshipToBorrower}
                        onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, relationshipToBorrower: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-semibold text-[#00205B]"
                      >
                        {RELATIONSHIP_TYPES.map((rel) => (
                          <option key={rel} value={rel}>
                            {rel}
                          </option>
                        ))}
                      </select>
                    </div>

                    {tpOwnerForm.relationshipToBorrower === 'Other' && (
                      <div>
                        <label className="block font-semibold text-slate-700 mb-1">
                          Relationship Description <span className="text-red-500">*</span>
                        </label>
                        <input
                          type="text"
                          value={tpOwnerForm.relationshipDescription}
                          onChange={(e) => setTpOwnerForm({ ...tpOwnerForm, relationshipDescription: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                          placeholder="Describe documented commercial/legal relationship"
                        />
                      </div>
                    )}
                  </div>
                </div>
              )}

              {/* 3.5 Joint Ownership Table */}
              {ownershipType === 'Jointly-owned' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="flex justify-between items-center">
                    <div>
                      <span className="font-bold text-slate-800 text-xs block">Joint Legal Owners Register</span>
                      <span className="text-[10px] text-slate-500">
                        The selected borrower counts as Legal Owner #1. Add additional co-owners below so total share equals 100%.
                      </span>
                    </div>
                    <span
                      className={`px-2.5 py-0.5 rounded text-xs font-bold ${Math.abs(jointOwners.reduce((s, o) => s + (o.percentage || 0), 0) - 100) < 0.01
                        ? 'bg-emerald-100 text-emerald-800'
                        : 'bg-red-100 text-red-800'
                        }`}
                    >
                      Combined Share: {jointOwners.reduce((s, o) => s + (o.percentage || 0), 0).toFixed(2)}%
                    </span>
                  </div>

                  <table className="w-full text-left border border-slate-200 rounded divide-y divide-slate-200 text-xs">
                    <thead className="bg-slate-50 font-semibold text-slate-700">
                      <tr>
                        <th className="p-2">Owner Legal Name</th>
                        <th className="p-2">Type</th>
                        <th className="p-2">National ID / TIN</th>
                        <th className="p-2">Relationship</th>
                        <th className="p-2">Ownership %</th>
                        <th className="p-2 text-right">Action</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {jointOwners.map((o, idx) => (
                        <tr key={idx} className="hover:bg-slate-50/50">
                          <td className="p-2 font-semibold text-[#00205B]">{o.name}</td>
                          <td className="p-2">{o.ownerType}</td>
                          <td className="p-2 font-mono">{o.idNumber || o.tin || 'N/A'}</td>
                          <td className="p-2">{o.relationshipToBorrower || o.relationship || 'Co-Owner'}</td>
                          <td className="p-2">
                            <input
                              type="number"
                              min="0.01"
                              max="100"
                              step="0.01"
                              value={o.percentage ?? ''}
                              onChange={(e) => {
                                const raw = e.target.value;
                                const nextVal = raw === '' ? 0 : Number(raw);
                                setJointOwners(jointOwners.map((item, i) => (i === idx ? { ...item, percentage: nextVal } : item)));
                              }}
                              className="w-20 p-1 border border-slate-300 rounded text-xs font-bold tabular-nums bg-white"
                            />
                          </td>
                          <td className="p-2 text-right">
                            <button
                              type="button"
                              onClick={() => setJointOwners(jointOwners.filter((_, i) => i !== idx))}
                              className="text-red-600 hover:text-red-800"
                            >
                              <Trash2 className="w-3.5 h-3.5 inline" />
                            </button>
                          </td>
                        </tr>
                      ))}
                      {jointOwners.length === 0 && (
                        <tr>
                          <td colSpan={6} className="p-4 text-center text-slate-400">
                            No joint owners added yet. Selected borrower will be treated as Owner #1; add co-owners below (minimum 2 total owners).
                          </td>
                        </tr>
                      )}
                    </tbody>
                  </table>

                  {/* Add Co-Owner Form */}
                  <div className="p-3 bg-slate-50 rounded border border-slate-200 grid grid-cols-2 md:grid-cols-5 gap-2 items-end">
                    <div>
                      <label className="block text-[10px] font-semibold text-slate-600">Legal Name</label>
                      <input
                        type="text"
                        placeholder="Co-Owner Name"
                        value={newJointOwner.name || ''}
                        onChange={(e) => setNewJointOwner({ ...newJointOwner, name: e.target.value })}
                        className="w-full p-1.5 border border-slate-300 rounded text-xs"
                      />
                    </div>
                    <div>
                      <label className="block text-[10px] font-semibold text-slate-600">ID / Passport</label>
                      <input
                        type="text"
                        placeholder="National ID"
                        value={newJointOwner.idNumber || ''}
                        onChange={(e) => setNewJointOwner({ ...newJointOwner, idNumber: e.target.value })}
                        className="w-full p-1.5 border border-slate-300 rounded text-xs"
                      />
                    </div>
                    <div>
                      <label className="block text-[10px] font-semibold text-slate-600">Relationship</label>
                      <select
                        value={newJointOwner.relationshipToBorrower || 'Shareholder'}
                        onChange={(e) => setNewJointOwner({ ...newJointOwner, relationshipToBorrower: e.target.value })}
                        className="w-full p-1.5 border border-slate-300 rounded text-xs"
                      >
                        {RELATIONSHIP_TYPES.map((r) => (
                          <option key={r} value={r}>{r}</option>
                        ))}
                      </select>
                    </div>
                    <div>
                      <label className="block text-[10px] font-semibold text-slate-600">Share %</label>
                      <input
                        type="number"
                        min="0.01"
                        max="100"
                        step="0.01"
                        placeholder="e.g. 50"
                        value={newJointOwner.percentage ?? ''}
                        onChange={(e) => setNewJointOwner({
                          ...newJointOwner,
                          percentage: e.target.value === '' ? undefined : Number(e.target.value),
                        })}
                        className="w-full p-1.5 border border-slate-300 rounded text-xs"
                      />
                    </div>
                    <div>
                      <button
                        type="button"
                        onClick={() => {
                          if (!newJointOwner.name?.trim()) {
                            return dispatchInAppToast('Owner name is required.', 'warning', 'Validation');
                          }
                          const existingTotal = jointOwners.reduce((s, o) => s + (Number(o.percentage) || 0), 0);
                          const remaining = Math.round(Math.max(0, 100 - existingTotal) * 100) / 100;
                          const pct = newJointOwner.percentage !== undefined && newJointOwner.percentage !== null
                            ? Number(newJointOwner.percentage)
                            : remaining;
                          if (!Number.isFinite(pct) || pct <= 0 || pct > 100) {
                            return dispatchInAppToast('Ownership share must be greater than 0% and not exceed 100%.', 'warning', 'Validation');
                          }
                          if (existingTotal + pct > 100.01) {
                            return dispatchInAppToast(
                              `Combined ownership share (${(existingTotal + pct).toFixed(2)}%) cannot exceed 100%. Remaining allocatable share: ${remaining.toFixed(2)}%.`,
                              'warning',
                              'Ownership Share Exceeded'
                            );
                          }
                          setJointOwners([
                            ...jointOwners,
                            {
                              id: `own-joint-${Math.floor(10000 + Math.random() * 90000)}`,
                              name: newJointOwner.name.trim(),
                              ownershipType: 'Jointly-owned',
                              ownerType: newJointOwner.ownerType || 'Individual',
                              idNumber: newJointOwner.idNumber || '',
                              tin: newJointOwner.tin || '',
                              phone: newJointOwner.phone || '+251911000000',
                              relationship: newJointOwner.relationshipToBorrower || 'Co-Owner',
                              relationshipToBorrower: newJointOwner.relationshipToBorrower || 'Co-Owner',
                              percentage: pct,
                              verificationStatus: 'Recorded',
                            },
                          ]);
                          const nextRemaining = Math.round(Math.max(0, 100 - (existingTotal + pct)) * 100) / 100;
                          setNewJointOwner({ name: '', idNumber: '', percentage: nextRemaining > 0 ? nextRemaining : undefined });
                        }}
                        className="w-full py-1.5 px-3 bg-[#00205B] text-white rounded font-bold hover:bg-[#00205B]"
                      >
                        + Add Owner
                      </button>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* =========================================================================
              STEP 1D: ASSET-SPECIFIC COLLATERAL DETAILS
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <Layers className="w-4 h-4 text-[#00205B]" />
                  Asset-Specific Details · {selectedType} — {selectedCategory}
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Capture granular technical specifications unique to the selected asset classification.
                </p>
              </div>

              {/* 5.1 BUILDING & LAND USE RIGHTS */}
              {(resolvedFieldProfile === 'BUILDING' || resolvedFieldProfile === 'LAND') && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-4">
                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                    <div className="col-span-2">
                      <label className="block font-semibold mb-1">Property Description <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.description || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, description: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. G+7 Multi-Purpose Commercial Complex"
                      />
                    </div>
                    {resolvedFieldProfile === 'BUILDING' && (
                      <>
                        <div>
                          <label className="block font-semibold mb-1">Building Type</label>
                          <select
                            value={assetDetails.buildingType || 'Commercial'}
                            onChange={(e) => setAssetDetails({ ...assetDetails, buildingType: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                          >
                            <option value="Commercial">Commercial</option>
                            <option value="Residential">Residential</option>
                            <option value="Mixed-use">Mixed-use</option>
                          </select>
                        </div>
                        <div>
                          <label className="block font-semibold mb-1">Building Use</label>
                          <input
                            type="text"
                            value={assetDetails.buildingUse || ''}
                            onChange={(e) => setAssetDetails({ ...assetDetails, buildingUse: e.target.value })}
                            className="w-full p-2 border border-slate-300 rounded"
                            placeholder="e.g. Retail, Offices, Hotel"
                          />
                        </div>
                      </>
                    )}
                  </div>

                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                    <EthiopianLocationFields
                      region={assetDetails.locationRegion || ''}
                      city={assetDetails.locationCity || ''}
                      subcity={assetDetails.locationSubcity || ''}
                      woreda={assetDetails.locationWoreda || ''}
                      onChange={(patch) => setAssetDetails({ ...assetDetails, ...patch })}
                      inputClassName="w-full p-2 border border-slate-300 rounded text-xs bg-white"
                      labelClassName="block font-semibold mb-1"
                    />
                    <div>
                      <label className="block font-semibold mb-1">GPS Coordinates</label>
                      <input
                        type="text"
                        value={assetDetails.gpsCoordinates || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, gpsCoordinates: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="Latitude, Longitude"
                      />
                    </div>
                  </div>

                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">
                        LHC Number {resolvedFieldProfile === 'BUILDING' && <span className="text-red-500">*</span>}
                      </label>
                      <input
                        type="text"
                        value={(assetDetails as any).lhcNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, lhcNumber: e.target.value } as any)}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. LHC-AA-04512"
                        required={resolvedFieldProfile === 'BUILDING'}
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Property Certificate Number</label>
                      <input
                        type="text"
                        value={assetDetails.propertyCertNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, propertyCertNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. CERT-AA-89214"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Title Deed Number {resolvedFieldProfile === 'BUILDING' && <span className="text-red-500">*</span>}</label>
                      <input
                        type="text"
                        value={assetDetails.titleDeedNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, titleDeedNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. TD-99214/2018"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Property Registration Number</label>
                      <input
                        type="text"
                        value={assetDetails.registrationNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, registrationNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. REG-CAD-7721"
                      />
                    </div>
                  </div>

                  {showUnderConstruction && (
                    <div className="p-3 bg-slate-50 border border-slate-200 rounded-lg space-y-3">
                      <div className="flex flex-wrap items-center justify-between gap-3">
                        <div>
                          <span className="font-bold text-slate-800 text-xs">Is the collateral building currently under construction? <span className="text-red-500">*</span></span>
                          <p className="text-[10px] text-slate-500">
                            Select Yes or No explicitly. Selecting &quot;Yes&quot; reveals milestone progress fields and mandates a certified Bill of Quantities (BOQ).
                          </p>
                        </div>
                        <div className="flex items-center gap-3">
                          <label className={`flex items-center gap-1.5 px-3 py-1.5 rounded border cursor-pointer text-xs font-bold ${!assetDetails.isUnderConstruction ? 'border-[#00205B] bg-blue-50 text-[#00205B]' : 'border-slate-300 bg-white text-slate-600'}`}>
                            <input
                              type="radio"
                              name="wizUnderConstruction"
                              checked={!assetDetails.isUnderConstruction}
                              onChange={() => setAssetDetails({ ...assetDetails, isUnderConstruction: false })}
                              className="text-[#00205B]"
                            />
                            <span>No (Completed Building)</span>
                          </label>
                          <label className={`flex items-center gap-1.5 px-3 py-1.5 rounded border cursor-pointer text-xs font-bold ${!!assetDetails.isUnderConstruction ? 'border-[#00205B] bg-amber-50 text-amber-900' : 'border-slate-300 bg-white text-slate-600'}`}>
                            <input
                              type="radio"
                              name="wizUnderConstruction"
                              checked={!!assetDetails.isUnderConstruction}
                              onChange={() => setAssetDetails({ ...assetDetails, isUnderConstruction: true })}
                              className="text-[#00205B]"
                            />
                            <span>Yes (Under Construction)</span>
                          </label>
                        </div>
                      </div>

                      {assetDetails.isUnderConstruction && (
                        <div className="grid grid-cols-2 md:grid-cols-4 gap-3 pt-2 border-t border-slate-200">
                          <div>
                            <label className="block text-[10px] font-semibold text-slate-700 mb-1">Completed Work (%)</label>
                            <input
                              type="number"
                              min="1"
                              max="99"
                              value={assetDetails.constructionCompletionPct || 65}
                              onChange={(e) => {
                                const comp = Number(e.target.value);
                                setAssetDetails({
                                  ...assetDetails,
                                  constructionCompletionPct: comp,
                                  constructionRemainingPct: Math.max(0, 100 - comp),
                                });
                              }}
                              className="w-full p-1.5 border border-slate-300 rounded text-xs"
                            />
                          </div>
                          <div>
                            <label className="block text-[10px] font-semibold text-slate-700 mb-1">Remaining Work (%)</label>
                            <input
                              type="number"
                              disabled
                              value={assetDetails.constructionRemainingPct || 35}
                              className="w-full p-1.5 bg-slate-100 border border-slate-200 rounded text-xs font-bold"
                            />
                          </div>
                          <div>
                            <label className="block text-[10px] font-semibold text-slate-700 mb-1">Inspection Date</label>
                            <input
                              type="date"
                              value={assetDetails.constructionInspectionDate || regDate}
                              onChange={(e) => setAssetDetails({ ...assetDetails, constructionInspectionDate: e.target.value })}
                              className="w-full p-1.5 border border-slate-300 rounded text-xs"
                            />
                          </div>
                          <div>
                            <label className="block text-[10px] font-semibold text-slate-700 mb-1">Expected Completion Date</label>
                            <input
                              type="date"
                              value={assetDetails.expectedCompletionDate || ''}
                              onChange={(e) => setAssetDetails({ ...assetDetails, expectedCompletionDate: e.target.value })}
                              className="w-full p-1.5 border border-slate-300 rounded text-xs"
                            />
                          </div>
                        </div>
                      )}
                    </div>
                  )}
                </div>
              )}

              {/* 5.2 VEHICLES */}
              {resolvedFieldProfile === 'VEHICLE' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <h5 className="font-bold text-slate-800 text-xs flex items-center gap-1.5">
                    <Truck className="w-4 h-4 text-[#00205B]" />
                    Vehicle Identity Specifications
                  </h5>
                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Vehicle Make <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.vehicleMake || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehicleMake: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Toyota / Isuzu"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Vehicle Model <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.vehicleModel || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehicleModel: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Land Cruiser Prado"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Manufacturing Year</label>
                      <input
                        type="number"
                        value={assetDetails.vehicleYear || 2023}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehicleYear: Number(e.target.value) })}
                        className="w-full p-2 border border-slate-300 rounded"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Plate Number <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.vehiclePlateNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehiclePlateNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. 3-B88210 AA"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="block font-semibold mb-1">Chassis Number / VIN <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.vehicleChassisNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehicleChassisNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. JTEBU25J9841209"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="block font-semibold mb-1">Engine Number <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.vehicleEngineNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, vehicleEngineNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. 1KD-FTV-89412"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.2B PLANT & MACHINERY / CONSTRUCTION MACHINERY (MPE) */}
              {resolvedFieldProfile === 'MACHINERY' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-4">
                  <h5 className="font-bold text-slate-800 text-xs">Machinery, Plant &amp; Equipment (MPE) Identification</h5>
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Machinery / Plant Type</label>
                      <input
                        type="text"
                        value={assetDetails.machineryType || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, machineryType: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Industrial Production Line / Excavator"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Manufacturer / Brand</label>
                      <input
                        type="text"
                        value={assetDetails.machineryManufacturer || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, machineryManufacturer: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Caterpillar / Siemens"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Serial Number <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.machinerySerialNo || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, machinerySerialNo: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. MPE-320D-981240"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Purchase / Ownership Cert Ref</label>
                      <input
                        type="text"
                        value={assetDetails.machineryOwnershipCertRef || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, machineryOwnershipCertRef: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="e.g. CERT-MPE-441"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="block font-semibold mb-1">Operational Site / Plant Address <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.locationAddress || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, locationAddress: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Industrial Park / Factory Site Location"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.3 BUSINESS MORTGAGES */}
              {resolvedFieldProfile === 'BUSINESS_MORTGAGE' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Pledged Equipment / Fitments Description <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.description || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, description: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Pledged Machinery, Equipment & Office Fixtures"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Serial Number / Asset Tag</label>
                      <input
                        type="text"
                        value={assetDetails.machinerySerialNo || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, machinerySerialNo: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="e.g. SER-98214"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Quantity / Count</label>
                      <input
                        type="number"
                        value={assetDetails.furnitureQuantity || 1}
                        onChange={(e) => setAssetDetails({ ...assetDetails, furnitureQuantity: Number(e.target.value) })}
                        className="w-full p-2 border border-slate-300 rounded"
                      />
                    </div>
                    <div className="col-span-2 md:col-span-3">
                      <label className="block font-semibold mb-1">Business Premises Location</label>
                      <input
                        type="text"
                        value={assetDetails.locationAddress || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, locationAddress: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Business premises street address / city"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.3B PRECIOUS METAL / BULLION */}
              {resolvedFieldProfile === 'PRECIOUS_METAL' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="p-2.5 bg-amber-50 border border-amber-200 rounded text-[11px] text-amber-900">
                    All-risk insurance (theft, loss, damage, burglary while in Bank custody or in transit) is recommended per best practice; valuation by an approved valuator is required.
                  </div>
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Precious Metal / Bullion Type <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.preciousMetalType || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, preciousMetalType: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Gold Bullion Bar, Silver Ingot"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Purity / Carat</label>
                      <input
                        type="text"
                        value={assetDetails.metalPurity || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, metalPurity: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. 24K / 999.9 Fineness"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Gross Weight (Grams)</label>
                      <input
                        type="number"
                        step="0.01"
                        value={assetDetails.metalWeightGrams || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, metalWeightGrams: Number(e.target.value) })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. 500"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Bank Custody / Vault Receipt Ref</label>
                      <input
                        type="text"
                        value={assetDetails.custodyVaultRef || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, custodyVaultRef: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. VLT-2026-091"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="block font-semibold mb-1">Approved Valuator / Assay Institution</label>
                      <input
                        type="text"
                        value={assetDetails.approvedValuatorName || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, approvedValuatorName: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Approved valuator / national assay ref"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.4 MARKETABLE SHARES / GOVERNMENT SECURITIES */}
              {resolvedFieldProfile === 'MARKETABLE_SHARE' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Issuing Entity / Government Authority</label>
                      <input
                        type="text"
                        value={assetDetails.shareIssuer || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, shareIssuer: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. NBE / Ministry of Finance / Commercial Bank"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Certificate / Security Reference</label>
                      <input
                        type="text"
                        value={assetDetails.shareCertRef || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, shareCertRef: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. SHR-CERT-9021"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Share / Units Quantity</label>
                      <input
                        type="number"
                        value={assetDetails.shareQuantity || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, shareQuantity: Number(e.target.value) })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. 1000"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Custody / CSD Account Reference</label>
                      <input
                        type="text"
                        value={assetDetails.custodyAccountRef || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, custodyAccountRef: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Maturity Date (If Dated Security)</label>
                      <input
                        type="date"
                        value={assetDetails.treasuryBillMaturityDate || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, treasuryBillMaturityDate: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.4B CASH & CASH EQUIVALENTS / CASA / TERM DEPOSIT / NEGOTIABLE BILLS */}
              {resolvedFieldProfile === 'CASH_EQUIVALENT' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Holding Bank / Drawer / Issuing Institution</label>
                      <input
                        type="text"
                        value={assetDetails.billDrawer || assetDetails.shareIssuer || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, billDrawer: e.target.value, shareIssuer: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Dashen Bank S.C."
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">CASA / TDR / Cash / Bill Reference</label>
                      <input
                        type="text"
                        value={assetDetails.blockedAccountNumber || assetDetails.billReference || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, blockedAccountNumber: e.target.value, billReference: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                        placeholder="e.g. CASA-BLK-00412"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Maturity / Hold Release Date</label>
                      <input
                        type="date"
                        value={assetDetails.depositMaturityDate || assetDetails.billMaturityDate || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, depositMaturityDate: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.4C INVENTORY / MERCHANDISE */}
              {resolvedFieldProfile === 'INVENTORY' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Merchandise / Inventory Description <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.warehouseCommodityType || assetDetails.description || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, warehouseCommodityType: e.target.value, description: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Bonded Finished Goods / Commercial Stock"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Storage Premises / Bonded Store</label>
                      <input
                        type="text"
                        value={assetDetails.warehouseName || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, warehouseName: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Warehouse / Store Facility Name"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Storage Address / Location</label>
                      <input
                        type="text"
                        value={assetDetails.locationAddress || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, locationAddress: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Physical address of pledged inventory"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.5 AGRICULTURAL / LIVESTOCK / FARM / WAREHOUSE / IP */}
              {(resolvedFieldProfile === 'LIVESTOCK' ||
                resolvedFieldProfile === 'FARM_PRODUCT' ||
                resolvedFieldProfile === 'WAREHOUSE_RECEIPT' ||
                resolvedFieldProfile === 'INTELLECTUAL_PROPERTY') && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  {resolvedFieldProfile === 'LIVESTOCK' && (
                    <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                      <div>
                        <label className="block font-semibold mb-1">
                          Plastic Ear-Tag Numbers / Range <span className="text-slate-400 font-normal">(Optional)</span>
                        </label>
                        <input
                          type="text"
                          value={assetDetails.livestockTagNumber || ''}
                          onChange={(e) => {
                            const nextTag = e.target.value;
                            const parsed = parseEarTagRange(nextTag);
                            setAssetDetails({
                              ...assetDetails,
                              livestockTagNumber: nextTag,
                              livestockQuantity: parsed.count !== null ? parsed.count : assetDetails.livestockQuantity,
                            });
                          }}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                          placeholder="e.g. TAG-00100 through TAG-00200"
                        />
                        {parseEarTagRange(assetDetails.livestockTagNumber || '').error && (
                          <div className="text-[10px] text-red-600 font-semibold mt-0.5">
                            {parseEarTagRange(assetDetails.livestockTagNumber || '').error}
                          </div>
                        )}
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">
                          Head Count (Quantity) <span className="text-red-500">*</span>
                        </label>
                        <input
                          type="number"
                          min="1"
                          value={assetDetails.livestockQuantity || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, livestockQuantity: Number(e.target.value) })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Breed / Type</label>
                        <input
                          type="text"
                          value={assetDetails.livestockBreed || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, livestockBreed: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Veterinary Health Cert Date</label>
                        <input
                          type="date"
                          value={assetDetails.veterinaryHealthCertDate || regDate}
                          onChange={(e) => setAssetDetails({ ...assetDetails, veterinaryHealthCertDate: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                    </div>
                  )}

                  {resolvedFieldProfile === 'FARM_PRODUCT' && (
                    <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                      <div>
                        <label className="block font-semibold mb-1">Crop / Commodity Type</label>
                        <input
                          type="text"
                          value={assetDetails.farmCropType || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, farmCropType: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                          placeholder="e.g. Export Coffee Grade 1"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Land Holding Cert Number <span className="text-red-500">*</span></label>
                        <input
                          type="text"
                          value={assetDetails.farmLandHoldingCert || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, farmLandHoldingCert: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                          placeholder="e.g. LHC-OR-99120"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Storage Location</label>
                        <input
                          type="text"
                          value={assetDetails.farmStorageLocation || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, farmStorageLocation: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                    </div>
                  )}

                  {resolvedFieldProfile === 'WAREHOUSE_RECEIPT' && (
                    <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                      <div>
                        <label className="block font-semibold mb-1">Warehouse Receipt Number <span className="text-red-500">*</span></label>
                        <input
                          type="text"
                          value={assetDetails.warehouseReceiptNumber || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, warehouseReceiptNumber: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded font-mono font-bold"
                          placeholder="e.g. WHR-ECX-8921"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Warehouse Operator Name</label>
                        <input
                          type="text"
                          value={assetDetails.warehouseName || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, warehouseName: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Receipt Expiry Date</label>
                        <input
                          type="date"
                          value={assetDetails.warehouseExpiryDate || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, warehouseExpiryDate: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                    </div>
                  )}

                  {resolvedFieldProfile === 'INTELLECTUAL_PROPERTY' && (
                    <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                      <div>
                        <label className="block font-semibold mb-1">IP Registration Number <span className="text-red-500">*</span></label>
                        <input
                          type="text"
                          value={assetDetails.ipRegistrationNumber || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, ipRegistrationNumber: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                          placeholder="e.g. EIPA-TM-2024-91"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">IP Title / Brand</label>
                        <input
                          type="text"
                          value={assetDetails.ipTitle || ''}
                          onChange={(e) => setAssetDetails({ ...assetDetails, ipTitle: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Registration Date</label>
                        <input
                          type="date"
                          value={assetDetails.ipRegistrationDate || regDate}
                          onChange={(e) => setAssetDetails({ ...assetDetails, ipRegistrationDate: e.target.value })}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                    </div>
                  )}
                </div>
              )}

              {/* 5.6 GUARANTEES / EXPORT LC / ECG */}
              {resolvedFieldProfile === 'GUARANTEE' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Guarantor / Issuing Bank Name <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.guarantorName || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, guarantorName: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="Full guarantor / issuing bank name"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Guarantee / LC / ECG Reference <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.guaranteeAgreementRef || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, guaranteeAgreementRef: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="e.g. GA-2026-99"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Guarantee / LC Expiry Date</label>
                      <input
                        type="date"
                        value={assetDetails.guaranteeExpiryDate || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, guaranteeExpiryDate: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.7 CLEAN / UNSECURED */}
              {resolvedFieldProfile === 'CLEAN' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="p-2.5 bg-slate-50 border border-slate-200 rounded text-[11px] text-slate-700 flex items-center gap-2">
                    <Info className="w-4 h-4 text-[#00205B] shrink-0" />
                    <span>Clean / Unsecured Exposure: No physical collateral identifiers, title deeds, plate numbers, or insurance policies are required for this classification.</span>
                  </div>
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Credit Committee / Clean Loan Facility Description</label>
                      <input
                        type="text"
                        value={assetDetails.description || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, description: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder="e.g. Approved Clean / Unsecured Credit Arrangement"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Credit Approval / Covenant Reference</label>
                      <input
                        type="text"
                        value={assetDetails.registrationNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, registrationNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="e.g. CC-APPR-2026-01"
                      />
                    </div>
                  </div>
                </div>
              )}

              {/* 5.8 GENERAL FALLBACK FOR NEW CUSTOM ADMIN TAXONOMY */}
              {resolvedFieldProfile === 'GENERAL' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-3">
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                    <div>
                      <label className="block font-semibold mb-1">Asset Description <span className="text-red-500">*</span></label>
                      <input
                        type="text"
                        value={assetDetails.description || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, description: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded"
                        placeholder={`Describe this ${selectedCategory} (${selectedType}) asset`}
                      />
                    </div>
                    <div>
                      <label className="block font-semibold mb-1">Official Registration / Reference Number</label>
                      <input
                        type="text"
                        value={assetDetails.registrationNumber || ''}
                        onChange={(e) => setAssetDetails({ ...assetDetails, registrationNumber: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-mono"
                        placeholder="Asset reference number"
                      />
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* =========================================================================
              STEP 1E: VALUATION INFORMATION
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <DollarSign className="w-4 h-4 text-[#00205B]" />
                  Valuation Information &amp; Haircut Calculation
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Clearly distinguish between Estimated Market Value, Bank-Assessed Insurable Value, and Insurance Coverage.
                </p>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                {/* 6.1 Estimated Value Card */}
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-2 shadow-xs">
                  <span className="font-bold text-slate-800 text-xs flex items-center gap-1.5">
                    <Info className="w-3.5 h-3.5 text-blue-500" />
                    6.1 Estimated Market Value
                  </span>
                  <p className="text-[10px] text-slate-500">
                    Estimated reference market value. Does not replace bank-assessed insurable value for adequacy.
                  </p>
                  <div>
                    <label className="block text-[10px] font-semibold text-slate-600 mb-1">Estimated Value (ETB)</label>
                    <AmountInput
                      value={estimatedValue}
                      onChange={(val) => setEstimatedValue(val || 0)}
                      placeholder="Enter amount"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] font-semibold text-slate-600 mb-1">Valuation Source / Ref</label>
                    <input
                      type="text"
                      value={estimatedValueSource}
                      onChange={(e) => setEstimatedValueSource(e.target.value)}
                      placeholder="Enter valuation source or reference"
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                </div>

                {/* 6.2 Bank-Assessed Value Card */}
                <div className="bg-white p-4 border border-blue-200 rounded-lg space-y-2 shadow-xs ring-1 ring-blue-100">
                  <span className="font-bold text-[#00205B] text-xs flex items-center gap-1.5">
                    <Building className="w-3.5 h-3.5 text-[#00205B]" />
                    6.2 Bank-Assessed Insurable Value <span className="text-red-500">*</span>
                  </span>
                  <p className="text-[10px] text-slate-500">
                    {showLandValuation
                      ? 'Represents insurable structure value (excluding land value for real estate buildings).'
                      : 'Represents bank-assessed value of the collateral asset.'}
                  </p>
                  <div>
                    <label className="block text-[10px] font-semibold text-slate-700 mb-1">
                      {showLandValuation ? 'Insurable Value (ETB)' : 'Bank-Assessed Value (ETB)'}
                    </label>
                    <AmountInput
                      value={bankAssessedValue}
                      onChange={(val) => setBankAssessedValue(val || 0)}
                      placeholder="Enter amount"
                      required
                    />
                  </div>
                  {showLandValuation && (
                    <div>
                      <label className="block text-[10px] font-semibold text-slate-600 mb-1">Land Value (ETB, Excluded from Insurable Value)</label>
                      <AmountInput
                        value={landValue || undefined}
                        onChange={(val) => {
                          setLandValueInput(val !== undefined ? String(val) : '');
                        }}
                        placeholder="Enter amount"
                      />
                      <p className="text-[10px] text-slate-500 mt-0.5">Pasted values such as 1,250,000 are accepted.</p>
                    </div>
                  )}
                </div>

                {/* 6.3 Insurance Value Card */}
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-2 shadow-xs">
                  <span className="font-bold text-slate-800 text-xs flex items-center gap-1.5">
                    <Shield className="w-3.5 h-3.5 text-emerald-500" />
                    6.3 Insured Value {!isInsuranceRequiredByTaxonomy && <span className="text-[10px] font-normal text-slate-500">(Optional / N/A)</span>}
                  </span>
                  <p className="text-[10px] text-slate-500">
                    {isInsuranceRequiredByTaxonomy
                      ? `Required Cover: ${matchedTaxonomy?.mandatoryCoverageType || 'Per Admin Taxonomy Rule'}`
                      : 'Insurance is not required for this Admin Taxonomy classification.'}
                  </p>
                  <div>
                    <label className="block text-[10px] font-semibold text-slate-600 mb-1">Insured Value (ETB)</label>
                    <AmountInput
                      value={insuranceValue}
                      onChange={(val) => setInsuranceValue(val || 0)}
                      placeholder="Enter amount"
                    />
                  </div>
                  <div className="pt-2 text-[10px] text-slate-600">
                    Coverage Adequacy: <strong>{bankAssessedValue > 0 ? ((insuranceValue / bankAssessedValue) * 100).toFixed(1) : 0}%</strong>
                  </div>
                </div>
              </div>

              {/* 6.4 Haircut and Net Collateral Value Live Calculation */}
              <div className="p-4 bg-[#EFF5FB] border border-[#CBDCEB] rounded-lg">
                <div className="grid grid-cols-1 md:grid-cols-3 gap-4 items-center">
                  <div>
                    <label className="block font-semibold text-[#00205B] mb-1">Haircut Percentage (%)</label>
                    <input
                      type="number"
                      min="0"
                      max="100"
                      step="0.01"
                      value={haircutPct === 0 ? '' : haircutPct}
                      onChange={(e) => setHaircutPct(e.target.value === '' ? 0 : Number(e.target.value))}
                      placeholder="0"
                      className={`w-full p-2 border rounded font-bold text-xs ${(haircutPct < 0 || haircutPct > 100) ? 'border-red-500 bg-red-50 text-red-700' : 'border-blue-300'}`}
                    />
                    {(haircutPct < 0 || haircutPct > 100) && (
                      <p className="text-[10px] text-red-600 font-semibold mt-1">Haircut must be between 0% and 100%.</p>
                    )}
                  </div>
                  <div className="col-span-2 p-3 bg-white rounded border border-blue-200 flex justify-between items-center">
                    <div>
                      <span className="block text-[10px] text-slate-500 font-semibold">FORMULA: Valuation Amount × (1 – Haircut / 100)</span>
                      <span className="text-xs text-slate-700">
                        ETB {formatEtbNumber(bankAssessedValue)} × (1 - {haircutPct}%)
                      </span>
                    </div>
                    <div className="text-right">
                      <span className="block text-[10px] text-[#00205B] font-bold">NET COLLATERAL VALUE (NSV)</span>
                      <span className="text-base font-extrabold text-[#00205B] font-mono">
                        ETB {formatEtbNumber(netCollateralValue)}
                      </span>
                    </div>
                  </div>
                </div>
              </div>

              {/* 6.5 Valuation Report Metadata */}
              <div className="bg-white p-4 border border-slate-200 rounded-lg grid grid-cols-2 md:grid-cols-4 gap-3">
                <div>
                  <label className="block text-[10px] font-semibold text-slate-600 mb-1">Valuation Date</label>
                  <input
                    type="date"
                    max={registrationDateIso}
                    value={valuationDate}
                    onChange={(e) => {
                      const val = e.target.value;
                      if (val && val > registrationDateIso) {
                        dispatchInAppToast(`Valuation date cannot be later than registration date (${registrationDateIso}).`, 'warning', 'Invalid Valuation Date');
                      }
                      setValuationDate(val);
                    }}
                    className={`w-full p-2 border rounded text-xs ${valuationDate && valuationDate > registrationDateIso ? 'border-red-500 bg-red-50 text-red-700' : 'border-slate-300'}`}
                  />
                  {valuationDate && valuationDate > registrationDateIso && (
                    <p className="text-[10px] text-red-600 font-semibold mt-1">Must be on or before {registrationDateIso}.</p>
                  )}
                </div>
                <div>
                  <label className="block text-[10px] font-semibold text-slate-600 mb-1">Valuation Report Reference</label>
                  <input
                    type="text"
                    value={valuationReportRef}
                    onChange={(e) => setValuationReportRef(e.target.value)}
                    className="w-full p-2 border border-slate-300 rounded text-xs font-mono"
                  />
                </div>
                <div>
                  <label className="block text-[10px] font-semibold text-slate-600 mb-1">Valuator / Assessing Officer</label>
                  <input
                    type="text"
                    value={valuatorOfficer}
                    onChange={(e) => setValuatorOfficer(e.target.value)}
                    className="w-full p-2 border border-slate-300 rounded text-xs"
                  />
                </div>
                <div>
                  <label className="block text-[10px] font-semibold text-slate-600 mb-1">Review Date (Annual)</label>
                  <input
                    type="date"
                    value={valuationReviewDate}
                    onChange={(e) => setValuationReviewDate(e.target.value)}
                    className="w-full p-2 border border-slate-300 rounded text-xs"
                  />
                </div>
              </div>
            </div>
          )}

          {/* =========================================================================
              STEP 1F: SECURITY RANK (1ST DEGREE / 2ND DEGREE)
              ========================================================================= */}
          {currentStep === 1 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <Award className="w-4 h-4 text-[#00205B]" />
                  Security Rank
                </h4>
              </div>

              {/* Rank Selector */}
              <div className="grid grid-cols-2 gap-4">
                <button
                  type="button"
                  onClick={() => setSecurityRank('1st')}
                  className={`p-4 rounded-lg border text-left transition ${securityRank === '1st'
                    ? 'border-[#00205B] bg-slate-50 ring-1 ring-[#00205B]'
                    : 'border-slate-200 bg-white hover:border-slate-300'
                    }`}
                >
                  <div className="flex items-center gap-2">
                    <input type="radio" checked={securityRank === '1st'} onChange={() => { }} />
                    <span className="font-bold text-xs text-slate-900">1st Degree</span>
                  </div>
                </button>

                <button
                  type="button"
                  onClick={() => setSecurityRank('2nd')}
                  className={`p-4 rounded-lg border text-left transition ${securityRank === '2nd'
                    ? 'border-[#00205B] bg-slate-50 ring-1 ring-[#00205B]'
                    : 'border-slate-200 bg-white hover:border-slate-300'
                    }`}
                >
                  <div className="flex items-center gap-2">
                    <input type="radio" checked={securityRank === '2nd'} onChange={() => { }} />
                    <span className="font-bold text-xs text-slate-900">2nd Degree</span>
                  </div>
                </button>
              </div>

              {/* External 1st-Degree Details for 2nd-Degree Charge */}
              {securityRank === '2nd' && (
                <div className="bg-white p-4 border border-slate-200 rounded-lg space-y-4">
                  <div className="space-y-3">
                    <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                      <div>
                        <label className="block font-semibold mb-1">
                          1st-Degree Holding Bank / Institution <span className="text-red-500">*</span>
                        </label>
                        <input
                          type="text"
                          value={firstDegreeHolderName}
                          onChange={(e) => setFirstDegreeHolderName(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded"
                          placeholder="e.g. Financial Institution / Bank Name"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">1st-Degree Facility Reference</label>
                        <input
                          type="text"
                          value={firstDegreeFacilityRef}
                          onChange={(e) => setFirstDegreeFacilityRef(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                          placeholder="e.g. EXT-LN-8821"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">
                          1st-Degree Outstanding Balance (ETB) <span className="text-red-500">*</span>
                        </label>
                        <AmountInput
                          value={firstDegreeOutstandingBalance}
                          onChange={(val) => setFirstDegreeOutstandingBalance(val)}
                          placeholder="Enter amount"
                          required
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Balance As-Of Date</label>
                        <input
                          type="date"
                          value={firstDegreeBalanceAsOfDate}
                          onChange={(e) => setFirstDegreeBalanceAsOfDate(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Registered Mortgage Amount (ETB)</label>
                        <AmountInput
                          value={registeredMortgageAmount}
                          onChange={(val) => setRegisteredMortgageAmount(val)}
                          placeholder="Enter amount"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Mortgage Registration Number</label>
                        <input
                          type="text"
                          value={mortgageRegistrationNumber}
                          onChange={(e) => setMortgageRegistrationNumber(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                        />
                      </div>
                    </div>

                    <div className="grid grid-cols-2 md:grid-cols-3 gap-3 pt-2 border-t border-slate-100">
                      <div>
                        <label className="block font-semibold mb-1">1st-Degree Policy Number</label>
                        <input
                          type="text"
                          value={firstDegreePolicyNumber}
                          onChange={(e) => setFirstDegreePolicyNumber(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded font-mono"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Insurance Company</label>
                        <input
                          type="text"
                          value={firstDegreeInsurer}
                          onChange={(e) => setFirstDegreeInsurer(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                      <div>
                        <label className="block font-semibold mb-1">Policy Expiry Date</label>
                        <input
                          type="date"
                          value={firstDegreePolicyExpiry}
                          onChange={(e) => setFirstDegreePolicyExpiry(e.target.value)}
                          className="w-full p-2 border border-slate-300 rounded"
                        />
                      </div>
                    </div>

                    {/* Second Mortgagee Notation Checkbox */}
                    <div className="p-3 bg-amber-50 border border-amber-200 rounded flex items-center justify-between">
                      <div className="flex items-center gap-2">
                        <input
                          type="checkbox"
                          id="notedSecMortgagee"
                          checked={bankNotedAsSecondMortgagee}
                          onChange={(e) => setBankNotedAsSecondMortgagee(e.target.checked)}
                          className="w-4 h-4 text-[#00205B] rounded"
                        />
                        <label htmlFor="notedSecMortgagee" className="font-bold text-amber-900 text-xs cursor-pointer">
                          Dashen Bank S.C. is officially noted as Second Mortgagee in Land Registry extract
                        </label>
                      </div>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* =========================================================================
              STEP 2A: DOCUMENTS & EXCEPTIONS
              ========================================================================= */}
          {currentStep === 2 && (
            <div className="space-y-6">
              <div className="border-b border-slate-200 pb-3 flex justify-between items-center">
                <div>
                  <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                    <FileText className="w-4 h-4 text-[#00205B]" />
                    Documents &amp; Exceptions
                  </h4>
                  <p className="text-[#5B6472] text-[11px]">
                    Admin-configured mandatory document rules for {selectedType} — {selectedCategory}. Attach supporting documents or request authorized management exceptions with justification.
                  </p>
                </div>
                <div className="flex items-center gap-2">
                  <span className="px-2.5 py-1 rounded text-xs font-bold bg-blue-100 text-[#00205B]">
                    {documentsList.filter((d) => d.fileContent || d.fileName).length + supportingDocumentsList.filter((d) => d.fileContent || d.fileName).length} Attached (Pending Verification)
                  </span>
                  {collateralExceptions.length > 0 && (
                    <span className="px-2.5 py-1 rounded text-xs font-bold bg-amber-100 text-amber-800 flex items-center gap-1">
                      <Shield className="w-3 h-3 text-amber-600" />
                      {collateralExceptions.length} Exception(s) Requested
                    </span>
                  )}
                </div>
              </div>

              {/* SECTION A: Admin-Configured Mandatory Documents */}
              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2">
                    <span className="font-bold text-xs text-[#00205B]">Section A: Mandatory Documents (Admin-Configured Matrix)</span>
                    <span className="text-[10px] bg-blue-50 text-[#00205B] px-2 py-0.5 rounded font-semibold border border-blue-200">
                      Primary Source
                    </span>
                  </div>
                  <span className="text-[11px] text-amber-800 font-medium">
                    Mandatory documents required by Admin Policy must be attached or covered by an authorized exception request before submission.
                  </span>
                </div>

                {documentUploadError && (
                  <div className="p-3 bg-red-50 border border-red-200 rounded-lg flex items-start gap-2 text-red-800">
                    <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" />
                    <span className="flex-1 text-[11px]">{documentUploadError}</span>
                    <button type="button" onClick={() => setDocumentUploadError('')} className="font-bold">✕</button>
                  </div>
                )}

                <div className="bg-white rounded-lg border border-slate-200 overflow-hidden shadow-xs">
                  <table className="w-full text-left divide-y divide-slate-200 text-xs">
                    <thead className="bg-[#EFF5FB] text-slate-700 font-semibold">
                      <tr>
                        <th className="p-2.5">Document Requirement</th>
                        <th className="p-2.5">Admin Applicability / Rule</th>
                        <th className="p-2.5">Reference No</th>
                        <th className="p-2.5">Compliance Status</th>
                        <th className="p-2.5 text-right">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {documentsList.map((doc, idx) => {
                        const isAttached = !!(doc.fileContent || doc.fileName);
                        const matchingExc = collateralExceptions.find(
                          (e) =>
                            (doc.ruleId && e.ruleId === doc.ruleId) ||
                            docTypeMatches(doc.type, e.failedRequirement) ||
                            docTypeMatches(doc.type, e.documentType)
                        );

                        return (
                          <tr key={doc.id || idx} className="hover:bg-slate-50/70">
                            <td className="p-2.5 font-semibold text-[#00205B]">
                              <div className="flex items-center gap-1.5">
                                {doc.isMandatory && <span className="text-red-500 font-bold">*</span>}
                                <span>{doc.name}</span>
                              </div>
                              {doc.fileName && (
                                <div className="text-[10px] text-slate-500 font-mono mt-0.5">
                                  File: {doc.fileName} ({(Number(doc.fileSize || 102400) / 1024).toFixed(1)} KB)
                                </div>
                              )}
                              {matchingExc && !isAttached && (
                                <div className="text-[10px] text-amber-800 mt-1 bg-amber-50 p-1.5 rounded border border-amber-200 flex items-start gap-1">
                                  <Shield className="w-3 h-3 text-amber-600 shrink-0 mt-0.5" />
                                  <div>
                                    <span className="font-semibold">Exception Justification:</span> {matchingExc.reason}
                                    {matchingExc.validityDays ? ` (${matchingExc.validityDays} days grace period)` : ''}
                                    {matchingExc.evidenceDocument ? ` | Ref: ${matchingExc.evidenceDocument}` : ''}
                                  </div>
                                </div>
                              )}
                            </td>
                            <td className="p-2.5 text-slate-500 text-[11px] max-w-xs">{doc.remarks}</td>
                            <td className="p-2.5">
                              <input
                                type="text"
                                placeholder="Ref / Cert No"
                                value={doc.referenceNumber || ''}
                                onChange={(e) => {
                                  const val = e.target.value;
                                  setDocumentsList((prev) => {
                                    const c = [...prev];
                                    c[idx].referenceNumber = val;
                                    return c;
                                  });
                                }}
                                className="p-1 border border-slate-200 rounded text-[11px] w-28"
                              />
                            </td>
                            <td className="p-2.5">
                              {isAttached ? (
                                <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-emerald-100 text-emerald-800 flex items-center gap-1 w-fit">
                                  <CheckCircle2 className="w-3 h-3 text-emerald-600" /> Attached (Pending Verification)
                                </span>
                              ) : matchingExc ? (
                                <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-amber-100 text-amber-800 flex items-center gap-1 w-fit">
                                  <Shield className="w-3 h-3 text-amber-600" /> Exception Requested (Pending Approval)
                                </span>
                              ) : doc.isMandatory ? (
                                doc.exceptionAllowed === false ? (
                                  <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-red-100 text-red-800 flex items-center gap-1 w-fit" title="Admin policy prohibits exceptions for this document">
                                    <AlertTriangle className="w-3 h-3 text-red-600" /> Exception Prohibited (Admin Policy)
                                  </span>
                                ) : (
                                  <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-red-100 text-red-800 flex items-center gap-1 w-fit">
                                    <AlertTriangle className="w-3 h-3 text-red-600" /> Missing Mandatory
                                  </span>
                                )
                              ) : (
                                <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-slate-100 text-slate-600">
                                  Optional
                                </span>
                              )}
                            </td>
                            <td className="p-2.5 text-right">
                              <div className="flex items-center justify-end gap-1.5">
                                {/* Upload / Replace button */}
                                <label className={`inline-flex items-center gap-1 px-2.5 py-1 bg-[#00205B] text-white rounded text-[11px] font-bold hover:bg-[#00205B] transition shadow-xs ${canSubmitWizard ? 'cursor-pointer' : 'opacity-50 cursor-not-allowed pointer-events-none'}`}>
                                  <Upload className="w-3 h-3" />
                                  <span>{doc.fileName ? 'Replace' : 'Upload'}</span>
                                  <input
                                    type="file"
                                    onChange={(e) => handleDocumentFileChange(idx, e)}
                                    className="hidden"
                                    disabled={!canSubmitWizard}
                                  />
                                </label>

                                {doc.fileName && (
                                  <button
                                    type="button"
                                    onClick={() =>
                                      setPreviewExistingAttachment({
                                        fileName: doc.fileName || doc.name,
                                        fileSize: doc.fileSize || 0,
                                        fileContent: doc.fileContent || '',
                                        mimeType: doc.mimeType || 'application/octet-stream',
                                        requirementName: doc.name,
                                        documentId: doc.persistedDocId,
                                      })
                                    }
                                    className="inline-flex items-center gap-1 px-2 py-1 border border-blue-300 text-[#00205B] rounded text-[11px] font-semibold hover:bg-blue-50"
                                    title="Preview attached file"
                                  >
                                    <Eye className="w-3 h-3" />
                                    Preview
                                  </button>
                                )}

                                {doc.fileName && (
                                  <button
                                    type="button"
                                    onClick={() => removeMandatoryFile(idx)}
                                    disabled={!canSubmitWizard}
                                    className="px-2 py-1 border border-red-300 text-red-700 rounded text-[11px] font-semibold hover:bg-red-50 disabled:opacity-50"
                                    title="Remove attached file"
                                  >
                                    Remove File
                                  </button>
                                )}

                                {/* Request Exception Button (if mandatory and not attached) */}
                                {!isAttached && doc.isMandatory && !matchingExc && (
                                  doc.exceptionAllowed === false ? (
                                    <span
                                      className="inline-flex items-center gap-1 px-2 py-1 bg-slate-100 text-slate-500 rounded text-[10px] font-semibold border border-slate-300 cursor-not-allowed"
                                      title="Admin policy prohibits exceptions for this document. File upload is mandatory."
                                    >
                                      <XCircle className="w-3 h-3 text-red-500" />
                                      <span>No Exception</span>
                                    </span>
                                  ) : (
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setActiveModalException({
                                          ruleId: doc.ruleId,
                                          documentType: doc.type,
                                          isEdit: false,
                                        });
                                        setModalExceptionReason('');
                                        setModalExceptionComments('');
                                        setModalExceptionDays(30);
                                        setModalExceptionEvidence('');
                                      }}
                                      disabled={!canSubmitWizard} className="inline-flex items-center gap-1 px-2.5 py-1 bg-amber-600 text-white rounded text-[11px] font-bold hover:bg-amber-700 transition shadow-xs disabled:opacity-60"
                                    >
                                      <Shield className="w-3 h-3" />
                                      <span>Request Exception</span>
                                    </button>
                                  )
                                )}

                                {/* Edit / Remove Exception Buttons */}
                                {matchingExc && !isAttached && (
                                  <>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setActiveModalException({
                                          ruleId: doc.ruleId,
                                          documentType: doc.type,
                                          isEdit: true,
                                        });
                                        setModalExceptionReason(matchingExc.reason);
                                        setModalExceptionComments(matchingExc.comments || '');
                                        setModalExceptionDays(matchingExc.validityDays || 30);
                                        setModalExceptionEvidence(matchingExc.evidenceDocument || '');
                                      }}
                                      disabled={!canSubmitWizard} className="px-2 py-1 border border-amber-300 text-amber-800 rounded text-[11px] font-semibold hover:bg-amber-50 disabled:opacity-60"
                                    >
                                      Edit
                                    </button>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setCollateralExceptions((prev) =>
                                          prev.filter(
                                            (e) =>
                                              !(
                                                (doc.ruleId && e.ruleId === doc.ruleId) ||
                                                docTypeMatches(doc.type, e.failedRequirement) ||
                                                docTypeMatches(doc.type, e.documentType)
                                              )
                                          )
                                        );
                                      }}
                                      disabled={!canSubmitWizard} className="px-2 py-1 border border-red-300 text-red-700 rounded text-[11px] font-semibold hover:bg-red-50 disabled:opacity-60"
                                      title="Cancel exception request"
                                    >
                                      Remove
                                    </button>
                                  </>
                                )}
                              </div>
                            </td>
                          </tr>
                        );
                      })}

                      {documentsList.length === 0 && (
                        <tr>
                          <td colSpan={5} className="p-6 text-center text-slate-500">
                            <CheckCircle2 className="w-8 h-8 text-emerald-500 mx-auto mb-2" />
                            <p className="font-semibold text-slate-700">No Admin Mandatory Document Rules Configured</p>
                            <p className="text-[11px] text-slate-500 mt-0.5">
                              The administrator has not marked any documents as mandatory for {selectedType} — &quot;{selectedCategory}&quot;. Registration can proceed without document attachments.
                            </p>
                          </td>
                        </tr>
                      )}
                    </tbody>
                  </table>
                </div>
              </div>

              {/* SECTION B: Other Supporting Documents */}
              <div className="space-y-2 pt-2 border-t border-slate-200">
                <div className="flex items-center justify-between">
                  <div>
                    <span className="font-bold text-xs text-[#00205B]">Section B: Other Supporting Documents (Optional / Ad-Hoc)</span>
                    <p className="text-[10px] text-slate-500">
                      Attach auxiliary documentation (site photos, power of attorney, board resolutions, marriage certificates, spouse consent). These documents will be preserved in DMS but do not substitute for Admin mandatory rules.
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => {
                      setSupportingDocForm({
                        name: '',
                        type: 'Other Supporting Document',
                        referenceNumber: '',
                        documentDate: regDate,
                        expiryDate: '',
                        issuingAuthority: '',
                        remarks: '',
                        verificationStatus: 'Pending Verification',
                      });
                      setShowAddSupportingDocModal(true);
                    }}
                    disabled={!canSubmitWizard} className="px-3 py-1.5 bg-[#00205B] text-white rounded text-xs font-bold hover:bg-[#00205B] flex items-center gap-1 shadow-xs transition disabled:opacity-60"
                  >
                    <Plus className="w-3.5 h-3.5" />
                    <span>+ Add Other Supporting Document</span>
                  </button>
                </div>

                <div className="bg-white rounded-lg border border-slate-200 overflow-hidden shadow-xs">
                  <table className="w-full text-left divide-y divide-slate-200 text-xs">
                    <thead className="bg-[#F8FAFC] text-slate-700 font-semibold">
                      <tr>
                        <th className="p-2.5">Document Name</th>
                        <th className="p-2.5">Document Type</th>
                        <th className="p-2.5">Reference No</th>
                        <th className="p-2.5">Issuing Authority</th>
                        <th className="p-2.5">File Details</th>
                        <th className="p-2.5">Compliance Status</th>
                        <th className="p-2.5 text-right">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {supportingDocumentsList.map((sDoc, sIdx) => (
                        <tr key={sDoc.id || sIdx} className="hover:bg-slate-50/70">
                          <td className="p-2.5 font-semibold text-[#00205B]">{sDoc.name}</td>
                          <td className="p-2.5 text-slate-600">{sDoc.type}</td>
                          <td className="p-2.5 font-mono text-slate-700">{sDoc.referenceNumber || '—'}</td>
                          <td className="p-2.5 text-slate-600">{sDoc.issuingAuthority || '—'}</td>
                          <td className="p-2.5 font-mono text-[11px] text-slate-500">
                            {sDoc.fileName ? `${sDoc.fileName} (${(Number(sDoc.fileSize || 102400) / 1024).toFixed(1)} KB)` : 'No file'}
                          </td>
                          <td className="p-2.5">
                            <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-blue-100 text-[#00205B] flex items-center gap-1 w-fit">
                              <CheckCircle2 className="w-3 h-3 text-[#00205B]" /> Attached (Pending Verification)
                            </span>
                          </td>
                          <td className="p-2.5 text-right">
                            <div className="flex items-center justify-end gap-1.5">
                              {sDoc.fileName && (
                                <button
                                  type="button"
                                  onClick={() =>
                                    setPreviewExistingAttachment({
                                      fileName: sDoc.fileName || sDoc.name,
                                      fileSize: sDoc.fileSize || 0,
                                      fileContent: sDoc.fileContent || '',
                                      mimeType: sDoc.mimeType || 'application/octet-stream',
                                      requirementName: sDoc.name,
                                      documentId: sDoc.persistedDocId,
                                    })
                                  }
                                  className="inline-flex items-center gap-1 px-2 py-1 border border-blue-300 text-[#00205B] rounded text-[11px] font-semibold hover:bg-blue-50"
                                >
                                  <Eye className="w-3 h-3" />
                                  Preview
                                </button>
                              )}
                              <button
                                type="button"
                                onClick={() => {
                                  setSupportingDocumentsList((prev) => prev.filter((_, idx) => idx !== sIdx));
                                }}
                                disabled={!canSubmitWizard} className="px-2 py-1 border border-red-300 text-red-700 rounded text-[11px] font-semibold hover:bg-red-50 disabled:opacity-60"
                              >
                                Remove
                              </button>
                            </div>
                          </td>
                        </tr>
                      ))}
                      {supportingDocumentsList.length === 0 && (
                        <tr>
                          <td colSpan={7} className="p-4 text-center text-slate-400">
                            No additional supporting documents added. Click &quot;+ Add Other Supporting Document&quot; above to attach supplementary files.
                          </td>
                        </tr>
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            </div>
          )}

          {/* =========================================================================
              STEP 2B: FACILITY LINKAGE AND ALLOCATIONS
              ========================================================================= */}
          {currentStep === 2 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3 flex justify-between items-center">
                <div>
                  <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                    <Link2 className="w-4 h-4 text-[#00205B]" />
                    Facility Linkage &amp; Cross-Collateralization <span className="text-[10px] font-normal text-slate-500">(Optional)</span>
                  </h4>
                  <p className="text-[#5B6472] text-[11px]">
                    Optionally link this collateral to one or more CBS loan accounts, or leave unselected to register unlinked collateral.
                  </p>
                </div>
                <div className="text-right">
                  <span className="text-[10px] text-slate-500 block">AVAILABLE COLLATERAL VALUE</span>
                  <span className="font-mono font-extrabold text-[#00205B] text-sm">
                    ETB {formatEtbNumber(collateralValueForAllocation)}
                  </span>
                  <span className="text-[10px] text-slate-500 block mt-0.5">
                    {showLandValuation
                      ? `Net ${formatEtbNumber(netCollateralValue)} + Location ${formatEtbNumber(locationValue)}`
                      : `Net Security Value ${formatEtbNumber(netCollateralValue)}`}
                  </span>
                </div>
              </div>

              {/* Capacity Usage Gauge */}
              <div className="p-3 bg-white border border-slate-200 rounded-lg space-y-2">
                <div className="flex justify-between text-xs font-semibold">
                  <span>Total Allocated: <strong className="font-mono text-[#00205B]">ETB {formatEtbNumber(totalAllocated)}</strong></span>
                  <span className={isAllocationOverflow ? 'text-red-600 font-bold' : 'text-slate-600'}>
                    Remaining Capacity: <strong className="font-mono">ETB {formatEtbNumber(remainingCapacity)}</strong>
                  </span>
                </div>
                <div className="w-full bg-slate-200 h-2.5 rounded-full overflow-hidden">
                  <div
                    className={`h-full transition-all ${isAllocationOverflow ? 'bg-red-600' : 'bg-[#00205B]'
                      }`}
                    style={{
                      width: `${Math.min(100, collateralValueForAllocation > 0 ? (totalAllocated / collateralValueForAllocation) * 100 : 0)}%`,
                    }}
                  />
                </div>
                {isAllocationOverflow && (
                  <div className="p-2.5 bg-amber-50 border border-amber-300 rounded-lg text-[11px] text-amber-950 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                    <div className="flex items-start gap-1.5">
                      <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                      <div>
                        <div className="font-bold text-red-700">
                          Allocation Capacity Rule (100% Cap Exceeded: {collateralValueForAllocation > 0 ? ((totalAllocated / collateralValueForAllocation) * 100).toFixed(1) : '0.0'}%)
                        </div>
                        <div>
                          Total allocated ETB {formatEtbNumber(totalAllocated)} exceeds available capacity ETB {formatEtbNumber(collateralValueForAllocation)} by ETB {formatEtbNumber(totalAllocated - collateralValueForAllocation)}.
                          To allocate more than 100%, submit a <strong>Capacity Overflow Exception</strong> for <strong>RM or Branch Manager (BRMGR)</strong> approval.
                        </div>
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        setExceptionForm((prev) => ({
                          ...prev,
                          exceptionType: 'Capacity Overflow',
                          failedRequirement: 'Collateral Capacity Overflow (>100% Allocation)',
                        }));
                        setCurrentStep(3);
                        dispatchInAppToast('Prefilled Capacity Overflow Exception in Step 3 for RM / BRMGR approval.', 'info', 'Over-100% Exception');
                      }}
                      className="shrink-0 px-3 py-1.5 bg-amber-600 hover:bg-amber-700 text-white rounded font-bold text-[11px] shadow-2xs"
                    >
                      Request &gt;100% Exception (RM / BRMGR)
                    </button>
                  </div>
                )}
              </div>

              {/* CBS Facilities Table */}
              <div className="bg-white rounded-lg border border-slate-200 overflow-hidden shadow-xs">
                <div className="p-3 bg-slate-50 border-b border-slate-200 flex justify-between items-center">
                  <span className="font-bold text-slate-700 text-xs">Eligible Borrower Facilities ({eligibleLoans.length})</span>
                  <input
                    type="text"
                    placeholder="Filter facilities by reference or type..."
                    value={facilitySearchQuery}
                    onChange={(e) => setFacilitySearchQuery(e.target.value)}
                    className="p-1 px-2 border border-slate-300 rounded text-xs w-64 bg-white"
                  />
                </div>

                <table className="w-full text-left divide-y divide-slate-200 text-xs">
                  <thead className="bg-[#EFF5FB] text-slate-700 font-semibold">
                    <tr>
                      <th className="p-2.5 text-center w-10">Link</th>
                      <th className="p-2.5">Facility Reference</th>
                      <th className="p-2.5">Product Type</th>
                      <th className="p-2.5">Sanctioned Limit</th>
                      <th className="p-2.5">Outstanding Balance</th>
                      <th className="p-2.5">Linkage Type</th>
                      <th className="p-2.5">Allocated Security (ETB)</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {eligibleLoans.map((loan) => {
                      const isLinked = selectedFacilityIds.includes(loan.id);
                      return (
                        <tr key={loan.id} className={isLinked ? 'bg-blue-50/40' : 'hover:bg-slate-50'}>
                          <td className="p-2.5 text-center">
                            <input
                              type="checkbox"
                              checked={isLinked}
                              onChange={(e) => {
                                if (e.target.checked) {
                                  setSelectedFacilityIds([...selectedFacilityIds, loan.id]);
                                  const alloc = Math.min(
                                    loan.outstandingBalance || loan.sanctionedLimit || 1000000,
                                    remainingCapacity > 0 ? remainingCapacity : 1000000
                                  );
                                  setFacilityAllocations({ ...facilityAllocations, [loan.id]: alloc });
                                  setFacilityLinkageTypes({ ...facilityLinkageTypes, [loan.id]: 'Primary' });
                                } else {
                                  setSelectedFacilityIds(selectedFacilityIds.filter((id) => id !== loan.id));
                                  const copy = { ...facilityAllocations };
                                  delete copy[loan.id];
                                  setFacilityAllocations(copy);
                                }
                              }}
                              className="w-4 h-4 text-[#00205B] rounded"
                            />
                          </td>
                          <td className="p-2.5 font-mono font-bold text-[#00205B]">{loan.loanReference}</td>
                          <td className="p-2.5">{loan.facilityType || 'Term Loan'}</td>
                          <td className="p-2.5 font-mono">ETB {formatEtbNumber(loan.sanctionedLimit)}</td>
                          <td className="p-2.5 font-mono font-semibold">ETB {formatEtbNumber(loan.outstandingBalance)}</td>
                          <td className="p-2.5">
                            {isLinked ? (() => {
                              const hasExistingPrimary = (initialLinks || []).some(
                                (l) => l.status && !['Draft', 'Rejected', 'Released', 'Historical', 'Ended', 'Cancelled'].includes(l.status)
                              );
                              const autoRank = !hasExistingPrimary && selectedFacilityIds.indexOf(loan.id) === 0 ? 'Primary' : 'Secondary';
                              return (
                                <span className={`px-2 py-0.5 rounded text-[11px] font-bold border ${
                                  autoRank === 'Primary'
                                    ? 'bg-blue-50 text-blue-800 border-blue-200'
                                    : 'bg-slate-100 text-slate-700 border-slate-300'
                                }`}>
                                  {autoRank} (Auto)
                                </span>
                              );
                            })() : (
                              <span className="text-slate-400">—</span>
                            )}
                          </td>
                          <td className="p-2.5">
                            {isLinked ? (
                              <AmountInput
                                value={facilityAllocations[loan.id]}
                                onChange={(val) => setFacilityAllocations({ ...facilityAllocations, [loan.id]: val || 0 })}
                                placeholder="Enter allocation"
                                className="w-36 py-1 px-1.5 text-xs font-bold"
                              />
                            ) : (
                              <span className="text-slate-400">—</span>
                            )}
                          </td>
                        </tr>
                      );
                    })}
                    {eligibleLoans.length === 0 && (
                      <tr>
                        <td colSpan={7} className="p-4 text-center text-slate-400">
                          No eligible facilities found for this borrower in Core Banking records.
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* STEP 3A: Mandatory Requirements & Exception Guidance (backend handles business validation on submit) */}
          {currentStep === 3 && preValidationResult && !preValidationResult.valid && (preValidationResult.hasHardBlock || preValidationResult.canSubmitAsException) && (
            <div className={`p-3.5 rounded-lg border flex flex-wrap items-center justify-between gap-3 ${preValidationResult.hasHardBlock ? 'bg-red-50 border-red-200 text-red-900' : 'bg-amber-50 border-amber-200 text-amber-900'}`}>
              <div className="flex items-start gap-2 text-xs">
                <AlertTriangle className={`w-4 h-4 shrink-0 mt-0.5 ${preValidationResult.hasHardBlock ? 'text-red-600' : 'text-amber-600'}`} />
                <div>
                  <div className="font-bold">
                    {preValidationResult.hasHardBlock ? 'Mandatory Requirement Missing' : 'Missing Requirement — Upload Document or Request Exception'}
                  </div>
                  {preValidationResult.summaryMessage && (
                    <div className="text-[11px] mt-0.5">{preValidationResult.summaryMessage}</div>
                  )}
                </div>
              </div>
              <button
                type="button"
                onClick={runPreValidation}
                disabled={isValidating}
                className="px-2.5 py-1 bg-white border border-slate-300 text-slate-700 rounded text-[11px] font-semibold hover:bg-slate-50 flex items-center gap-1"
              >
                <RefreshCw className={`w-3 h-3 ${isValidating ? 'animate-spin' : ''}`} />
                <span>Refresh</span>
              </button>
            </div>
          )}

          {/* =========================================================================
              STEP 3B: FINAL REVIEW AND SUBMISSION (TOP SECTION)
              ========================================================================= */}
          {currentStep === 3 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3 flex justify-between items-center">
                <div>
                  <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                    <Award className="w-4 h-4 text-[#00205B]" />
                    Comprehensive Final Review &amp; Maker-Checker Submission
                  </h4>
                  <p className="text-[#5B6472] text-[11px]">
                    Verify all registration data across classification, borrower, legal ownership, valuation, security rank, facilities, and documents.
                  </p>
                </div>
              </div>

              {submissionResult ? (
                <div className="p-6 bg-emerald-50 border border-emerald-200 rounded-lg text-center space-y-3">
                  <CheckCircle2 className="w-12 h-12 text-emerald-600 mx-auto" />
                  <h4 className="font-bold text-emerald-900 text-base">Collateral Successfully Registered!</h4>
                  <p className="text-emerald-800 text-xs max-w-lg mx-auto">{submissionResult.message}</p>
                  <div className="p-3 bg-white rounded border border-emerald-200 text-slate-700 text-xs max-w-md mx-auto space-y-1">
                    <div><strong>Asset Code:</strong> {submissionResult.collateral?.code}</div>
                    <div>
                      <strong>Status:</strong>{' '}
                      <span className={`font-bold ${submissionResult.submissionType === 'EXCEPTION_BASED' ? 'text-amber-700' : 'text-emerald-700'}`}>
                        {submissionResult.collateral?.status || (submissionResult.submissionType === 'EXCEPTION_BASED' ? 'Pending Exception Approval' : 'Pending Approval')}
                      </span>
                    </div>
                    <div><strong>Submission Type:</strong> <span className="font-semibold">{submissionResult.submissionType || 'NORMAL'}</span></div>
                    {submissionResult.exceptionsCount ? (
                      <div><strong>Exceptions Created:</strong> <span className="font-bold text-amber-700">{submissionResult.exceptionsCount} request(s)</span></div>
                    ) : null}
                    <div><strong>Workflow Task ID:</strong> <span className="font-mono text-[#00205B]">{submissionResult.workflowTaskId || 'Pending Checker'}</span></div>
                    <div><strong>Segregation of Duties:</strong> Awaiting independent four-eyes authorization by Checker / Approver.</div>
                  </div>
                  <button
                    type="button"
                    onClick={onClose}
                    disabled={isSubmittingFinal}
                    className="px-5 py-2 bg-[#00205B] text-white rounded-lg font-bold hover:bg-[#00205B] text-xs shadow-md disabled:opacity-60"
                  >
                    Close Wizard
                  </button>
                </div>
              ) : (
                <div className="space-y-3">
                  {/* Optional ESG Risk Review (#4) */}
                  <label className="flex items-start gap-3 p-3.5 rounded-lg border border-slate-200 bg-slate-50/80 hover:bg-slate-50 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={requiresEsgReview}
                      onChange={(e) => setRequiresEsgReview(e.target.checked)}
                      className="mt-0.5 w-4 h-4 text-[#00205B] rounded border-slate-300"
                    />
                    <div className="text-xs">
                      <div className="font-bold text-[#101828]">Requires ESG Risk Review</div>
                      <p className="text-[11px] text-[#5B6472] mt-0.5">
                        Select this option if this transaction requires ESG review by the Risk Department.
                      </p>
                    </div>
                  </label>

                  {/* Executive Submission Compliance Banner */}
                  {(() => {
                    const outstandingDocuments = dynamicDocumentChecklist.filter(
                      (item) => item.isMandatory && !documentsList.some((d) => docTypeMatches(item.type, d.type) && (d.fileContent || d.fileName))
                    );
                    const unhandledMandatoryDocs = outstandingDocuments.filter(
                      (item) => !collateralExceptions.some(
                        (e) => (item.ruleId && e.ruleId === item.ruleId) || docTypeMatches(item.type, e.failedRequirement) || docTypeMatches(item.type, e.documentType)
                      )
                    );
                    const isCapacityBlocked = isAllocationOverflow && !collateralExceptions.some((e) => e.failedRequirement?.toLowerCase().includes('capacity') || e.exceptionType?.toLowerCase().includes('capacity'));

                    if (isCapacityBlocked) {
                      return (
                        <div className="p-3 bg-red-50 border border-red-300 rounded-lg flex items-start justify-between gap-3 text-red-900">
                          <div className="flex items-start gap-2.5">
                            <XCircle className="w-5 h-5 text-red-600 shrink-0 mt-0.5" />
                            <div>
                              <h5 className="font-bold text-xs">Submission Blocked: Facility Allocation Exceeds Available Collateral Value</h5>
                              <p className="text-[11px] text-red-800 mt-0.5">
                                Total allocated security (ETB {formatEtbNumber(totalAllocated)}) exceeds available collateral value (net value ETB {formatEtbNumber(netCollateralValue)} + location value ETB {formatEtbNumber(locationValue)} = ETB {formatEtbNumber(collateralValueForAllocation)}) by ETB {formatEtbNumber(totalAllocated - collateralValueForAllocation)}.
                              </p>
                              <p className="text-[10px] text-red-600 mt-1">
                                Adjust facility allocations in Step 2 or request a Collateral Capacity Overflow Waiver below.
                              </p>
                            </div>
                          </div>
                          <button type="button" onClick={() => setCurrentStep(2)} className="px-3 py-1 bg-red-600 text-white rounded font-bold hover:bg-red-700 text-xs shrink-0 shadow-xs">
                            Go to Step 2 →
                          </button>
                        </div>
                      );
                    }

                    if (unhandledMandatoryDocs.length > 0) {
                      return (
                        <div className="p-3 bg-red-50 border border-red-300 rounded-lg flex items-start justify-between gap-3 text-red-900">
                          <div className="flex items-start gap-2.5">
                            <XCircle className="w-5 h-5 text-red-600 shrink-0 mt-0.5" />
                            <div>
                              <h5 className="font-bold text-xs">Submission Blocked: Missing Admin-Assigned Mandatory Document(s)</h5>
                              <p className="text-[11px] text-red-800 mt-0.5">
                                The following mandatory documents configured by Admin Policy must be attached or covered by an authorized exception request before submission:
                              </p>
                              <ul className="list-disc list-inside mt-1 space-y-0.5 text-[11px] font-semibold text-red-800">
                                {unhandledMandatoryDocs.map((doc, i) => <li key={i}>{doc.name}</li>)}
                              </ul>
                            </div>
                          </div>
                          <button type="button" onClick={() => setCurrentStep(2)} className="px-3 py-1 bg-red-600 text-white rounded font-bold hover:bg-red-700 text-xs shrink-0 shadow-xs">
                            Go to Step 2 →
                          </button>
                        </div>
                      );
                    }

                    if (collateralExceptions.length > 0) {
                      return (
                        <div className="p-3 bg-amber-50 border border-amber-300 rounded-lg flex items-start gap-2.5 text-amber-900">
                          <Shield className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
                          <div className="flex-1">
                            <h5 className="font-bold text-xs flex items-center gap-1.5">
                              <span>Exception-Based Submission Mode</span>
                              <span className="px-1.5 py-0.2 bg-amber-200 text-amber-900 rounded text-[10px] font-bold">
                                {collateralExceptions.length} Exception(s)
                              </span>
                            </h5>
                            <p className="text-[11px] text-amber-800 mt-0.5">
                              This registration includes {collateralExceptions.length} justified exception request(s) and will be routed to the Admin-configured approver with status Pending Exception Approval.
                            </p>
                            <div className="mt-1.5 flex flex-wrap gap-1.5">
                              {collateralExceptions.map((exc, i) => (
                                <span key={i} className="inline-flex items-center gap-1 px-2 py-0.5 bg-white border border-amber-300 rounded text-[10px] font-medium text-amber-800">
                                  <Shield className="w-2.5 h-2.5 text-amber-600" />
                                  <span>{exc.failedRequirement}: {exc.reason} ({exc.validityDays || 30} days)</span>
                                </span>
                              ))}
                            </div>
                          </div>
                        </div>
                      );
                    }

                    return (
                      <div className="p-3 bg-emerald-50 border border-emerald-300 rounded-lg flex items-center gap-2.5 text-emerald-900">
                        <CheckCircle2 className="w-5 h-5 text-emerald-600 shrink-0" />
                        <div>
                          <h5 className="font-bold text-xs">All Admin-configured mandatory documents are attached</h5>
                          <p className="text-[11px] text-emerald-800 mt-0.5">
                            The registration will be submitted for {requiresEsgReview ? 'ESG Risk Review (Risk Dept) followed by ' : 'standard '}Maker-Checker authorization with status Pending Approval.
                          </p>
                        </div>
                      </div>
                    );
                  })()}
                  {/* Summary Grid Cards (9 Comprehensive Sections) */}
                  <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                    {/* Card 1: Initiation */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <Shield className="w-3.5 h-3.5 text-[#00205B]" /> 1. Registration Initiation
                      </span>
                      <div className="space-y-1 text-[11px] text-slate-700">
                        <div>Ref: <strong className="font-mono">{regCode}</strong></div>
                        <div>Date: <strong>{regDate}</strong></div>
                        <div>Collateral Type: <strong>{selectedType}</strong></div>
                        <div>Collateral Category: <strong>{selectedCategory}</strong></div>
                        <div>Branch: <strong>{selectedBranch}</strong></div>
                        <div>Segment: <strong>{selectedSegment}</strong></div>
                      </div>
                    </div>

                    {/* Card 2: Borrower */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <User className="w-3.5 h-3.5 text-[#00205B]" /> 2. Borrower Information
                      </span>
                      <div className="space-y-1 text-[11px] text-slate-700">
                        <div>Name: <strong>{selectedBorrower?.name || 'N/A'}</strong></div>
                        <div>CIF: <strong className="font-mono">{selectedBorrower?.cif || selectedBorrower?.id || 'N/A'}</strong></div>
                        <div>Type: <strong>{selectedBorrower?.customerType || 'Corporate'}</strong></div>
                        <div>TIN: <strong className="font-mono">{selectedBorrower?.taxIdNo || 'N/A'}</strong></div>
                      </div>
                    </div>

                    {/* Card 3: Legal Owner */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <Users className="w-3.5 h-3.5 text-[#00205B]" /> 3. Legal Collateral Owner
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Ownership Type: <strong className="text-[#00205B]">{ownershipType}</strong></div>
                        {ownershipType === 'Borrower-owned' && (
                          <div>Owner: Same as borrower (100% share)</div>
                        )}
                        {ownershipType === 'Third-party-owned' && (
                          <div>
                            Owner: <strong>{tpIsExistingCustomer ? selectedTpCustomer?.name : tpOwnerForm.name}</strong> | Rel: <strong>{tpOwnerForm.relationshipToBorrower}</strong>
                          </div>
                        )}
                        {ownershipType === 'Jointly-owned' && (
                          <div>Joint Co-Owners: {jointOwners.map((o) => `${o.name} (${o.percentage}%)`).join(', ')}</div>
                        )}
                      </div>
                    </div>

                    {/* Card 4: Valuation & NSV */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <DollarSign className="w-3.5 h-3.5 text-[#00205B]" /> 4. Valuation &amp; Net Value
                      </span>
                      <div className="space-y-1 text-[11px] text-slate-700">
                        <div>Assessed: <strong>ETB {formatEtbNumber(bankAssessedValue)}</strong></div>
                        {showLandValuation && (
                          <div>Location / Land Value: <strong>ETB {formatEtbNumber(locationValue)}</strong></div>
                        )}
                        <div>Haircut: <strong>{haircutPct}%</strong></div>
                        <div className="pt-1 border-t border-slate-100 flex justify-between font-bold">
                          <span>Available Capacity:</span>
                          <span className="font-mono text-[#00205B]">ETB {formatEtbNumber(collateralValueForAllocation)}</span>
                        </div>
                      </div>
                    </div>

                    {/* Card 5: Security Rank */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <Award className="w-3.5 h-3.5 text-[#00205B]" /> 5. Security Rank
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Rank: <strong className="text-[#00205B]">{securityRank ? `${securityRank} Degree` : 'Not selected'}</strong></div>
                        {securityRank === '2nd' && firstDegreeHolderName && (
                          <div>1st-Degree Holding Bank: <strong>{firstDegreeHolderName}</strong> (Bal: ETB {formatEtbNumber(firstDegreeOutstandingBalance)})</div>
                        )}
                        {bankNotedAsSecondMortgagee && (
                          <div className="text-emerald-700 font-bold">✓ Dashen Bank noted as 2nd mortgagee in registry</div>
                        )}
                      </div>
                    </div>

                    {/* Card 6: Mandatory Documents */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <FileText className="w-3.5 h-3.5 text-[#00205B]" /> 6. Mandatory Documents Compliance
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Admin Rules: <strong>{dynamicDocumentChecklist.filter(d => d.isMandatory).length} configured</strong></div>
                        <div>Attached: <strong>{documentsList.filter(d => d.isMandatory && (d.fileContent || d.fileName)).length}</strong> (Pending Verification)</div>
                        {collateralExceptions.length > 0 && (
                          <div className="text-amber-700 font-semibold">
                            Exceptions: <strong>{collateralExceptions.length}</strong> (Awaiting Approval)
                          </div>
                        )}
                      </div>
                    </div>

                    {/* Card 7: Other Supporting Documents */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <FileText className="w-3.5 h-3.5 text-blue-600" /> 7. Supporting Documents (Ad-Hoc)
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Auxiliary Attached: <strong>{supportingDocumentsList.length}</strong></div>
                        {supportingDocumentsList.length > 0 ? (
                          <div className="flex flex-wrap gap-1 mt-1 max-h-16 overflow-y-auto">
                            {supportingDocumentsList.map((sd, i) => (
                              <span key={i} className="px-1.5 py-0.5 bg-blue-50 text-blue-800 rounded text-[10px] border border-blue-200 font-medium truncate max-w-[120px]" title={sd.name}>
                                {sd.name}
                              </span>
                            ))}
                          </div>
                        ) : (
                          <div className="text-slate-400 italic text-[10px]">None attached (optional)</div>
                        )}
                      </div>
                    </div>

                    {/* Card 8: Facilities & Cross-Collateralization */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <Link2 className="w-3.5 h-3.5 text-[#00205B]" /> 8. Facilities &amp; Allocation
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Linked Accounts: <strong>{selectedFacilityIds.length}</strong></div>
                        <div>Total Allocated: <strong className="font-mono text-[#00205B]">ETB {formatEtbNumber(totalAllocated)}</strong></div>
                        {isAllocationOverflow ? (
                          <div className="text-red-600 font-bold">Overflow: ETB {formatEtbNumber(totalAllocated - collateralValueForAllocation)}</div>
                        ) : (
                          <div className="text-emerald-700 font-semibold">Remaining: ETB {formatEtbNumber(remainingCapacity)}</div>
                        )}
                      </div>
                    </div>

                    {/* Card 9: Dual-Control Routing */}
                    <div className="p-3 bg-white border border-slate-200 rounded-lg shadow-xs">
                      <span className="font-bold text-[#00205B] text-xs flex items-center gap-1 border-b pb-1 mb-2">
                        <Shield className="w-3.5 h-3.5 text-emerald-600" /> 9. Segregation of Duties
                      </span>
                      <div className="text-[11px] text-slate-700 space-y-1">
                        <div>Maker: <strong>{currentUser.username}</strong> ({currentUser.role})</div>
                        <div>Target Status: <span className="font-bold text-[#00205B]">{collateralExceptions.length > 0 ? 'Pending Exception Approval' : 'Pending Approval'}</span></div>
                        {requiresEsgReview && (
                          <div className="text-[10px] font-semibold text-indigo-700">
                            ESG Risk Review: Risk Dept stage prior to Checker
                          </div>
                        )}
                        <div className="text-[10px] text-slate-500 pt-1 border-t">
                          Pending checker approval.
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* =========================================================================
              STEP 3C: EXCEPTION REQUEST AND MANAGEMENT (BOTTOM SECTION PER #3)
              ========================================================================= */}
          {currentStep === 3 && (
            <div className="space-y-4">
              <div className="border-b border-slate-200 pb-3">
                <h4 className="font-bold text-[#101828] text-sm flex items-center gap-2">
                  <Shield className="w-4 h-4 text-amber-600" />
                  Exception Request &amp; Management
                </h4>
                <p className="text-[#5B6472] text-[11px]">
                  Submit an authorized management exception for missing mandatory documents or policy waivers (such as capacity limit adjustments).
                </p>
              </div>

              {exceptionError && (
                <div className="p-3 bg-red-50 border border-red-200 rounded-lg flex items-start gap-2 text-red-800">
                  <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" />
                  <div className="flex-1">
                    <div className="font-bold text-xs">Exception request could not be submitted</div>
                    <div className="text-[11px] mt-0.5">{exceptionError}</div>
                  </div>
                  <button type="button" onClick={() => setExceptionError('')} className="text-red-500 font-bold">✕</button>
                </div>
              )}

              {/* List of existing requested exceptions */}
              {collateralExceptions.length > 0 && (
                <div className="space-y-2">
                  <div className="flex items-center justify-between">
                    <span className="font-bold text-xs text-[#00205B] flex items-center gap-1.5">
                      <Shield className="w-3.5 h-3.5 text-amber-600" />
                      Exceptions in Current Registration Package ({collateralExceptions.length})
                    </span>
                    <span className="text-[10px] text-amber-800 bg-amber-100 px-2 py-0.5 rounded font-semibold">
                      {collateralExceptions.some((e) => (e.exceptionType || '').toLowerCase().includes('capacity'))
                        ? 'Routed to RM or Branch Manager (BRMGR) / Configured Approver'
                        : 'Requires configured exception approval'}
                    </span>
                  </div>
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
                    {collateralExceptions.map((exc, idx) => (
                      <div key={idx} className="p-3 bg-amber-50/60 border border-amber-200 rounded-lg space-y-1.5 text-xs shadow-2xs">
                        <div className="flex items-center justify-between">
                          <span className="font-bold text-amber-900">{exc.failedRequirement || exc.documentType}</span>
                          <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-amber-200 text-amber-900">
                            Pending Exception Approval
                          </span>
                        </div>
                        <div className="text-[11px] text-slate-700">
                          <strong>Justification:</strong> {exc.reason}
                        </div>
                        {exc.comments && (
                          <div className="text-[11px] text-slate-600">
                            <strong>Mitigation:</strong> {exc.comments}
                          </div>
                        )}
                        <div className="flex items-center justify-between text-[10px] text-slate-500 pt-1 border-t border-amber-100">
                          <span>Grace Period: {exc.validityDays || 30} days {exc.evidenceDocument ? `| Ref: ${exc.evidenceDocument}` : ''}</span>
                          <button
                            type="button"
                            onClick={() => {
                              setCollateralExceptions((prev) => prev.filter((_, i) => i !== idx));
                            }}
                            className="text-red-600 hover:text-red-800 font-semibold"
                          >
                            Remove
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {exceptionSubmitted ? (
                <div className="p-6 bg-emerald-50 border border-emerald-200 rounded-lg text-center space-y-3">
                  <CheckCircle2 className="w-10 h-10 text-emerald-600 mx-auto" />
                  <h5 className="font-bold text-emerald-900 text-sm">Exception Request Saved &amp; Ready for Submission</h5>
                  <p className="text-emerald-800 text-xs max-w-lg mx-auto">{exceptionMessage}</p>
                  <p className="text-slate-500 text-[11px]">
                    Under four-eyes segregation of duties, the transaction will be routed to the approver configured in the Admin Workflow Approval Hierarchy. The maker cannot approve their own exception.
                  </p>
                  <button
                    type="button"
                    onClick={() => setCurrentStep(3)}
                    className="px-4 py-2 bg-[#00205B] text-white rounded font-bold hover:bg-[#00205B] text-xs shadow-xs"
                  >
                    Proceed to Final Review →
                  </button>
                </div>
              ) : (
                <div className="bg-white p-5 border border-slate-200 rounded-lg space-y-4 shadow-xs">
                  <span className="font-bold text-xs text-[#00205B] block border-b pb-2">
                    {collateralExceptions.length > 0 ? 'Add Another Exception / Policy Waiver' : 'Capture Exception Justification'}
                  </span>
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    <div>
                      <label className="block font-semibold text-slate-700 mb-1">Exception Type <span className="text-red-500">*</span></label>
                      <select
                        value={exceptionForm.exceptionType}
                        onChange={(e) => setExceptionForm({ ...exceptionForm, exceptionType: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded font-semibold text-xs"
                      >
                        <option value="Missing Mandatory Document">Missing Mandatory Document</option>
                        <option value="Capacity Overflow">Over-100% Allocation (Capacity Overflow — RM / BRMGR Approval)</option>
                        <option value="Unapproved Insurer">Unapproved Insurer Exception</option>
                        <option value="Underinsured Collateral">Underinsured Collateral Waiver</option>
                        <option value="Short Policy Tenor">Short Policy Tenor Exception</option>
                      </select>
                    </div>

                    <div>
                      <label className="block font-semibold text-slate-700 mb-1">Failed Target Requirement</label>
                      <input
                        type="text"
                        value={exceptionForm.failedRequirement}
                        onChange={(e) => setExceptionForm({ ...exceptionForm, failedRequirement: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded text-xs font-mono"
                        placeholder="e.g. Title Deed / Property Ownership Certificate"
                      />
                    </div>
                  </div>

                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">
                      Business Justification / Reason <span className="text-red-500">*</span>
                    </label>
                    <textarea
                      rows={3}
                      value={exceptionForm.reason}
                      onChange={(e) => setExceptionForm({ ...exceptionForm, reason: e.target.value })}
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                      placeholder="Explain the commercial justification and why this collateral registration should proceed prior to document submission..."
                    />
                  </div>

                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">
                      Risk Mitigation &amp; Remarks <span className="text-red-500">*</span>
                    </label>
                    <textarea
                      rows={2}
                      value={exceptionForm.comments}
                      onChange={(e) => setExceptionForm({ ...exceptionForm, comments: e.target.value })}
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                      placeholder="State commitments, undertaking letter dates, or additional security held as mitigation..."
                    />
                  </div>

                  <div className="grid grid-cols-2 gap-4">
                    <div>
                      <label className="block font-semibold text-slate-700 mb-1">Requested Validity Period (Days)</label>
                      <input
                        type="number"
                        min="7"
                        max="365"
                        value={exceptionForm.validityDays}
                        onChange={(e) => setExceptionForm({ ...exceptionForm, validityDays: Number(e.target.value) })}
                        className="w-full p-2 border border-slate-300 rounded text-xs"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold text-slate-700 mb-1">Supporting Undertaking Document</label>
                      <input
                        type="text"
                        placeholder="Undertaking Letter Reference No"
                        value={exceptionForm.evidenceDocument}
                        onChange={(e) => setExceptionForm({ ...exceptionForm, evidenceDocument: e.target.value })}
                        className="w-full p-2 border border-slate-300 rounded text-xs font-mono"
                      />
                    </div>
                  </div>

                  <div className="pt-2 flex justify-between items-center">
                    <button
                      type="button"
                      onClick={() => {
                        if (!exceptionForm.reason.trim()) {
                          dispatchInAppToast('Business justification / reason is mandatory.', 'warning', 'Validation');
                          return;
                        }
                        const newExc = {
                          exceptionType: exceptionForm.exceptionType,
                          failedRequirement: exceptionForm.failedRequirement || exceptionForm.exceptionType,
                          documentType: exceptionForm.failedRequirement || exceptionForm.exceptionType,
                          reason: exceptionForm.reason.trim(),
                          comments: exceptionForm.comments.trim() || exceptionForm.reason.trim(),
                          validityDays: exceptionForm.validityDays || 30,
                          evidenceDocument: exceptionForm.evidenceDocument.trim(),
                        };
                        setCollateralExceptions((prev) => [...prev, newExc]);
                        setExceptionForm({
                          exceptionType: 'Missing Mandatory Document',
                          failedRequirement: '',
                          reason: '',
                          comments: '',
                          validityDays: 90,
                          evidenceDocument: '',
                          evidenceFileContent: '',
                        });
                        dispatchInAppToast('Exception added to collateral registration package.', 'success', 'Exception Added');
                      }}
                      className="px-4 py-2 bg-slate-800 text-white rounded font-bold hover:bg-slate-900 text-xs shadow-xs flex items-center gap-1.5"
                    >
                      <Plus className="w-3.5 h-3.5" />
                      <span>Add Exception to Package</span>
                    </button>

                    <button
                      type="button"
                      onClick={handleSubmitException}
                      disabled={isSubmittingException || exceptionSubmitted || !canSubmitWizard}
                      className="px-4 py-2 bg-amber-600 text-white rounded font-bold hover:bg-amber-700 text-xs shadow-xs flex items-center gap-1.5"
                    >
                      <Shield className="w-3.5 h-3.5" />
                      <span>{isSubmittingException ? 'Submitting Exception...' : 'Save & Route Exception to Risk Approver'}</span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        {/* Wizard Bottom Controls */}
        <div className="px-5 py-3 bg-slate-100 border-t border-slate-200 flex justify-between items-center text-xs">
          <div>
            {currentStep > 1 && !submissionResult && (
              <button
                type="button"
                onClick={() => setCurrentStep(currentStep - 1)}
                className="px-3.5 py-1.5 border border-slate-300 rounded text-slate-700 hover:bg-slate-200 font-semibold flex items-center gap-1"
              >
                <ArrowLeft className="w-3.5 h-3.5" /> Back
              </button>
            )}
          </div>

          <div className="flex items-center gap-2">
            {!submissionResult && !exceptionSubmitted && regStatus !== 'Pending Exception Approval' && regStatus !== 'Pending Approval' && (
              <button
                type="button"
                onClick={handleSaveDraft}
                disabled={!canSubmitWizard}
                className="px-3.5 py-1.5 bg-white border border-slate-300 rounded text-slate-700 hover:bg-slate-50 font-semibold flex items-center gap-1 shadow-xs"
              >
                <Save className="w-3.5 h-3.5 text-slate-500" /> Save Draft
              </button>
            )}

            {currentStep < 3 && !submissionResult && (
              <button
                type="button"
                onClick={() => {
                  if (currentStep === 1 && !selectedBorrowerId) {
                    dispatchInAppToast('Please select a borrower before continuing.', 'warning', 'Selection Required');
                    return;
                  }
                  if (currentStep === 1 && ownershipType === 'Jointly-owned') {
                    if (jointOwners.length < 2) {
                      dispatchInAppToast('Joint ownership requires at least two legal owners (the borrower plus at least one co-owner).', 'warning', 'Joint Ownership Incomplete');
                      return;
                    }
                    const invalidShare = jointOwners.find((o) => !Number.isFinite(Number(o.percentage)) || Number(o.percentage) <= 0 || Number(o.percentage) > 100);
                    if (invalidShare) {
                      dispatchInAppToast(`Ownership percentage for "${invalidShare.name}" must be greater than 0% and not exceed 100%.`, 'warning', 'Invalid Ownership Share');
                      return;
                    }
                    const combinedShare = jointOwners.reduce((sum, o) => sum + (Number(o.percentage) || 0), 0);
                    if (combinedShare > 100.01) {
                      dispatchInAppToast(`Combined ownership percentages (${combinedShare.toFixed(2)}%) cannot exceed 100%.`, 'warning', 'Ownership Share Exceeded');
                      return;
                    }
                    if (Math.abs(combinedShare - 100) > 0.01) {
                      dispatchInAppToast(`Combined ownership percentages sum to ${combinedShare.toFixed(2)}%, but must equal 100%.`, 'warning', 'Ownership Share Incomplete');
                      return;
                    }
                  }
                  if (currentStep === 1 && (haircutPct < 0 || haircutPct > 100 || Number.isNaN(Number(haircutPct)))) {
                    dispatchInAppToast('Haircut percentage must be between 0% and 100%.', 'warning', 'Invalid Haircut');
                    return;
                  }
                  if (currentStep === 1 && valuationDate && valuationDate.slice(0, 10) > registrationDateIso) {
                    dispatchInAppToast(`Valuation date (${valuationDate.slice(0, 10)}) cannot be later than collateral registration date (${registrationDateIso}).`, 'warning', 'Invalid Valuation Date');
                    return;
                  }
                  if (currentStep === 1 && !securityRank) {
                    dispatchInAppToast('Please select the Security Rank (First-Degree or Second-Degree) before continuing.', 'warning', 'Security Rank Required');
                    return;
                  }
                  if (currentStep === 1 && resolvedFieldProfile === 'BUILDING' && !(assetDetails as any).lhcNumber?.trim()) {
                    dispatchInAppToast('LHC Number is mandatory for building / property collateral registration.', 'warning', 'Mandatory Field Required');
                    return;
                  }
                  if (currentStep === 1 && resolvedFieldProfile === 'VEHICLE' && !assetDetails.vehiclePlateNumber?.trim() && !assetDetails.vehicleChassisNumber?.trim()) {
                    dispatchInAppToast('Vehicle Plate Number or Chassis Number / VIN is mandatory for vehicle registration.', 'warning', 'Mandatory Field Required');
                    return;
                  }
                  if (currentStep === 1 && resolvedFieldProfile === 'GUARANTEE' && !assetDetails.guarantorName?.trim()) {
                    dispatchInAppToast('Guarantor Legal Name is mandatory for guarantee collateral.', 'warning', 'Mandatory Field Required');
                    return;
                  }
                  if (currentStep === 1 && resolvedFieldProfile === 'LIVESTOCK') {
                    const tagParsed = parseEarTagRange(assetDetails.livestockTagNumber || '');
                    if (tagParsed.error) {
                      dispatchInAppToast(tagParsed.error, 'warning', 'Validation Error');
                      return;
                    }
                    if (!assetDetails.livestockQuantity || Number(assetDetails.livestockQuantity) <= 0) {
                      dispatchInAppToast('Livestock head count (quantity) must be greater than zero.', 'warning', 'Mandatory Field Required');
                      return;
                    }
                  }
                  if (currentStep === 1 && securityRank === '2nd') {
                    if (!firstDegreeHolderName.trim()) {
                      dispatchInAppToast('Please enter the 1st-Degree Holding Bank / Institution name.', 'warning', 'Mandatory Field Required');
                      return;
                    }
                    if (!firstDegreeOutstandingBalance || Number(firstDegreeOutstandingBalance) <= 0) {
                      dispatchInAppToast('Please enter a 1st-Degree Outstanding Balance greater than zero.', 'warning', 'Mandatory Field Required');
                      return;
                    }
                  }
                  setCurrentStep(currentStep + 1);
                }}
                className="px-4 py-1.5 bg-[#00205B] text-white rounded font-bold hover:bg-[#00205B] flex items-center gap-1 shadow-xs"
              >
                Continue <ArrowRight className="w-3.5 h-3.5" />
              </button>
            )}

            {currentStep === 3 && !submissionResult && (() => {
              const outstandingDocuments = dynamicDocumentChecklist.filter(
                (item) => item.isMandatory && !documentsList.some((d) => docTypeMatches(item.type, d.type) && (d.fileContent || d.fileName))
              );
              const unhandledMandatoryDocs = outstandingDocuments.filter(
                (item) => !collateralExceptions.some(
                  (e) => (item.ruleId && e.ruleId === item.ruleId) || docTypeMatches(item.type, e.failedRequirement) || docTypeMatches(item.type, e.documentType)
                )
              );
              const isMandatoryDocBlocked = unhandledMandatoryDocs.length > 0;
              const isCapacityBlocked = isAllocationOverflow && !collateralExceptions.some((e) => e.failedRequirement?.toLowerCase().includes('capacity') || e.exceptionType?.toLowerCase().includes('capacity'));
              const isExcSubmission = !isCapacityBlocked && !isMandatoryDocBlocked && (collateralExceptions.length > 0 || isAllocationOverflow);

              if (isCapacityBlocked) {
                return (
                  <button
                    type="button"
                    disabled
                    className="px-5 py-1.5 bg-slate-300 text-slate-500 rounded font-bold cursor-not-allowed flex items-center gap-1.5 shadow-none"
                    title="Submission blocked: facility allocation exceeds available collateral value"
                  >
                    <XCircle className="w-4 h-4 text-slate-500" />
                    <span>Submission Blocked (Capacity Exception Required)</span>
                  </button>
                );
              }

              if (isMandatoryDocBlocked) {
                return (
                  <button
                    type="button"
                    disabled
                    className="px-5 py-1.5 bg-slate-300 text-slate-500 rounded font-bold cursor-not-allowed flex items-center gap-1.5 shadow-none"
                    title="Submission blocked: attach all required mandatory documents or request an authorized exception"
                  >
                    <XCircle className="w-4 h-4 text-slate-500" />
                    <span>Submission Blocked (Mandatory Document(s) Missing)</span>
                  </button>
                );
              }

              return (
                <button
                  type="button"
                  onClick={() => setShowConfirmModal(true)}
                  disabled={isSubmittingFinal || !canSubmitWizard}
                  className={`px-5 py-1.5 text-white rounded font-bold flex items-center gap-1.5 shadow-md transition disabled:opacity-60 ${isExcSubmission ? 'bg-amber-600 hover:bg-amber-700' : 'bg-emerald-700 hover:bg-emerald-800'
                    }`}
                >
                  {isExcSubmission ? <Shield className="w-4 h-4" /> : <Check className="w-4 h-4" />}
                  <span>
                    {isSubmittingFinal
                      ? 'Submitting to Approver...'
                      : isExcSubmission
                        ? 'Submit Collateral + Exception(s) for Authorization'
                        : 'Submit Collateral for Checker Authorization'}
                  </span>
                </button>
              );
            })()}
          </div>
        </div>

        {/* Confirmation Modal */}
        {showConfirmModal && (() => {
          const isExcSubmission = collateralExceptions.length > 0;
          return (
            <div className="fixed inset-0 bg-black/50 backdrop-blur-2xs flex items-center justify-center z-[60] p-4">
              <div className="bg-white rounded-lg border border-slate-300 shadow-2xl max-w-md w-full p-5 space-y-4 text-xs">
                <div className="flex items-center gap-3">
                  <div className={`p-2 rounded-full ${isExcSubmission ? 'bg-amber-100 text-amber-700' : 'bg-blue-100 text-[#00205B]'}`}>
                    <Shield className="w-6 h-6" />
                  </div>
                  <div>
                    <h4 className="font-bold text-slate-900 text-sm">
                      {isExcSubmission ? 'Confirm Exception-Based Submission' : 'Confirm Collateral Registration'}
                    </h4>
                    <p className="text-slate-500 text-[11px]">Maker-Checker Four-Eyes Verification</p>
                  </div>
                </div>

                <div className={`p-3 rounded border text-slate-700 leading-relaxed ${isExcSubmission ? 'bg-amber-50/50 border-amber-200' : 'bg-slate-50 border-slate-200'}`}>
                  {isExcSubmission ? (
                    <div className="space-y-1.5">
                      <p>
                        You are submitting registration for collateral <strong>{regCode}</strong> with <strong>{collateralExceptions.length}</strong> mandatory document exception request(s).
                      </p>
                      <p className="text-[11px] text-amber-800 font-semibold">
                        This transaction will enter the workflow as <em>&quot;Pending Exception Approval&quot;</em> and must be independently authorized by an authorized Checker before perfection.
                      </p>
                    </div>
                  ) : (
                    <p>
                      Please confirm that you have reviewed the collateral classification, borrower and owner information, asset details, valuation, mandatory &amp; supporting documents, security rank, and linked facilities before submitting for Checker authorization.
                    </p>
                  )}
                </div>

                {errorMessage && (
                  <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-[11px] rounded flex items-start gap-1.5">
                    <XCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                    <span>{errorMessage}</span>
                  </div>
                )}

                <div className="flex justify-end gap-2 pt-2">
                  <button
                    type="button"
                    onClick={() => setShowConfirmModal(false)}
                    className="px-3.5 py-1.5 border border-slate-300 rounded font-semibold text-slate-700 hover:bg-slate-100"
                  >
                    Back to Edit
                  </button>
                  <button
                    type="button"
                    onClick={handleFinalSubmit}
                    disabled={isSubmittingFinal || !canSubmitWizard}
                    className={`px-4 py-1.5 rounded font-bold shadow-xs flex items-center gap-1.5 text-white ${isExcSubmission ? 'bg-amber-600 hover:bg-amber-700' : 'bg-emerald-700 hover:bg-emerald-800'
                      }`}
                  >
                    {isExcSubmission ? <Shield className="w-4 h-4" /> : <Check className="w-4 h-4" />}
                    <span>
                      {isSubmittingFinal
                        ? 'Submitting to Approver...'
                        : isExcSubmission
                          ? 'Confirm & Submit with Exceptions'
                          : 'Confirm & Submit for Authorization'}
                    </span>
                  </button>
                </div>
              </div>
            </div>
          );
        })()}

        {/* Add Supporting Document Modal (Page 7) */}
        {showAddSupportingDocModal && (
          <div className="fixed inset-0 bg-black/50 backdrop-blur-xs flex items-center justify-center z-[70] p-4">
            <div className="bg-white rounded-xl border border-slate-300 shadow-2xl max-w-lg w-full p-5 space-y-4 text-xs">
              <div className="flex items-center justify-between border-b pb-2">
                <div className="flex items-center gap-2">
                  <div className="p-1.5 bg-blue-100 rounded-lg text-[#00205B]">
                    <FileText className="w-5 h-5" />
                  </div>
                  <div>
                    <h4 className="font-bold text-slate-900 text-sm">Add Other Supporting Document</h4>
                    <p className="text-slate-500 text-[11px]">Attach auxiliary documentation to collateral record</p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => setShowAddSupportingDocModal(false)}
                  className="text-slate-400 hover:text-slate-600 font-bold"
                >
                  ✕
                </button>
              </div>

              <div className="space-y-3">
                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">
                      Document Name <span className="text-red-500">*</span>
                    </label>
                    <input
                      type="text"
                      value={supportingDocForm.name || ''}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, name: e.target.value })}
                      placeholder="e.g. Site Inspection Photo Sheet"
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">
                      Document Type <span className="text-red-500">*</span>
                    </label>
                    <select
                      value={supportingDocForm.type || 'Other Supporting Document'}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, type: e.target.value })}
                      className="w-full p-2 border border-slate-300 rounded text-xs bg-white"
                    >
                      <option value="Site Plan / Layout">Site Plan / Layout</option>
                      <option value="Building Permit">Building Permit</option>
                      <option value="Valuation Report">Valuation Report (Supporting)</option>
                      <option value="Tax Clearance Certificate">Tax Clearance Certificate</option>
                      <option value="Commercial Registration">Commercial Registration</option>
                      <option value="Trade License">Trade License</option>
                      <option value="Power of Attorney">Power of Attorney</option>
                      <option value="Board Resolution">Board Resolution</option>
                      <option value="Spouse Consent">Spouse Consent</option>
                      <option value="Marriage Certificate">Marriage Certificate</option>
                      <option value="Insurance Policy">Insurance Policy Schedule</option>
                      <option value="Borrower Undertaking Letter">Borrower Undertaking Letter</option>
                      <option value="Other Supporting Document">Other Supporting Document</option>
                    </select>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Reference / Cert Number</label>
                    <input
                      type="text"
                      value={supportingDocForm.referenceNumber || ''}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, referenceNumber: e.target.value })}
                      placeholder="e.g. DOC-REF-2026-99"
                      className="w-full p-2 border border-slate-300 rounded text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Issuing Authority</label>
                    <input
                      type="text"
                      value={supportingDocForm.issuingAuthority || ''}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, issuingAuthority: e.target.value })}
                      placeholder="e.g. City Administration"
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Document Date</label>
                    <input
                      type="date"
                      value={supportingDocForm.documentDate || regDate}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, documentDate: e.target.value })}
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Expiry Date (If applicable)</label>
                    <input
                      type="date"
                      value={supportingDocForm.expiryDate || ''}
                      onChange={(e) => setSupportingDocForm({ ...supportingDocForm, expiryDate: e.target.value })}
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Remarks / Purpose</label>
                  <input
                    type="text"
                    value={supportingDocForm.remarks || ''}
                    onChange={(e) => setSupportingDocForm({ ...supportingDocForm, remarks: e.target.value })}
                    placeholder="Auxiliary document attached for reference"
                    className="w-full p-2 border border-slate-300 rounded text-xs"
                  />
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    File Upload (.pdf, .png, .jpg, .jpeg, .tiff) <span className="text-red-500">*</span>
                  </label>
                  <input
                    type="file"
                    onChange={(e) => {
                      const file = e.target.files?.[0];
                      e.target.value = '';
                      setSupportingDocError('');
                      if (!file) return;
                      if (!canSubmitWizard) {
                        setSupportingDocError('Your account is read-only and cannot attach documents.');
                        return;
                      }
                      if (!isSupportedDocumentFile(file)) {
                        setSupportingDocError(`Unsupported format "${file.name}". Supported formats: PDF, PNG, JPG, JPEG, TIFF.`);
                        return;
                      }
                      const reader = new FileReader();
                      reader.onload = () => {
                        const base64 = (reader.result as string).split(',')[1] || '';
                        if (isDuplicateUpload([...documentsList, ...supportingDocumentsList], file.name, file.size, base64)) {
                          setSupportingDocError(`"${file.name}" is already attached to this registration.`);
                          return;
                        }
                        setSupportingDocForm((prev) => ({
                          ...prev,
                          fileName: file.name,
                          fileSize: file.size,
                          fileContent: base64,
                          mimeType: file.type || 'application/octet-stream',
                          verificationStatus: 'Pending Verification',
                        }));
                      };
                      reader.onerror = () => setSupportingDocError('The selected file could not be read. Please try again.');
                      reader.readAsDataURL(file);
                    }}
                    className="w-full p-1.5 border border-slate-300 rounded text-xs"
                  />
                  {supportingDocForm.fileName && (
                    <p className="text-[10px] text-emerald-600 font-mono mt-1">
                      Selected: {supportingDocForm.fileName} ({(Number(supportingDocForm.fileSize || 0) / 1024).toFixed(1)} KB)
                    </p>
                  )}
                </div>
              </div>

              {supportingDocError && (
                <div className="p-2.5 bg-red-50 border border-red-200 rounded flex items-start gap-2 text-red-800">
                  <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" />
                  <span className="flex-1 text-[11px]">{supportingDocError}</span>
                  <button type="button" onClick={() => setSupportingDocError('')} className="font-bold">✕</button>
                </div>
              )}

              <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => {
                    setSupportingDocError('');
                    setShowAddSupportingDocModal(false);
                  }}
                  className="px-3 py-1.5 border border-slate-300 rounded text-slate-700 hover:bg-slate-50 font-semibold"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  disabled={!canSubmitWizard}
                  onClick={() => {
                    setSupportingDocError('');
                    if (!supportingDocForm.name?.trim()) {
                      setSupportingDocError('Document Name is required.');
                      return;
                    }
                    if (!supportingDocForm.fileName || !supportingDocForm.fileContent) {
                      setSupportingDocError('Select a real file before saving. Placeholder files are not accepted.');
                      return;
                    }
                    if (isDuplicateUpload([...documentsList, ...supportingDocumentsList], supportingDocForm.fileName, Number(supportingDocForm.fileSize || 0), supportingDocForm.fileContent)) {
                      setSupportingDocError(`"${supportingDocForm.fileName}" is already attached to this registration.`);
                      return;
                    }
                    const newDoc: SupportingDocItem = {
                      id: `sup-${Date.now()}-${Math.floor(1000 + Math.random() * 9000)}`,
                      name: supportingDocForm.name.trim(),
                      type: supportingDocForm.type || 'Other Supporting Document',
                      referenceNumber: supportingDocForm.referenceNumber || '',
                      documentDate: supportingDocForm.documentDate || regDate,
                      expiryDate: supportingDocForm.expiryDate || '',
                      issuingAuthority: supportingDocForm.issuingAuthority || '',
                      remarks: supportingDocForm.remarks || 'Supporting Document — Not a Mandatory Rule',
                      fileName: supportingDocForm.fileName,
                      fileContent: supportingDocForm.fileContent,
                      mimeType: supportingDocForm.mimeType,
                      fileSize: Number(supportingDocForm.fileSize || 0),
                      verificationStatus: 'Pending Verification',
                    };
                    setSupportingDocumentsList((prev) => [...prev, newDoc]);
                    setSupportingDocError('');
                    setShowAddSupportingDocModal(false);
                  }}
                  className="px-4 py-1.5 bg-[#00205B] text-white rounded font-bold hover:bg-[#00205B] shadow-xs flex items-center gap-1.5 disabled:opacity-60"
                >
                  <Check className="w-3.5 h-3.5" />
                  <span>Save Supporting Document</span>
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Section A: reusable document preview and confirmation modal */}
        <DocumentAttachmentPreviewModal
          attachment={
            pendingUpload
              ? {
                ...pendingUpload,
                requirementName: documentsList[pendingUpload.docIndex]?.name || 'Mandatory Document',
              }
              : previewExistingAttachment
          }
          onCancel={() => {
            setPendingUpload(null);
            setPreviewExistingAttachment(null);
            setDocumentUploadError('');
          }}
          onConfirm={pendingUpload ? confirmPendingUpload : undefined}
          confirmDisabled={!canSubmitWizard}
          error={pendingUpload ? documentUploadError : ''}
        />

        {/* Per-Requirement Exception Request Modal (Page 7) */}
        {activeModalException && (
          <div className="fixed inset-0 bg-black/50 backdrop-blur-xs flex items-center justify-center z-[70] p-4">
            <div className="bg-white rounded-xl border border-slate-300 shadow-2xl max-w-lg w-full p-5 space-y-4 text-xs">
              <div className="flex items-center justify-between border-b pb-2">
                <div className="flex items-center gap-2">
                  <div className="p-1.5 bg-amber-100 rounded-lg text-amber-700">
                    <Shield className="w-5 h-5" />
                  </div>
                  <div>
                    <h4 className="font-bold text-slate-900 text-sm">
                      {activeModalException.isEdit ? 'Edit Exception Request' : 'Request Exception for Mandatory Document'}
                    </h4>
                    <p className="text-slate-500 text-[11px]">Authorized Management Override &amp; Risk Justification</p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => setActiveModalException(null)}
                  className="text-slate-400 hover:text-slate-600 font-bold"
                >
                  ✕
                </button>
              </div>

              <div className="space-y-3">
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Target Document Requirement</label>
                  <div className="p-2 bg-slate-100 rounded font-semibold text-slate-800 text-xs border border-slate-200">
                    {activeModalException.documentType}
                  </div>
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Business Justification / Reason <span className="text-red-500">*</span>
                  </label>
                  <textarea
                    rows={3}
                    value={modalExceptionReason}
                    onChange={(e) => setModalExceptionReason(e.target.value)}
                    placeholder="State the commercial justification and why this collateral registration should proceed prior to document submission..."
                    className="w-full p-2 border border-slate-300 rounded text-xs focus:ring-1 focus:ring-[#D48806]"
                  />
                </div>

                <div>
                  <label className="block font-semibold text-slate-700 mb-1">
                    Risk Mitigation &amp; Remarks
                  </label>
                  <textarea
                    rows={2}
                    value={modalExceptionComments}
                    onChange={(e) => setModalExceptionComments(e.target.value)}
                    placeholder="State commitments, undertaking letter dates, or additional security held as mitigation..."
                    className="w-full p-2 border border-slate-300 rounded text-xs focus:ring-1 focus:ring-[#D48806]"
                  />
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Grace Period (Days)</label>
                    <select
                      value={modalExceptionDays}
                      onChange={(e) => setModalExceptionDays(Number(e.target.value))}
                      className="w-full p-2 border border-slate-300 rounded text-xs bg-white"
                    >
                      <option value={15}>15 Days</option>
                      <option value={30}>30 Days (Standard)</option>
                      <option value={60}>60 Days</option>
                      <option value={90}>90 Days</option>
                      <option value={180}>180 Days (Long-term)</option>
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 mb-1">Supporting Undertaking / Ref</label>
                    <input
                      type="text"
                      value={modalExceptionEvidence}
                      onChange={(e) => setModalExceptionEvidence(e.target.value)}
                      placeholder="e.g. UND-2026-081"
                      className="w-full p-2 border border-slate-300 rounded text-xs"
                    />
                  </div>
                </div>
              </div>

              <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setActiveModalException(null)}
                  className="px-3 py-1.5 border border-slate-300 rounded text-slate-700 hover:bg-slate-50 font-semibold"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={() => {
                    if (!modalExceptionReason.trim()) {
                      dispatchInAppToast('Business justification is required to request an exception.', 'warning', 'Validation');
                      return;
                    }
                    const newExc = {
                      ruleId: activeModalException.ruleId,
                      exceptionType: 'Missing Mandatory Document',
                      failedRequirement: activeModalException.documentType,
                      documentType: activeModalException.documentType,
                      reason: modalExceptionReason.trim(),
                      comments: modalExceptionComments.trim() || modalExceptionReason.trim(),
                      validityDays: modalExceptionDays,
                      evidenceDocument: modalExceptionEvidence.trim(),
                    };

                    setCollateralExceptions((prev) => {
                      const filtered = prev.filter(
                        (e) =>
                          !(
                            (activeModalException.ruleId && e.ruleId === activeModalException.ruleId) ||
                            docTypeMatches(activeModalException.documentType, e.failedRequirement) ||
                            docTypeMatches(activeModalException.documentType, e.documentType)
                          )
                      );
                      return [...filtered, newExc];
                    });

                    setActiveModalException(null);
                  }}
                  className="px-4 py-1.5 bg-amber-600 text-white rounded font-bold hover:bg-amber-700 shadow-xs flex items-center gap-1.5"
                >
                  <Shield className="w-3.5 h-3.5" />
                  <span>Save Exception Request</span>
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
