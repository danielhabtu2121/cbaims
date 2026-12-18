package com.bank.cims.service;

import com.bank.cims.model.Collateral;
import com.bank.cims.model.CollateralTaxonomy;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Authoritative shared resolver mapping Admin Collateral Taxonomy rules, CBS Type/Category codes,
 * legacy CBAIMS taxonomy buckets, and isolated Asset Field Profiles.
 */
public final class CollateralTaxonomyResolver {

    public enum CollateralFieldProfile {
        BUILDING,
        LAND,
        VEHICLE,
        MACHINERY,
        BUSINESS_MORTGAGE,
        PRECIOUS_METAL,
        INVENTORY,
        MARKETABLE_SHARE,
        CASH_EQUIVALENT,
        GUARANTEE,
        CLEAN,
        LIVESTOCK,
        FARM_PRODUCT,
        WAREHOUSE_RECEIPT,
        INTELLECTUAL_PROPERTY,
        GENERAL
    }

    private static final Pattern MOVABLE_WORD = Pattern.compile("\\bmovable\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LAND_WORD = Pattern.compile("\\bland\\b", Pattern.CASE_INSENSITIVE);

    private CollateralTaxonomyResolver() {}

    public static CollateralFieldProfile parseProfile(String rawProfile) {
        if (rawProfile == null || rawProfile.isBlank()) return null;
        String norm = rawProfile.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            CollateralFieldProfile parsed = CollateralFieldProfile.valueOf(norm);
            return parsed == CollateralFieldProfile.GENERAL ? null : parsed;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static Optional<CollateralTaxonomy> findMatchingTaxonomy(
            List<CollateralTaxonomy> taxonomies,
            String category,
            String type) {
        if (taxonomies == null || taxonomies.isEmpty()) return Optional.empty();
        String cat = category != null ? category.trim() : "";
        String typ = type != null ? type.trim() : "";
        if (cat.isBlank() && typ.isBlank()) return Optional.empty();

        List<CollateralTaxonomy> active = taxonomies.stream()
                .filter(Objects::nonNull)
                .filter(CollateralTaxonomy::isActive)
                .toList();
        List<CollateralTaxonomy> pool = active.isEmpty() ? taxonomies : active;

        // Tier 1: Exact category + exact subCategory
        if (!cat.isBlank() && !typ.isBlank()) {
            for (CollateralTaxonomy t : pool) {
                if (equalsTrim(t.getCategory(), cat) && equalsTrim(t.getSubCategory(), typ)) {
                    return Optional.of(t);
                }
            }
            // Swapped CBS orientation: col.category = Excel Col D (t.subCategory), col.type = Excel Col B (t.category)
            for (CollateralTaxonomy t : pool) {
                if (equalsTrim(t.getSubCategory(), cat) && equalsTrim(t.getCategory(), typ)) {
                    return Optional.of(t);
                }
            }
        }

        // Tier 2: Match by CBS category code if numeric/alpha code passed
        if (!cat.isBlank()) {
            for (CollateralTaxonomy t : pool) {
                if (t.getCbsCategoryCode() != null && !t.getCbsCategoryCode().isBlank()
                        && t.getCbsCategoryCode().trim().equalsIgnoreCase(cat)) {
                    return Optional.of(t);
                }
            }
        }

        // Tier 3: Fuzzy subtype within matching category
        if (!cat.isBlank() && !typ.isBlank()) {
            for (CollateralTaxonomy t : pool) {
                if (t.getCategory() != null && isCategoryMatch(t.getCategory(), cat)
                        && t.getSubCategory() != null && isSubCategoryMatch(t.getSubCategory(), typ)) {
                    return Optional.of(t);
                }
            }
        }

        // Tier 4: Exact match where col.category is actually a configured subCategory (e.g. CBS "Building", "Share Certificate")
        if (!cat.isBlank()) {
            for (CollateralTaxonomy t : pool) {
                if (equalsTrim(t.getSubCategory(), cat)) {
                    return Optional.of(t);
                }
            }
        }

        // Tier 5: Exact category-only match (preferring matrix rows with explicit profile over generic rows)
        if (!cat.isBlank()) {
            Optional<CollateralTaxonomy> exactCatWithProfile = pool.stream()
                    .filter(t -> equalsTrim(t.getCategory(), cat) && parseProfile(t.getFieldProfile()) != null)
                    .findFirst();
            if (exactCatWithProfile.isPresent()) return exactCatWithProfile;

            Optional<CollateralTaxonomy> exactCat = pool.stream()
                    .filter(t -> equalsTrim(t.getCategory(), cat))
                    .findFirst();
            if (exactCat.isPresent()) return exactCat;

            for (CollateralTaxonomy t : pool) {
                if (t.getCategory() != null && isCategoryMatch(t.getCategory(), cat)) {
                    return Optional.of(t);
                }
            }
        }

        return Optional.empty();
    }

    public static CollateralFieldProfile resolveFieldProfile(
            Collateral collateral,
            List<CollateralTaxonomy> taxonomies) {
        if (collateral == null) return CollateralFieldProfile.GENERAL;
        return resolveFieldProfile(collateral.getCategory(), collateral.getType(), taxonomies);
    }

    public static CollateralFieldProfile resolveFieldProfile(
            String category,
            String type,
            List<CollateralTaxonomy> taxonomies) {
        Optional<CollateralTaxonomy> matched = findMatchingTaxonomy(taxonomies, category, type);
        if (matched.isPresent()) {
            CollateralFieldProfile configured = parseProfile(matched.get().getFieldProfile());
            if (configured != null) {
                // Guard generic Movable/Agricultural/Financial category fallback when subtype makes exact asset clear
                CollateralFieldProfile fromSubtype = inferFieldProfileFromText(type);
                if (fromSubtype != CollateralFieldProfile.GENERAL && isSpecificOverrideNeeded(configured, fromSubtype)) {
                    return fromSubtype;
                }
                return configured;
            }
        }
        return inferFieldProfile(category, type);
    }

    private static boolean isSpecificOverrideNeeded(CollateralFieldProfile configured, CollateralFieldProfile subtypeProfile) {
        if (configured == CollateralFieldProfile.BUILDING && subtypeProfile == CollateralFieldProfile.BUSINESS_MORTGAGE) {
            return true;
        }
        if (configured == CollateralFieldProfile.VEHICLE && subtypeProfile == CollateralFieldProfile.MACHINERY) {
            return true;
        }
        if ((configured == CollateralFieldProfile.FARM_PRODUCT || configured == CollateralFieldProfile.GENERAL)
                && (subtypeProfile == CollateralFieldProfile.LIVESTOCK
                || subtypeProfile == CollateralFieldProfile.WAREHOUSE_RECEIPT
                || subtypeProfile == CollateralFieldProfile.INTELLECTUAL_PROPERTY
                || subtypeProfile == CollateralFieldProfile.INVENTORY)) {
            return true;
        }
        return false;
    }

    public static CollateralFieldProfile inferFieldProfile(String category, String type) {
        String cat = category != null ? category.trim() : "";
        String typ = type != null ? type.trim() : "";

        // Specific category-level or type-level Business Mortgage / Clean / Precious Metal / Guarantee / Cash / Shares / Inventory
        CollateralFieldProfile byCategorySpecific = inferSpecificClassification(cat);
        CollateralFieldProfile byTypeSpecific = inferSpecificClassification(typ);

        if (byCategorySpecific == CollateralFieldProfile.BUSINESS_MORTGAGE || byTypeSpecific == CollateralFieldProfile.BUSINESS_MORTGAGE) {
            return CollateralFieldProfile.BUSINESS_MORTGAGE;
        }
        if (byCategorySpecific == CollateralFieldProfile.CLEAN || byTypeSpecific == CollateralFieldProfile.CLEAN) {
            return CollateralFieldProfile.CLEAN;
        }
        if (byCategorySpecific == CollateralFieldProfile.PRECIOUS_METAL || byTypeSpecific == CollateralFieldProfile.PRECIOUS_METAL) {
            return CollateralFieldProfile.PRECIOUS_METAL;
        }
        if (byCategorySpecific == CollateralFieldProfile.GUARANTEE || byTypeSpecific == CollateralFieldProfile.GUARANTEE) {
            return CollateralFieldProfile.GUARANTEE;
        }
        if (byCategorySpecific == CollateralFieldProfile.CASH_EQUIVALENT || byTypeSpecific == CollateralFieldProfile.CASH_EQUIVALENT) {
            return CollateralFieldProfile.CASH_EQUIVALENT;
        }
        if (byCategorySpecific == CollateralFieldProfile.MARKETABLE_SHARE || byTypeSpecific == CollateralFieldProfile.MARKETABLE_SHARE) {
            return CollateralFieldProfile.MARKETABLE_SHARE;
        }
        if (byCategorySpecific == CollateralFieldProfile.INVENTORY || byTypeSpecific == CollateralFieldProfile.INVENTORY) {
            return CollateralFieldProfile.INVENTORY;
        }
        if (byTypeSpecific == CollateralFieldProfile.LIVESTOCK || byCategorySpecific == CollateralFieldProfile.LIVESTOCK) {
            return CollateralFieldProfile.LIVESTOCK;
        }
        if (byTypeSpecific == CollateralFieldProfile.WAREHOUSE_RECEIPT || byCategorySpecific == CollateralFieldProfile.WAREHOUSE_RECEIPT) {
            return CollateralFieldProfile.WAREHOUSE_RECEIPT;
        }
        if (byTypeSpecific == CollateralFieldProfile.INTELLECTUAL_PROPERTY || byCategorySpecific == CollateralFieldProfile.INTELLECTUAL_PROPERTY) {
            return CollateralFieldProfile.INTELLECTUAL_PROPERTY;
        }
        if (byTypeSpecific == CollateralFieldProfile.MACHINERY || byCategorySpecific == CollateralFieldProfile.MACHINERY) {
            return CollateralFieldProfile.MACHINERY;
        }
        if (byTypeSpecific == CollateralFieldProfile.VEHICLE || byCategorySpecific == CollateralFieldProfile.VEHICLE) {
            return CollateralFieldProfile.VEHICLE;
        }
        if (byTypeSpecific == CollateralFieldProfile.LAND) {
            return CollateralFieldProfile.LAND;
        }
        if (byTypeSpecific == CollateralFieldProfile.FARM_PRODUCT || byCategorySpecific == CollateralFieldProfile.FARM_PRODUCT) {
            return CollateralFieldProfile.FARM_PRODUCT;
        }
        if (byCategorySpecific == CollateralFieldProfile.LAND) {
            return CollateralFieldProfile.LAND;
        }
        if (byTypeSpecific == CollateralFieldProfile.BUILDING || byCategorySpecific == CollateralFieldProfile.BUILDING) {
            return CollateralFieldProfile.BUILDING;
        }

        // Combined fallback
        return inferFieldProfileFromText((cat + " " + typ).trim());
    }

    private static CollateralFieldProfile inferSpecificClassification(String raw) {
        if (raw == null || raw.isBlank()) return CollateralFieldProfile.GENERAL;
        String t = raw.trim().toLowerCase(Locale.ROOT);

        if (t.contains("business mortgage")) return CollateralFieldProfile.BUSINESS_MORTGAGE;
        if (t.contains("clean") || t.contains("unsecured")) return CollateralFieldProfile.CLEAN;
        if (t.contains("precious metal") || t.contains("bullion") || t.contains("valuable asset")) return CollateralFieldProfile.PRECIOUS_METAL;
        if (t.contains("guarantee") || t.contains("export lc") || t.contains("ecg")) return CollateralFieldProfile.GUARANTEE;

        if (t.contains("casa") || t.contains("term deposit") || t.contains("fixed deposit")
                || t.equals("cash") || t.contains("cash and cash") || t.contains("cash collateral") || t.contains("blocked account")
                || t.contains("negotiable bill") || t.contains("bill of payment") || t.contains("bill of exchange")) {
            return CollateralFieldProfile.CASH_EQUIVALENT;
        }
        if (t.contains("share") || t.contains("government") || t.contains("treasury") || t.contains("security issued") || t.contains("bond")) {
            return CollateralFieldProfile.MARKETABLE_SHARE;
        }
        if (t.equals("financial assets") || t.contains("financial asset")) {
            return CollateralFieldProfile.CASH_EQUIVALENT;
        }

        if (t.contains("livestock") || t.contains("cattle") || t.contains("dairy") || t.contains("breeding herd")) {
            return CollateralFieldProfile.LIVESTOCK;
        }
        if (t.contains("warehouse receipt") || t.contains("ecx")) {
            return CollateralFieldProfile.WAREHOUSE_RECEIPT;
        }
        if (t.contains("intellectual property") || t.contains("intangible") || t.contains("patent") || t.contains("trademark")) {
            return CollateralFieldProfile.INTELLECTUAL_PROPERTY;
        }
        if (t.contains("merchant") || t.contains("merchandise") || t.contains("inventory")) {
            return CollateralFieldProfile.INVENTORY;
        }
        if (t.contains("farm") || t.contains("crop") || t.contains("coffee") || t.contains("plantation")) {
            return CollateralFieldProfile.FARM_PRODUCT;
        }
        if (t.contains("machin") || t.contains("mpe") || t.contains("plant and machin") || t.contains("equipment") || t.contains("furniture")) {
            return CollateralFieldProfile.MACHINERY;
        }
        if (t.contains("vehicle") || t.contains("motor") || t.contains("automobile") || t.contains("car")
                || t.contains("truck") || t.contains("bus") || t.contains("trailer") || t.contains("van") || t.contains("pickup")) {
            return CollateralFieldProfile.VEHICLE;
        }
        if (t.contains("land use right") || (LAND_WORD.matcher(t).find() && !t.contains("building"))) {
            return CollateralFieldProfile.LAND;
        }
        if (t.contains("immovable") || t.contains("building") || t.contains("real estate") || t.contains("real property")
                || t.equals("property") || t.contains("commercial property") || t.contains("residential") || t.contains("mixed-use")
                || t.contains("villa") || t.contains("apartment") || t.contains("hotel") || t.contains("factory") || t.contains("warehouse")) {
            return CollateralFieldProfile.BUILDING;
        }
        if (MOVABLE_WORD.matcher(t).find()) {
            return CollateralFieldProfile.VEHICLE;
        }
        if (t.contains("agricultur")) {
            return CollateralFieldProfile.FARM_PRODUCT;
        }
        return CollateralFieldProfile.GENERAL;
    }

    private static CollateralFieldProfile inferFieldProfileFromText(String raw) {
        return inferSpecificClassification(raw);
    }

    public static boolean supportsLandValuation(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.BUILDING || profile == CollateralFieldProfile.LAND;
    }

    public static boolean supportsTitleDeedOrLhc(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.BUILDING || profile == CollateralFieldProfile.LAND;
    }

    public static boolean supportsUnderConstruction(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.BUILDING;
    }

    public static boolean supportsPhysicalLocation(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.BUILDING
                || profile == CollateralFieldProfile.LAND
                || profile == CollateralFieldProfile.MACHINERY
                || profile == CollateralFieldProfile.BUSINESS_MORTGAGE
                || profile == CollateralFieldProfile.INVENTORY
                || profile == CollateralFieldProfile.FARM_PRODUCT
                || profile == CollateralFieldProfile.WAREHOUSE_RECEIPT
                || profile == CollateralFieldProfile.LIVESTOCK;
    }

    public static boolean requiresVehicleIdentifiers(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.VEHICLE;
    }

    public static boolean isMovableValuationCycle(CollateralFieldProfile profile) {
        return profile == CollateralFieldProfile.VEHICLE
                || profile == CollateralFieldProfile.MACHINERY
                || profile == CollateralFieldProfile.BUSINESS_MORTGAGE
                || profile == CollateralFieldProfile.INVENTORY
                || profile == CollateralFieldProfile.LIVESTOCK;
    }

    /**
     * Semantic category matching across legacy (6-group) and matrix (Excel CBS Type / Category) labels.
     * Critically avoids false substring collisions such as "immovable".contains("movable").
     */
    public static boolean isCategoryMatch(String catA, String catB) {
        if (catA == null || catB == null) return false;
        String a = catA.trim().toLowerCase(Locale.ROOT);
        String b = catB.trim().toLowerCase(Locale.ROOT);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;

        CollateralFieldProfile pa = inferSpecificClassification(a);
        CollateralFieldProfile pb = inferSpecificClassification(b);
        if (pa != CollateralFieldProfile.GENERAL && pb != CollateralFieldProfile.GENERAL && pa == pb) {
            return true;
        }

        boolean aImmovable = a.contains("immovable") || a.contains("real estate") || a.contains("real property") || a.equals("property") || a.equals("building");
        boolean bImmovable = b.contains("immovable") || b.contains("real estate") || b.contains("real property") || b.equals("property") || b.equals("building");
        if (aImmovable && bImmovable) return true;
        if (aImmovable ^ bImmovable) {
            // Do not let Immovable match Movable via substring
            if (MOVABLE_WORD.matcher(a).find() || MOVABLE_WORD.matcher(b).find()) return false;
        }

        boolean aMovable = MOVABLE_WORD.matcher(a).find() || a.equals("vehicle") || a.equals("vehicles");
        boolean bMovable = MOVABLE_WORD.matcher(b).find() || b.equals("vehicle") || b.equals("vehicles");
        if (aMovable && bMovable) return true;

        boolean aFinancial = a.contains("financial") || a.contains("cash") || a.contains("share") || a.contains("casa") || a.contains("term deposit") || a.contains("negotiable bill");
        boolean bFinancial = b.contains("financial") || b.contains("cash") || b.contains("share") || b.contains("casa") || b.contains("term deposit") || b.contains("negotiable bill");
        if (aFinancial && bFinancial) return true;

        boolean aMach = a.contains("machin") || a.contains("mpe") || a.contains("plant");
        boolean bMach = b.contains("machin") || b.contains("mpe") || b.contains("plant");
        if (aMach && bMach) return true;

        boolean aGuar = a.contains("guarantee") || a.contains("export lc") || a.contains("ecg");
        boolean bGuar = b.contains("guarantee") || b.contains("export lc") || b.contains("ecg");
        if (aGuar && bGuar) return true;

        // Safe word-boundary/containment check (never matches "movable" against "immovable")
        return !aImmovable && !bImmovable && (a.contains(b) || b.contains(a));
    }

    public static boolean isSubCategoryMatch(String subA, String subB) {
        if (subA == null || subB == null) return false;
        String a = subA.trim().toLowerCase(Locale.ROOT);
        String b = subB.trim().toLowerCase(Locale.ROOT);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        CollateralFieldProfile pa = inferSpecificClassification(a);
        CollateralFieldProfile pb = inferSpecificClassification(b);
        if (pa != CollateralFieldProfile.GENERAL && pb != CollateralFieldProfile.GENERAL && pa == pb) {
            return true;
        }
        return a.contains(b) || b.contains(a);
    }

    private static boolean equalsTrim(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }
}
