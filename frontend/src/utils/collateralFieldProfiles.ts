import { Collateral, CollateralTaxonomy } from '../types';

export type CollateralFieldProfile =
  | 'BUILDING'
  | 'LAND'
  | 'VEHICLE'
  | 'MACHINERY'
  | 'BUSINESS_MORTGAGE'
  | 'PRECIOUS_METAL'
  | 'INVENTORY'
  | 'MARKETABLE_SHARE'
  | 'CASH_EQUIVALENT'
  | 'GUARANTEE'
  | 'CLEAN'
  | 'LIVESTOCK'
  | 'FARM_PRODUCT'
  | 'WAREHOUSE_RECEIPT'
  | 'INTELLECTUAL_PROPERTY'
  | 'GENERAL';

export const COLLATERAL_FIELD_PROFILE_OPTIONS: Array<{
  value: CollateralFieldProfile;
  label: string;
  description: string;
}> = [
  { value: 'BUILDING', label: 'Building / Real Estate', description: 'Location, GPS, LHC / Title Deed, Under Construction, Land Value Split' },
  { value: 'LAND', label: 'Land Use Rights', description: 'Location, GPS, LHC / Land Use Cert, Land Valuation' },
  { value: 'VEHICLE', label: 'Vehicle (Motor)', description: 'Make, Model, Year, Plate No, Chassis / VIN, Engine No' },
  { value: 'MACHINERY', label: 'Plant & Machinery (MPE / Construction)', description: 'Machinery Type, Manufacturer, Model, Serial No, Site Location' },
  { value: 'BUSINESS_MORTGAGE', label: 'Business Mortgage (Pledged Assets)', description: 'Equipment/Fixtures/Machinery Specs, Serial/Asset Tag, Qty, Premises Location' },
  { value: 'PRECIOUS_METAL', label: 'Precious Metal / Bullion', description: 'Metal Type, Purity/Carat, Gross Weight (g), Vault Custody Ref, Approved Valuator' },
  { value: 'INVENTORY', label: 'Inventory / Merchandise', description: 'Merchandise/Commodity Type, Qty, Storage/Warehouse Location, Inspection Ref' },
  { value: 'MARKETABLE_SHARE', label: 'Marketable Share / Gov Security', description: 'Issuer, Share/Security Series, Quantity, Face Value, Cert Ref, Custody Ref' },
  { value: 'CASH_EQUIVALENT', label: 'Cash / Deposit / Negotiable Bill', description: 'Bank/Drawer/Drawee, Account/Bill Ref, Deposit/Face Amount, Maturity Date' },
  { value: 'GUARANTEE', label: 'Guarantee / Export LC / ECG', description: 'Guarantor/Issuing Bank Name, Agreement Ref, Amount, Expiry, Board Resolution' },
  { value: 'CLEAN', label: 'Clean / Unsecured Exposure', description: 'Credit Approval/Security Ref & Valuation only (no physical asset/LHC/plate fields)' },
  { value: 'LIVESTOCK', label: 'Livestock', description: 'Ear-Tag Range, Breed, Headcount, Veterinary Health Cert, Owner TIN' },
  { value: 'FARM_PRODUCT', label: 'Farm Products / Coffee Site', description: 'Crop Type / Coffee Site, Qty, Storage, Holding/Site Cert, TIN' },
  { value: 'WAREHOUSE_RECEIPT', label: 'Warehouse Receipt (WRS)', description: 'ECX/Warehouse Receipt No, Operator Name, Commodity, Quantity, Expiry' },
  { value: 'INTELLECTUAL_PROPERTY', label: 'Intellectual Property (IP)', description: 'IP Type, Title, EIPA Registration No, Authority, Expiry' },
  { value: 'GENERAL', label: 'General / Auto-Detect', description: 'Automatically infer form fields from Category & Sub-Type' },
];

export const DEFAULT_MATRIX_TAXONOMY_FALLBACK: Record<string, string[]> = {
  Property: ['Building', 'Business Mortgage'],
  Vehicle: ['Vehicle'],
  'Plant and Machinery': ['Machinery, Plant & Equipment (MPE)'],
  'Precious Metal': ['Bullion, Precious Metals & Valuable Assets'],
  'Marketable Share': ['Share Certificate', 'Security Issued by Government'],
  Guarantee: ['Guarantee', 'Personal Guarantee', 'Foreign Bank Guarantee', 'Export Credit Guarantee(ECG)', 'Export LC'],
  'Cash and Cash Equivalent': ['CASA Account', 'Term Deposit', 'Cash', 'Negotiable bill of Payment'],
  Inventory: ['Merchant (Merchandise and Inventory)'],
  Clean: ['Clean (Clean Loan/Unsecured)'],
};

const VALID_PROFILES = new Set<string>([
  'BUILDING', 'LAND', 'VEHICLE', 'MACHINERY', 'BUSINESS_MORTGAGE', 'PRECIOUS_METAL',
  'INVENTORY', 'MARKETABLE_SHARE', 'CASH_EQUIVALENT', 'GUARANTEE', 'CLEAN',
  'LIVESTOCK', 'FARM_PRODUCT', 'WAREHOUSE_RECEIPT', 'INTELLECTUAL_PROPERTY', 'GENERAL',
]);

export function parseFieldProfile(raw?: string | null): CollateralFieldProfile | null {
  if (!raw) return null;
  const norm = raw.trim().toUpperCase().replace(/[-\s]+/g, '_');
  if (norm === 'GENERAL' || !VALID_PROFILES.has(norm)) return null;
  return norm as CollateralFieldProfile;
}

export function isCategorySemanticallyEqual(a?: string | null, b?: string | null): boolean {
  const x = (a || '').trim().toLowerCase();
  const y = (b || '').trim().toLowerCase();
  if (!x || !y) return false;
  if (x === y) return true;
  const px = inferFieldProfileFromText(x);
  const py = inferFieldProfileFromText(y);
  if (px !== 'GENERAL' && py !== 'GENERAL' && px === py) return true;
  const xImmov = x.includes('immovable') || x.includes('real estate') || x.includes('real property') || x === 'property' || x === 'building';
  const yImmov = y.includes('immovable') || y.includes('real estate') || y.includes('real property') || y === 'property' || y === 'building';
  if (xImmov && yImmov) return true;
  if (xImmov !== yImmov) {
    if (/\bmovable\b/i.test(x) || /\bmovable\b/i.test(y)) return false;
  }
  const xMov = /\bmovable\b/i.test(x) || x === 'vehicle' || x === 'vehicles';
  const yMov = /\bmovable\b/i.test(y) || y === 'vehicle' || y === 'vehicles';
  if (xMov && yMov) return true;
  return !xImmov && !yImmov && (x.includes(y) || y.includes(x));
}

export function findMatchingTaxonomy(
  taxonomies: CollateralTaxonomy[] | undefined | null,
  category?: string | null,
  subtype?: string | null
): CollateralTaxonomy | undefined {
  const list = taxonomies || [];
  if (list.length === 0) return undefined;
  const active = list.filter((t) => t.active !== false);
  const pool = active.length > 0 ? active : list;

  const cat = (category || '').trim().toLowerCase();
  const sub = (subtype || '').trim().toLowerCase();
  if (!cat && !sub) return undefined;

  if (cat && sub) {
    const exact = pool.find(
      (t) =>
        (t.category || '').trim().toLowerCase() === cat &&
        ((t.subCategory || t.subType || '').trim().toLowerCase() === sub)
    );
    if (exact) return exact;

    const swapped = pool.find(
      (t) =>
        ((t.subCategory || t.subType || '').trim().toLowerCase() === cat) &&
        (t.category || '').trim().toLowerCase() === sub
    );
    if (swapped) return swapped;
  }

  if (cat) {
    const cbsCode = pool.find(
      (t) => (t.cbsCategoryCode || '').trim().toLowerCase() === cat
    );
    if (cbsCode) return cbsCode;
  }

  if (cat && sub) {
    const fuzzySub = pool.find((t) => {
      const tc = (t.category || '').trim().toLowerCase();
      const ts = (t.subCategory || t.subType || '').trim().toLowerCase();
      return isCategorySemanticallyEqual(tc, cat) && ts && (ts === sub || ts.includes(sub) || sub.includes(ts));
    });
    if (fuzzySub) return fuzzySub;
  }

  if (cat) {
    const bySubAsCat = pool.find(
      (t) => ((t.subCategory || t.subType || '').trim().toLowerCase() === cat)
    );
    if (bySubAsCat) return bySubAsCat;

    const exactCatProfiled = pool.find(
      (t) => (t.category || '').trim().toLowerCase() === cat && parseFieldProfile(t.fieldProfile) !== null
    );
    if (exactCatProfiled) return exactCatProfiled;

    const exactCat = pool.find((t) => (t.category || '').trim().toLowerCase() === cat);
    if (exactCat) return exactCat;

    return pool.find((t) => isCategorySemanticallyEqual(t.category, cat));
  }

  return undefined;
}

export function inferFieldProfileFromText(raw?: string | null): CollateralFieldProfile {
  const t = (raw || '').trim().toLowerCase();
  if (!t) return 'GENERAL';

  if (t.includes('business mortgage')) return 'BUSINESS_MORTGAGE';
  if (t.includes('clean') || t.includes('unsecured')) return 'CLEAN';
  if (t.includes('precious metal') || t.includes('bullion') || t.includes('valuable asset')) return 'PRECIOUS_METAL';
  if (t.includes('guarantee') || t.includes('export lc') || t.includes('ecg')) return 'GUARANTEE';
  if (
    t.includes('casa') ||
    t.includes('term deposit') ||
    t.includes('fixed deposit') ||
    t === 'cash' ||
    t.includes('cash and cash') ||
    t.includes('cash collateral') ||
    t.includes('blocked account') ||
    t.includes('negotiable bill') ||
    t.includes('bill of payment') ||
    t.includes('bill of exchange')
  ) {
    return 'CASH_EQUIVALENT';
  }
  if (t.includes('share') || t.includes('government') || t.includes('treasury') || t.includes('security issued') || t.includes('bond')) {
    return 'MARKETABLE_SHARE';
  }
  if (t.includes('financial asset')) return 'CASH_EQUIVALENT';
  if (t.includes('livestock') || t.includes('cattle') || t.includes('dairy') || t.includes('breeding herd')) return 'LIVESTOCK';
  if (t.includes('warehouse receipt') || t.includes('ecx')) return 'WAREHOUSE_RECEIPT';
  if (t.includes('intellectual property') || t.includes('intangible') || t.includes('patent') || t.includes('trademark')) return 'INTELLECTUAL_PROPERTY';
  if (t.includes('merchant') || t.includes('merchandise') || t.includes('inventory')) return 'INVENTORY';
  if (t.includes('farm') || t.includes('crop') || t.includes('coffee') || t.includes('plantation')) return 'FARM_PRODUCT';
  if (t.includes('machin') || t.includes('mpe') || t.includes('plant and machin') || t.includes('equipment') || t.includes('furniture')) return 'MACHINERY';
  if (
    t.includes('vehicle') ||
    t.includes('motor') ||
    t.includes('automobile') ||
    t.includes('car') ||
    t.includes('truck') ||
    t.includes('bus') ||
    t.includes('trailer') ||
    t.includes('van') ||
    t.includes('pickup')
  ) {
    return 'VEHICLE';
  }
  if (t.includes('land use right') || (/\bland\b/i.test(t) && !t.includes('building'))) return 'LAND';
  if (
    t.includes('immovable') ||
    t.includes('building') ||
    t.includes('real estate') ||
    t.includes('real property') ||
    t === 'property' ||
    t.includes('commercial property') ||
    t.includes('residential') ||
    t.includes('mixed-use') ||
    t.includes('villa') ||
    t.includes('apartment') ||
    t.includes('hotel') ||
    t.includes('factory') ||
    t.includes('warehouse')
  ) {
    return 'BUILDING';
  }
  if (/\bmovable\b/i.test(t)) return 'VEHICLE';
  if (t.includes('agricultur')) return 'FARM_PRODUCT';
  return 'GENERAL';
}

export function inferFieldProfile(category?: string | null, subtype?: string | null): CollateralFieldProfile {
  const catP = inferFieldProfileFromText(category);
  const subP = inferFieldProfileFromText(subtype);

  if (catP === 'BUSINESS_MORTGAGE' || subP === 'BUSINESS_MORTGAGE') return 'BUSINESS_MORTGAGE';
  if (catP === 'CLEAN' || subP === 'CLEAN') return 'CLEAN';
  if (catP === 'PRECIOUS_METAL' || subP === 'PRECIOUS_METAL') return 'PRECIOUS_METAL';
  if (catP === 'GUARANTEE' || subP === 'GUARANTEE') return 'GUARANTEE';
  if (catP === 'CASH_EQUIVALENT' || subP === 'CASH_EQUIVALENT') return 'CASH_EQUIVALENT';
  if (catP === 'MARKETABLE_SHARE' || subP === 'MARKETABLE_SHARE') return 'MARKETABLE_SHARE';
  if (catP === 'INVENTORY' || subP === 'INVENTORY') return 'INVENTORY';
  if (subP === 'LIVESTOCK' || catP === 'LIVESTOCK') return 'LIVESTOCK';
  if (subP === 'WAREHOUSE_RECEIPT' || catP === 'WAREHOUSE_RECEIPT') return 'WAREHOUSE_RECEIPT';
  if (subP === 'INTELLECTUAL_PROPERTY' || catP === 'INTELLECTUAL_PROPERTY') return 'INTELLECTUAL_PROPERTY';
  if (subP === 'MACHINERY' || catP === 'MACHINERY') return 'MACHINERY';
  if (subP === 'VEHICLE' || catP === 'VEHICLE') return 'VEHICLE';
  if (subP === 'LAND') return 'LAND';
  if (subP === 'FARM_PRODUCT' || catP === 'FARM_PRODUCT') return 'FARM_PRODUCT';
  if (catP === 'LAND') return 'LAND';
  if (subP === 'BUILDING' || catP === 'BUILDING') return 'BUILDING';
  return inferFieldProfileFromText(`${category || ''} ${subtype || ''}`);
}

export function resolveCollateralFieldProfile(
  category?: string | null,
  subtype?: string | null,
  taxonomies?: CollateralTaxonomy[] | null
): CollateralFieldProfile {
  const matched = findMatchingTaxonomy(taxonomies, category, subtype);
  if (matched) {
    const configured = parseFieldProfile(matched.fieldProfile);
    if (configured) {
      const catLow = (category || '').trim().toLowerCase();
      const subLow = (subtype || '').trim().toLowerCase();
      const taxSubLow = (matched.subCategory || matched.subType || '').trim().toLowerCase();
      if (taxSubLow && (taxSubLow === catLow || taxSubLow === subLow)) {
        return configured;
      }
      const catSpecific = inferFieldProfileFromText(category);
      const subSpecific = inferFieldProfileFromText(subtype);
      const subP = catSpecific !== 'GENERAL' ? catSpecific : subSpecific;
      if (configured === 'BUILDING' && subP === 'BUSINESS_MORTGAGE') return 'BUSINESS_MORTGAGE';
      if (configured === 'VEHICLE' && subP === 'MACHINERY') return 'MACHINERY';
      if (
        (configured === 'FARM_PRODUCT' || configured === 'GENERAL') &&
        (subP === 'LIVESTOCK' || subP === 'WAREHOUSE_RECEIPT' || subP === 'INTELLECTUAL_PROPERTY' || subP === 'INVENTORY')
      ) {
        return subP;
      }
      return configured;
    }
  }
  return inferFieldProfile(category, subtype);
}

/**
 * Returns distinct active Collateral Types (e.g. Property, Vehicle, Plant and Machinery, Precious Metal, ...)
 * ordered from Admin taxonomies (with clean matrix fallback).
 */
export function getDynamicCollateralTypes(taxonomies?: CollateralTaxonomy[] | null): string[] {
  const active = (taxonomies || []).filter((t) => t.active !== false && t.category && t.category.trim().length > 0);
  const ordered: string[] = [];
  const seen = new Set<string>();
  active.forEach((t) => {
    const colType = t.category.trim();
    const key = colType.toLowerCase();
    if (!seen.has(key)) {
      seen.add(key);
      ordered.push(colType);
    }
  });
  if (ordered.length > 0) return ordered;
  return Object.keys(DEFAULT_MATRIX_TAXONOMY_FALLBACK);
}

/**
 * Returns distinct active Collateral Categories under a given Collateral Type
 * (e.g. Property -> ['Building', 'Business Mortgage']).
 */
export function getDynamicCategoriesForType(
  taxonomies: CollateralTaxonomy[] | undefined | null,
  collateralType?: string | null
): string[] {
  const target = (collateralType || '').trim().toLowerCase();
  const active = (taxonomies || []).filter((t) => t.active !== false);
  const list: string[] = [];
  const seen = new Set<string>();

  if (target) {
    active.forEach((t) => {
      if ((t.category || '').trim().toLowerCase() === target) {
        const cat = (t.subCategory || t.subType || '').trim();
        if (cat && !seen.has(cat.toLowerCase())) {
          seen.add(cat.toLowerCase());
          list.push(cat);
        }
      }
    });
  }

  if (list.length > 0) return list;

  if (collateralType) {
    const fallback = Object.entries(DEFAULT_MATRIX_TAXONOMY_FALLBACK).find(
      ([k]) => k.toLowerCase() === target || isCategorySemanticallyEqual(k, collateralType)
    );
    if (fallback) return fallback[1];
  }
  return [];
}

export function getDynamicTaxonomyCategories(taxonomies?: CollateralTaxonomy[] | null): string[] {
  return getDynamicCollateralTypes(taxonomies);
}

export function getDynamicSubtypesForCategory(
  taxonomies: CollateralTaxonomy[] | undefined | null,
  category?: string | null
): string[] {
  const res = getDynamicCategoriesForType(taxonomies, category);
  return res.length > 0 ? res : ['Building'];
}

export function supportsLandValuationProfile(profile: CollateralFieldProfile): boolean {
  return profile === 'BUILDING' || profile === 'LAND';
}

export function supportsTitleDeedOrLhcProfile(profile: CollateralFieldProfile): boolean {
  return profile === 'BUILDING' || profile === 'LAND';
}

export function supportsUnderConstructionProfile(profile: CollateralFieldProfile): boolean {
  return profile === 'BUILDING';
}

export function supportsPhysicalLocationProfile(profile: CollateralFieldProfile): boolean {
  return (
    profile === 'BUILDING' ||
    profile === 'LAND' ||
    profile === 'MACHINERY' ||
    profile === 'BUSINESS_MORTGAGE' ||
    profile === 'INVENTORY' ||
    profile === 'FARM_PRODUCT' ||
    profile === 'WAREHOUSE_RECEIPT' ||
    profile === 'LIVESTOCK'
  );
}

export function requiresVehicleIdsProfile(profile: CollateralFieldProfile): boolean {
  return profile === 'VEHICLE';
}

export function isCollateral360FieldVisible(
  c: Partial<Collateral>,
  profile: CollateralFieldProfile,
  group: 'BUILDING' | 'VEHICLE' | 'MACHINERY' | 'FINANCIAL' | 'GUARANTEE' | 'PRECIOUS_METAL' | 'INVENTORY' | 'AGRI' | 'LOCATION'
): boolean {
  switch (group) {
    case 'BUILDING':
      return profile === 'BUILDING' || profile === 'LAND';
    case 'VEHICLE':
      return profile === 'VEHICLE';
    case 'MACHINERY':
      return profile === 'MACHINERY' || profile === 'BUSINESS_MORTGAGE';
    case 'FINANCIAL':
      return profile === 'MARKETABLE_SHARE' || profile === 'CASH_EQUIVALENT';
    case 'GUARANTEE':
      return profile === 'GUARANTEE';
    case 'PRECIOUS_METAL':
      return profile === 'PRECIOUS_METAL' || Boolean(c.preciousMetalType || c.approvedValuatorName || c.custodyVaultRef);
    case 'INVENTORY':
      return profile === 'INVENTORY' || profile === 'WAREHOUSE_RECEIPT';
    case 'AGRI':
      return profile === 'LIVESTOCK' || profile === 'FARM_PRODUCT' || profile === 'WAREHOUSE_RECEIPT' || profile === 'INTELLECTUAL_PROPERTY';
    case 'LOCATION':
      return supportsPhysicalLocationProfile(profile);
    default:
      return false;
  }
}
