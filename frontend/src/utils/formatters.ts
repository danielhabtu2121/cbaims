/**
 * Centralized user-friendly domain display formatters.
 * Translates internal role codes, database/workflow enums, JPA entity names,
 * and DTO field identifiers into clear banking terminology.
 */

const ROLE_DISPLAY_MAP: Record<string, string> = {
  RO: 'Relationship Officer',
  CRO: 'Customer Relations Officer',
  BRO: 'Branch Relationship Officer',
  RM: 'Relationship Manager',
  SRM: 'Senior Relationship Manager',
  BRM: 'Branch Relationship Manager',
  BRMGR: 'Branch Manager',
  DISTDIR: 'District Director',
  SRMGMT: 'Senior Management',
  HODEPT: 'Head Office Department',
  COLLDOCOFF: 'Collateral Documentation Officer',
  MGRCOLLDOC: 'Collateral Documentation Manager',
  RISK: 'Risk Department',
  COMPLIANCE: 'Compliance Officer',
  AUDITOR: 'Internal Auditor',
  AUDIT: 'Internal Auditor',
  EXEC: 'Executive Management',
  SYSADMIN: 'System Administrator',
  RDONLY: 'Read-Only Viewer',
  RONLY: 'Read-Only Viewer',
};

const ENTITY_TYPE_MAP: Record<string, string> = {
  CimsException: 'Compliance Exception',
  LoanCollateralLink: 'Facility-Collateral Link',
  PolicyCollateralLink: 'Policy-Collateral Link',
  InsurancePolicy: 'Insurance Policy',
  CollateralReleaseRequest: 'Collateral Release Request',
  Collateral: 'Collateral Asset',
  Customer: 'Customer Profile',
  LoanAccount: 'Credit Facility',
  OwnershipDocument: 'Document',
  AccessRequest: 'Access Request',
  InsuranceCoverageRule: 'Insurance Coverage Rule',
  UserOrgAssignment: 'Organizational Assignment',
  WorkflowTask: 'Approval Task',
};

const STATUS_LABEL_MAP: Record<string, string> = {
  A: 'Authorized',
  U: 'Pending Authorization',
  R: 'Rejected',
  O: 'Open',
  C: 'Closed',
  PENDING_APPROVAL: 'Pending Approval',
  PENDING_RISK_REVIEW: 'Pending Risk Review',
  PENDING_CHECKER: 'Pending Checker Review',
  PENDING_REVIEW: 'Pending Review',
  NOT_REQUIRED: 'Not Required',
  NOT_STARTED: 'Not Started',
  NOT_APPLICABLE: 'Not Applicable',
  IN_PROGRESS: 'In Progress',
  CAN_PROCEED: 'Ready for Release',
  NEEDS_REVIEW: 'Requires Review',
  BLOCKED: 'Release Blocked',
  PASSED: 'Passed',
  FAILED: 'Failed',
  ADEQUATE: 'Adequately Insured',
  EXCESS: 'Adequately Insured',
  UNDERINSURED: 'Underinsured',
  UNINSURED: 'Uninsured',
  CBS_IMPORTED: 'Imported from Core Banking',
  CBAIMS_REGISTERED: 'Registered in CBAIMS',
  PARTIAL_SUCCESS: 'Partial Success',
  AUTOMATED_SCANNER: 'Automated Compliance Check',
  ORGANIZATIONAL_MAPPING_REQUIRED: 'Branch Mapping Needed',
  CLASSIFICATION_REVIEW: 'Classification Review Needed',
  BRANCH_MANAGER: 'Branch Manager',
  DISTRICT_DIRECTOR: 'District Director',
  CORPORATE_CENTER_MANAGER: 'Corporate Center Manager',
  CORPORATE_CENTER_DIRECTOR: 'Corporate Center Director',
  CORPORATE_SECTOR_DIRECTOR: 'Corporate Sector Director',
  IFB_CORPORATE_DIRECTOR: 'IFB Corporate Director',
  CORPORATE_CENTER: 'Corporate Centers',
  IFB_CORPORATE: 'IFB Corporate Banking',
  DMTS: 'Domestic Trade & Services Sector',
  MFG_AGR: 'Manufacturing & Agriculture Sector',
  INTL_TRADE: 'Import & Export Sector',
  INSTITUTIONAL: 'Institutional Banking Sector',
  NONE: 'None',
};

const FIELD_LABEL_MAP: Record<string, string> = {
  RECORD_AUTH_STAT: 'Record Status',
  gpsCoordinates: 'GPS Coordinates',
  locationAddress: 'Location Address',
  location: 'Location',
  insuredAmount: 'Insured Amount',
  effectiveDate: 'Effective Date',
  expiryDate: 'Expiry Date',
  policyNumber: 'Policy Number',
  insurerId: 'Insurance Company',
  insurerName: 'Insurance Company',
  collateralId: 'Collateral Asset',
  loanAccountId: 'Credit Facility',
  allocatedAmount: 'Allocated Security Amount',
  haircut: 'Haircut %',
  valuationAmount: 'Market Valuation',
  valuationDate: 'Valuation Date',
  titleDeedNumber: 'Title Deed Number',
  registrationNumber: 'Registration Number',
  lhcNumber: 'Land Holding Certificate (LHC) No.',
  phone: 'Phone Number',
  email: 'Email Address',
  address: 'Address',
  segment: 'Business Segment',
  branch: 'Operating Branch',
  riskRating: 'Risk Rating',
};

export function formatRoleLabel(role?: string | null): string {
  if (!role || !role.trim()) return 'User';
  const parts = role
    .split(',')
    .map((p) => p.trim())
    .filter(Boolean);
  if (parts.length === 0) return 'User';
  return parts
    .map((part) => {
      const upper = part.toUpperCase();
      if (ROLE_DISPLAY_MAP[upper]) return ROLE_DISPLAY_MAP[upper];
      return part
        .replace(/_/g, ' ')
        .toLowerCase()
        .replace(/\b\w/g, (ch) => ch.toUpperCase());
    })
    .join(', ');
}

export function formatEntityTypeLabel(entityType?: string | null): string {
  if (!entityType || !entityType.trim()) return 'Record';
  const trimmed = entityType.trim();
  if (ENTITY_TYPE_MAP[trimmed]) return ENTITY_TYPE_MAP[trimmed];
  return trimmed
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/_/g, ' ')
    .trim();
}

export function formatActionTypeLabel(actionType?: string | null): string {
  if (!actionType || !actionType.trim()) return 'Action';
  const trimmed = actionType.trim();
  if (!trimmed.includes('_') && /[a-z]/.test(trimmed)) return trimmed;
  return trimmed
    .replace(/_/g, ' ')
    .toLowerCase()
    .replace(/\b\w/g, (ch) => ch.toUpperCase());
}

export function formatStatusLabel(status?: string | null): string {
  if (!status || !status.trim()) return '—';
  const trimmed = status.trim();
  const upper = trimmed.toUpperCase();
  if (STATUS_LABEL_MAP[trimmed]) return STATUS_LABEL_MAP[trimmed];
  if (STATUS_LABEL_MAP[upper]) return STATUS_LABEL_MAP[upper];
  if (upper.includes('_') || trimmed === upper) {
    return trimmed
      .replace(/_/g, ' ')
      .toLowerCase()
      .replace(/\b\w/g, (ch) => ch.toUpperCase());
  }
  return trimmed;
}

export function formatFieldLabel(fieldName?: string | null): string {
  if (!fieldName || !fieldName.trim()) return 'Record Details';
  const trimmed = fieldName.trim();
  if (trimmed.startsWith('document.')) {
    return `Required Document (${trimmed.slice('document.'.length)})`;
  }
  if (FIELD_LABEL_MAP[trimmed]) return FIELD_LABEL_MAP[trimmed];
  return trimmed
    .replace(/_/g, ' ')
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/\b\w/g, (ch) => ch.toUpperCase());
}
