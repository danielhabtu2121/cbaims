import { MandatoryDocumentRule } from '../types';

export type CollateralCategoryBucket =
  | 'BUSINESS_MORTGAGE'
  | 'FINANCIAL'
  | 'AGRICULTURAL'
  | 'INVENTORY'
  | 'PRECIOUS_METAL'
  | 'CLEAN'
  | 'GUARANTEE'
  | 'PROPERTY_BUILDING'
  | 'VEHICLE_MACHINERY';

export interface MandatoryDocRuleMatchContext {
  category?: string | null;
  subtype?: string | null;
  segment?: string | null;
  ownershipType?: string | null;
  isUnderConstruction?: boolean;
  isSecondDegree?: boolean;
  propertyCertNumber?: string | null;
  includeRecommended?: boolean;
}

/**
 * Canonical requirement key for an Admin document rule / uploaded document.
 *
 * Only true aliases of the same physical document share a key so one uploaded
 * file does not wrongly satisfy a separate requirement. Keep aligned with
 * ValidationService.documentRequirementKey on the backend.
 */
export function canonicalDocKey(value?: string): string {
  const v = String(value || '')
    .toLowerCase()
    .replace(/[^a-z0-9]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (!v) return '';

  if (v.includes('building plan') || v.includes('cadastral') || v.includes('site plan')) return 'building-plan';
  if (v.includes('architectural')) return 'architectural-drawings';
  if (v.includes('bill of quantity') || v.includes('boq')) return 'bill-of-quantity';
  if (v.includes('building permit')) return 'building-permit';
  if (v.includes('engineer progress') || v.includes('progress report')) return 'engineer-progress-report';
  if (
    v.includes('title deed')
    || v.includes('certificate of title')
    || v.includes('property ownership')
    || v.includes('ownership cert')
    || v.includes('lhc')
    || v.includes('land holding')
  ) {
    return 'title-deed';
  }
  if (v.includes('valuation')) return 'valuation-report';
  if (v.includes('roadworthiness')) return 'roadworthiness-certificate';
  if (v.includes('vehicle') || v.includes('logbook') || v.includes('libre')) return 'vehicle-registration';
  if (v.includes('technical inspection') || v.includes('machine inspection')) return 'machine-technical-inspection';
  if (v.includes('machinery') && (v.includes('ownership') || v.includes('cert'))) return 'machinery-ownership';
  if (v.includes('customs')) return 'customs-clearance';
  if (v.includes('consent') || v.includes('pledge') || v.includes('third party')) return 'third-party-consent';
  if (v.includes('loan agreement') || v.includes('facility agreement') || v.includes('credit agreement')) return 'loan-agreement';
  if (v.includes('purchase') || v.includes('invoice') || v.includes('bill of sale')) return 'purchase-document';
  if (v.includes('registration letter') || (v.includes('registration') && v.includes('letter'))) return 'registration-letter';
  if (v.includes('mortgage') && (v.includes('registration') || v.includes('confirmation'))) return 'mortgage-registration-confirmation';
  if (v.includes('insurance')) return 'insurance';
  if (v.includes('warehouse receipt')) return 'warehouse-receipt';
  if (v.includes('veterinary')) return 'veterinary-health-certificate';
  if (v.includes('ear tag') || v.includes('eartag')) return 'livestock-ear-tag';
  if (v.includes('intellectual property') || v.includes('ip registration')) return 'ip-registration';
  if (v.includes('guarantee')) return 'guarantee-agreement';
  if (v.includes('board resolution') || v.includes('power of attorney')) return 'board-resolution';
  return v;
}

export function isWildcardSegment(segment?: string | null): boolean {
  const s = String(segment || '').toLowerCase().trim();
  return !s || s === 'all' || s === 'all segments' || s === 'all segment' || s === 'any' || s.includes('ifb') || s.includes('interest-free') || s.includes('interest free');
}

export function isWildcardCategory(category?: string | null): boolean {
  const c = String(category || '').toLowerCase().trim();
  return !c || c === 'all' || c === 'all categories' || c === 'all category' || c === 'all types' || c === 'all type' || c === 'any' || c.startsWith('all categor');
}

export function isWildcardSubtype(subtype?: string | null): boolean {
  const t = String(subtype || '').toLowerCase().replace(/\s+/g, ' ').trim();
  return !t || t === 'all' || t === 'any' || t === 'all types' || t === 'all type' || t === 'all sub-types' || t === 'all subtypes' || t === 'all sub types' || t === 'any sub-type' || t === 'any subtype';
}

export function normalizeSubtypeStems(value?: string | null): string {
  return String(value || '')
    .toLowerCase()
    .replace(/[^a-z0-9]/g, ' ')
    .replace(/\bmachineries\b/g, 'machinery')
    .replace(/\bvehicles\b/g, 'vehicle')
    .replace(/\bbuildings\b/g, 'building')
    .replace(/\bshares\b/g, 'share')
    .replace(/\bguarantees\b/g, 'guarantee')
    .replace(/\bproperties\b/g, 'property')
    .replace(/\breceipts\b/g, 'receipt')
    .replace(/\bproducts\b/g, 'product')
    .replace(/\brights\b/g, 'right')
    .replace(/\bsites\b/g, 'site')
    .replace(/\s+/g, ' ')
    .trim();
}

export function classifyCollateralBucket(category?: string | null, subtype?: string | null, fromRuleCategory = false): CollateralCategoryBucket | null {
  const c = String(category || '').toLowerCase().trim();
  const s = String(subtype || '').toLowerCase().trim();
  const combined = fromRuleCategory ? c : `${c} ${s}`.trim();
  if (!combined) return null;

  if (c.includes('business mortgage') || (!fromRuleCategory && s.includes('business mortgage'))) {
    return 'BUSINESS_MORTGAGE';
  }
  if (c.includes('clean') || c.includes('unsecured') || (!fromRuleCategory && s.includes('clean'))) {
    return 'CLEAN';
  }
  if (c.includes('precious metal') || c.includes('bullion') || (!fromRuleCategory && (s.includes('precious metal') || s.includes('bullion')))) {
    return 'PRECIOUS_METAL';
  }
  if (c.includes('inventory') || c.includes('merchant') || c.includes('merchandise') || (!fromRuleCategory && (s.includes('merchant') || s.includes('merchandise') || s.includes('inventory')))) {
    return 'INVENTORY';
  }
  if (
    c.includes('financial')
    || c.includes('cash')
    || c.includes('marketable share')
    || c.includes('casa')
    || c.includes('term deposit')
    || c.includes('share')
    || (!fromRuleCategory && (s.includes('share') || s.includes('government') || s.includes('treasury') || s.includes('deposit') || s.includes('casa') || s === 'cash' || s.includes('blocked account') || s.includes('bill of exchange') || s.includes('negotiable bill')))
  ) {
    return 'FINANCIAL';
  }
  if (
    c.includes('agricultur')
    || c === 'other'
    || c.includes('intangible')
    || c.includes('livestock')
    || c.includes('farm')
    || c.includes('warehouse')
    || (!fromRuleCategory && !c.includes('immovable') && (s.includes('livestock') || s.includes('farm') || s.includes('warehouse') || s.includes('intellectual')))
  ) {
    return 'AGRICULTURAL';
  }
  if (c.includes('guarantee') || c.includes('export lc') || c.includes('ecg') || (!fromRuleCategory && (s.includes('guarantee') || s.includes('export lc') || s.includes('ecg')))) {
    return 'GUARANTEE';
  }
  if (c.includes('immovable') || c.includes('real estate') || c.includes('real property') || c.includes('building') || c.includes('land') || c === 'property'
    || (!fromRuleCategory && (s.includes('building') || s.includes('land') || s.includes('real estate') || s.includes('coffee') || s === 'property'))) {
    return 'PROPERTY_BUILDING';
  }
  if (/\bmovable\b/i.test(c) || c.includes('vehicle') || c.includes('motor') || c.includes('machin') || c.includes('mpe') || c.includes('equipment') || c.includes('plant')
    || (!fromRuleCategory && (s.includes('vehicle') || s.includes('machin') || s.includes('equipment') || s.includes('mpe') || s.includes('plant')))) {
    return 'VEHICLE_MACHINERY';
  }
  return null;
}

export function matchesMandatoryDocumentRule(
  rule: MandatoryDocumentRule,
  ctx: MandatoryDocRuleMatchContext
): boolean {
  if (!rule) return false;
  if ((rule as any).active === false) return false;
  if (!ctx.includeRecommended && rule.mandatory === false) return false;

  const rc = (rule.collateralCategory || '').toLowerCase().trim();
  const rt = (rule.collateralType || '').toLowerCase().trim();
  const oc = (rule.ownershipCondition || '').toLowerCase().trim();
  const ac = (rule.applicabilityCondition || '').toLowerCase().trim();
  const dt = (rule.documentType || '').toLowerCase().trim();

  // 0. Business segment match
  if (!isWildcardSegment(rule.segment) && ctx.segment && ctx.segment.toLowerCase().trim() !== 'all') {
    const rn = String(rule.segment || '').toLowerCase().replace(/[^a-z0-9]/g, '');
    const sn = String(ctx.segment || '').toLowerCase().replace(/[^a-z0-9]/g, '');
    if (sn && !(rn === sn || rn.includes(sn) || sn.includes(rn))) {
      return false;
    }
  }

  const assetBucket = classifyCollateralBucket(ctx.category, ctx.subtype, false);
  const allCats = isWildcardCategory(rc);

  // Guard generic "All Categories" rules against cross-type leakage;
  // explicit Type/Category rules configured by Admin must be respected.
  if (allCats) {
    const docIsProperty = dt.includes('title deed') || dt.includes('building plan') || dt.includes('cadastral');
    const docIsVehicleMach = dt.includes('vehicle') || dt.includes('logbook') || dt.includes('libre') || dt.includes('machin');
    if (assetBucket === 'VEHICLE_MACHINERY' && docIsProperty) return false;
    if (assetBucket === 'PROPERTY_BUILDING' && docIsVehicleMach) return false;
    if ((assetBucket === 'FINANCIAL' || assetBucket === 'GUARANTEE' || assetBucket === 'CLEAN' || assetBucket === 'PRECIOUS_METAL') && (docIsProperty || docIsVehicleMach)) {
      return false;
    }
  } else {
    const ruleBucket = classifyCollateralBucket(rc, null, true);
    if (assetBucket && ruleBucket) {
      if (assetBucket !== ruleBucket) return false;
    } else if (rc) {
      const catLow = String(ctx.category || '').toLowerCase().trim();
      const subLow = String(ctx.subtype || '').toLowerCase().trim();
      if (!catLow.includes(rc) && !rc.includes(catLow) && !subLow.includes(rc) && !rc.includes(subLow)) {
        return false;
      }
    }
  }

  // 2. Collateral Type / Category scope match (matches both Collateral.type and Collateral.category)
  const subNorm = normalizeSubtypeStems(ctx.subtype);
  const catNorm = normalizeSubtypeStems(ctx.category);
  const isUnderCon = Boolean(ctx.isUnderConstruction);
  if (!isWildcardSubtype(rt)) {
    const ruleSubNorm = normalizeSubtypeStems(rt);
    let scopeMatched = false;

    if (ruleSubNorm.includes('construction')) {
      scopeMatched = isUnderCon || subNorm.includes('construction') || catNorm.includes('construction');
    } else {
      const matchesSub = Boolean(subNorm && (subNorm === ruleSubNorm || subNorm.includes(ruleSubNorm) || ruleSubNorm.includes(subNorm)));
      const matchesCat = Boolean(catNorm && (catNorm === ruleSubNorm || catNorm.includes(ruleSubNorm) || ruleSubNorm.includes(catNorm)));
      scopeMatched = matchesSub || matchesCat;
      if (!scopeMatched && ruleSubNorm.includes('land') && !ruleSubNorm.includes('building')) {
        scopeMatched = subNorm.includes('land') || catNorm.includes('land');
      }
      if (!scopeMatched && ruleSubNorm.includes('building') && !ruleSubNorm.includes('land')) {
        scopeMatched = subNorm.includes('building') || subNorm.includes('built') || catNorm.includes('building') || catNorm.includes('built');
      }
    }

    if (!scopeMatched) return false;
  }

  // 3. Ownership condition
  const isTp = String(ctx.ownershipType || '').toLowerCase().includes('third');
  if (oc && oc !== 'all' && oc !== 'any' && oc !== 'any ownership' && oc !== 'all ownership') {
    if (oc.includes('third') && !isTp) return false;
    if (oc.includes('borrower') && isTp) return false;
  }

  // 4. Applicability condition
  if (ac && ac !== 'none' && ac !== 'all' && ac !== 'all conditions' && ac !== 'standard' && ac !== 'standard asset') {
    if ((ac.includes('construction') || ac.includes('remaining works') || ac.includes('boq')) && !isUnderCon && !subNorm.includes('construction')) {
      return false;
    }
    if ((ac.includes('leasehold') || ac.includes('lease fee') || ac === 'leased' || ac === 'lease')
      && !subNorm.includes('lease')
      && !String(ctx.propertyCertNumber || '').toLowerCase().includes('lease')) {
      return false;
    }
    if ((ac.includes('second') || ac.includes('2nd')) && !ctx.isSecondDegree) {
      return false;
    }
  }

  return true;
}

export function resolveApplicableMandatoryDocumentRules(
  rules: MandatoryDocumentRule[],
  ctx: MandatoryDocRuleMatchContext
): MandatoryDocumentRule[] {
  if (!Array.isArray(rules) || rules.length === 0) return [];
  const relevant = rules
    .filter((r) => matchesMandatoryDocumentRule(r, ctx))
    .sort((a, b) => rulePrecedence(b) - rulePrecedence(a));

  const deduped: MandatoryDocumentRule[] = [];
  const seenKeys = new Set<string>();
  relevant.forEach((rule) => {
    const key = (canonicalDocKey(rule.documentType) || rule.documentType || '').toLowerCase().trim();
    if (!key || seenKeys.has(key)) return;
    seenKeys.add(key);
    deduped.push(rule);
  });
  return deduped;
}

function rulePrecedence(rule: MandatoryDocumentRule): number {
  let score = 0;
  if (!isWildcardSegment(rule.segment)) score += 1000;
  if (rule.mandatory !== false) score += 100;
  if (!isWildcardSubtype(rule.collateralType)) score += 10;
  const oc = String(rule.ownershipCondition || '').toLowerCase().trim();
  if (oc && oc !== 'all' && oc !== 'any') score += 5;
  const ac = String(rule.applicabilityCondition || '').toLowerCase().trim();
  if (ac && ac !== 'all' && ac !== 'standard') score += 2;
  return score;
}
