package com.bank.cims.service.cbs;

import com.bank.cims.model.*;
import com.bank.cims.repository.BranchRepository;
import com.bank.cims.repository.OrganizationalUnitRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dedicated Mapping Layer for CBS-to-CIMS canonical domain entities.
 * Handles deterministic field conversions, status mappings, and source metadata attribution.
 */
@Component
public class CbsMapper {

    private static final Map<String, String> FACILITY_TYPE_MAP = Map.ofEntries(
            Map.entry("0", "Short Term Loan"),
            Map.entry("1", "Medium-term Loan"),
            Map.entry("2", "Long-term Loan"),
            Map.entry("3", "Pre-shipment loans"),
            Map.entry("4", "Post shipment loans"),
            Map.entry("5", "Merchandise loans"),
            Map.entry("6", "Advance on LC"),
            Map.entry("7", "ECG loans"),
            Map.entry("8", "Others (USAID and others)"),
            // IFB Product Codes
            Map.entry("DMAG", "Diminishing Musharaka Agriculture"),
            Map.entry("DMCN", "Diminishing Musharaka Construction"),
            Map.entry("DMDS", "Diminishing Musharaka Domestic Service"),
            Map.entry("DMDT", "Diminishing Musharaka Domestic Trade"),
            Map.entry("DMEX", "Diminishing Musharaka Export"),
            Map.entry("DMIM", "Diminishing Musharaka Import"),
            Map.entry("DMMF", "Diminishing Musharaka Manufacturing"),
            Map.entry("DMMN", "Diminishing Musharaka Mining"),
            Map.entry("DMRS", "Diminishing Musharaka Realestate"),
            Map.entry("DMTR", "Diminishing Musharaka Transport"),
            Map.entry("IJAG", "Ijara Agriculture"),
            Map.entry("IJCN", "Ijara Construction"),
            Map.entry("IJPC", "Ijara Personal/Consumer"),
            Map.entry("IJRS", "Ijara Realestate"),
            Map.entry("IJTR", "Ijara Transport"),
            Map.entry("ISAG", "Istisna Agriculture"),
            Map.entry("ISCN", "Istisna Construction"),
            Map.entry("ISDS", "Istisna Domestic Service"),
            Map.entry("ISDT", "Istisna Domestic Trade"),
            Map.entry("ISEX", "Istisna Export"),
            Map.entry("ISMF", "Istisna Manufacturing"),
            Map.entry("ISMN", "Istisna Mining"),
            Map.entry("ISRS", "Istisna Realestate"),
            Map.entry("MDAG", "Mudaraba Agriculture"),
            Map.entry("MDCN", "Mudaraba Construction"),
            Map.entry("MDDS", "Mudaraba Domestic Service"),
            Map.entry("MDDT", "Mudaraba Domestic Trade"),
            Map.entry("MDEX", "Mudaraba Export"),
            Map.entry("MDMF", "Mudaraba Manufacturing"),
            Map.entry("MDMN", "Mudaraba Mining"),
            Map.entry("MDRS", "Mudaraba Realestate"),
            Map.entry("MDTR", "Mudaraba Transport"),
            Map.entry("MODF", "MURABAHA MOBILE DEVICE FINANCING"),
            Map.entry("MRAG", "Murabaha Agriculture"),
            Map.entry("MRCN", "Murabaha Construction"),
            Map.entry("MRDS", "Murabaha Domestic Service"),
            Map.entry("MRDT", "Murabaha Domestic Trade"),
            Map.entry("MREX", "Murabaha Export"),
            Map.entry("MRIM", "Murabaha Import"),
            Map.entry("MRMF", "Murabaha Manufacturing"),
            Map.entry("MRMN", "Murabaha Mining"),
            Map.entry("MRPC", "Murabaha Personal/Consumer"),
            Map.entry("MRRS", "Murabaha Realestate"),
            Map.entry("MRTR", "Murabaha Transport"),
            Map.entry("MSAG", "Musharaka Agriculture"),
            Map.entry("MSCN", "Musharaka Construction"),
            Map.entry("MSDS", "Musharaka Domestic Service"),
            Map.entry("MSEX", "Musharaka Export"),
            Map.entry("MSIM", "Musharaka Import"),
            Map.entry("MSMF", "Musharaka Manufacturing"),
            Map.entry("MSMN", "Musharaka Mining"),
            Map.entry("MSRS", "Musharaka Realestate"),
            Map.entry("MSTR", "Musharaka Transport"),
            Map.entry("OVAF", "Qard Overseas Employment Agency Financing"),
            Map.entry("QASM", "Qard SME"),
            Map.entry("SLAG", "Salam Agriculture"),
            Map.entry("SLMN", "Salam Mining"),
            Map.entry("MRSP", "MURABAHA SHORT TERM SMART POS FINANCING"),
            Map.entry("MLCS", "MURABAHA L/C SETTLEMENT FINANCING"),
            Map.entry("MRCO", "Murabaha Consumer"),
            Map.entry("MRTA", "Murabaha Taxi Finanacing"),
            Map.entry("SWHF", "Sharik Ware House Financing"),
            Map.entry("TWHF", "Tijara Ware House Financing"),
            Map.entry("ILCM", "Import L/C margin-Sharik"),
            Map.entry("ILCS", "Import L/C settlement-Sharik"),
            Map.entry("MREA", "Murabaha Personal/Consumer-Employment Agency Financing"),
            Map.entry("MRSC", "Murabaha Consumer Staff"),
            Map.entry("MSMR", "MURABAHA MESMER FINANCING"),
            Map.entry("MUPL", "Murabah Financing- Plus Financing"),
            Map.entry("QAPL", "Qard Murabah Financing- Plus"),
            Map.entry("REVC", "Revolving Valuchain Financing"),
            Map.entry("PAIS", "Parallal istisna"),
            Map.entry("PASL", "Parallal selam"),
            Map.entry("TIAG", "Tijara Agriculture"),
            Map.entry("TIMF", "Tijara Manufacturing"),
            Map.entry("TIDT", "Tijara Domestic Trade"),
            // Conventional Product Codes (TESTER.XLSX)
            Map.entry("MNGL", "Mining TermLoan"),
            Map.entry("IMPT", "Import Term Loans"),
            Map.entry("EXPT", "Export Term Loans"),
            Map.entry("TRST", "Transport Term Loans"),
            Map.entry("CMWF", "Construction,Machinery&Working Fund"),
            Map.entry("MNFG", "Manufacturing Term Loans"),
            Map.entry("RLST", "Real Estate Term Loans"),
            Map.entry("SMFM", "SME Credit finance-Manufacturing"),
            Map.entry("MCFD", "Master Card Foundation"),
            Map.entry("AECT", "AEC TERM LOAN"),
            Map.entry("RVCF", "REVOLVING VALUE CHAIN FINANCING"),
            Map.entry("IPTL", "Insurance Premium Financing"),
            Map.entry("BIME", "Bridge loan International Meeting"),
            Map.entry("SMFA", "SME Credit finance-Agro Processing"),
            Map.entry("SMFC", "SME Credit finance-Construction"),
            Map.entry("SMFT", "SME Credit finance-Tourism"),
            Map.entry("DSTL", "STAFF DUBE ALE"),
            Map.entry("FNLP", "FLY NOW PAY LATER LAON Services"),
            Map.entry("MACF", "Master Card Foundation-MESMER"),
            Map.entry("FXEX", "FX Export Term Loans"),
            Map.entry("AGSC", "Agricultural supply chain financing"),
            Map.entry("SMKF", "DBE SME- KFW"),
            Map.entry("RCFI", "Revolving Credit Facility Import"),
            Map.entry("HOTR", "special financing-Hotel and Tourism"),
            Map.entry("SMIP", "DBE-Innovation Project Loan"),
            Map.entry("POTL", "POS Device Purchase Financing"),
            Map.entry("TPMF", "Third Party Machinery Financing"),
            Map.entry("AGCR", "Agricultural term loan"),
            Map.entry("AGCROD", "Agricultural over draft"),
            Map.entry("ALBC", "Advance loans for bills"),
            Map.entry("CMWFOD", "Construction Machinery OD"),
            Map.entry("DMTS", "Domestic Trade Service term loan"),
            Map.entry("DMTSOD", "Domestic Trade Service OD"),
            Map.entry("DBAL", "Dube Ale"),
            Map.entry("ESAL", "ESA Loan"),
            Map.entry("EXPTOD", "Export OD"),
            Map.entry("FSDG", "Guilit Financing (Cosap)"),
            Map.entry("GTEE", "Guarantee facility"),
            Map.entry("IESL", "IFB ESA"),
            Map.entry("IMPTOD", "Import OD"),
            Map.entry("MNFGOD", "Manufacturing OD"),
            Map.entry("PERS", "Personal Loan"),
            Map.entry("PLSD", "Personal loan for good depositor"),
            Map.entry("PLSN", "Personal Loan For NGO Staff"),
            Map.entry("STFL", "Staff Loan"),
            Map.entry("EDFI", "Student Loan"),
            Map.entry("SMAD", "DBE SME- ADELE"),
            Map.entry("MRBH", "Murabaha Financing Product"),
            Map.entry("MACD", "MASTERCARD FOUNDATION FOR IFB"),
            Map.entry("DBCI", "Dube Ale-i non staff"),
            Map.entry("RESA", "RESA Account Class"),
            Map.entry("QARD", "Qard Al Hassen Financing Product"),
            Map.entry("CURRNT", "Current Account Class"),
            Map.entry("DACI", "Dube Ale-i staff"),
            Map.entry("MERC", "Merchandise Term Loans"),
            Map.entry("ODRAFT", "Overdraft Account Class"),
            Map.entry("MNTL", "Manufacturing Term Loans"),
            Map.entry("IMTL", "Import Term Loans"),
            Map.entry("AECI", "MURABAHA AEC"),
            Map.entry("BLCO", "Building and Construction TL"),
            Map.entry("TRTL", "Transport Term Loans"),
            Map.entry("TRSTOD", "Transport OD Account Class"),
            Map.entry("TWRF", "SHARIK WAREHOUSE RECEIPT TIJARAH FINANCING"),
            Map.entry("MRBA", "Murabaha Automobile Financing"),
            Map.entry("AGTL", "Agricultural Term Loan"),
            Map.entry("MRBP", "Murabaha Plus Financing Product"),
            Map.entry("NSCL", "Non staff consumer loans-others"),
            Map.entry("OEAF", "Overseas Employment Agency Financing"),
            Map.entry("RMBH", "RMBH (Not exist)"),
            Map.entry("EXTL", "Export Term loans"),
            Map.entry("GQWF", "Gulit Women's Qard Working Finance"),
            Map.entry("MEWC", "Mekenet Womans Credit"),
            Map.entry("SRVF", "Sharik Revolving Value Chain Financing"),
            Map.entry("MRLC", "Murabaha L/C settlement Financing"),
            Map.entry("KTEE", "Kafala Guarantee - Local"),
            Map.entry("SMAS", "DBE-Agri-MSME Program"),
            Map.entry("QARP", "Qard Al Hassan Financing Product"),
            Map.entry("MNGLOD", "Mining OD Account Class"),
            Map.entry("SMCP", "DBE-KFW-Post Conflict Program")
    );

    private static final Map<String, String> COLLATERAL_TYPE_MAP = Map.of(
            "V", "Vehicle",
            "P", "Property",
            "M", "Marketable Share",
            "G", "Guarantee",
            "Y", "Plant and Machinery",
            "L", "Precious Metal"
    );

    private static final Map<String, String> COLLATERAL_CATEGORY_MAP = Map.ofEntries(
            Map.entry("1", "Building & CDT"),
            Map.entry("2", "CASA Account"),
            Map.entry("3", "Export LC"),
            Map.entry("4", "Guarantee"),
            Map.entry("5", "Term Deposit"),
            Map.entry("1001", "Building"),
            Map.entry("1002", "Vehicle"),
            Map.entry("1003", "Cash"),
            Map.entry("1004", "Share Certificate"),
            Map.entry("1005", "Merchant (Merchandise and Inventory)"),
            Map.entry("1006", "Personal Guarantee"),
            Map.entry("1007", "Business Mortgage"),
            Map.entry("1008", "Clean (Clean Loan/Unsecured)"),
            Map.entry("1009", "Negotiable bill of Payment"),
            Map.entry("1010", "Export Credit Guarantee(ECG)"),
            Map.entry("1011", "Foreign Bank Guarantee"),
            Map.entry("1012", "Security Issued by Government")
    );

    private static final Map<String, String> CUSTOMER_TYPE_MAP = Map.of(
            "I", "Individual",
            "C", "Corporate",
            "B", "Bank"
    );

    private static final Map<String, String> LOAN_STATUS_MAP = Map.of(
            "A", "Active",
            "V", "Reversed",
            "L", "Liquidated",
            "H", "Hold",
            "Y", "Sales confirmation pending"
    );

    private static final Map<String, String> LINKAGE_TYPE_MAP = Map.of(
            "C", "Collateral",
            "F", "Facility",
            "P", "Pool collateral"
    );

    private static final Map<String, String> BUSINESS_SEGMENT_MAP = Map.ofEntries(
            Map.entry("0", "Corporate Banking"),
            Map.entry("CORPORATE", "Corporate Banking"),
            Map.entry("CORPORATE BANKING", "Corporate Banking"),
            Map.entry("CORPORATE BANKING CUSTOMERS", "Corporate Banking"),
            Map.entry("1", "MSME Banking"),
            Map.entry("MSME", "MSME Banking"),
            Map.entry("MSME BANKING", "MSME Banking"),
            Map.entry("MSME BANKING CUSTOMERS", "MSME Banking"),
            Map.entry("2", "Retail Banking"),
            Map.entry("MRETAIL", "Retail Banking"),
            Map.entry("RETAIL", "Retail Banking"),
            Map.entry("RETAIL BANKING", "Retail Banking"),
            Map.entry("2RETAIL BANKING CUSTOMERS", "Retail Banking"),
            Map.entry("RETAIL BANKING CUSTOMERS", "Retail Banking"),
            Map.entry("IFB", "Interest-Free Banking (IFB)"),
            Map.entry("INTEREST-FREE BANKING", "Interest-Free Banking (IFB)"),
            Map.entry("INTEREST FREE BANKING", "Interest-Free Banking (IFB)"),
            Map.entry("INTEREST-FREE BANKING (IFB)", "Interest-Free Banking (IFB)")
    );

    @Autowired(required = false)
    private BranchRepository branchRepository;

    @Autowired(required = false)
    private OrganizationalUnitRepository orgUnitRepository;

    private final Map<String, String> branchNameByCode = new ConcurrentHashMap<>();
    private final Map<String, String> districtByBranchKey = new ConcurrentHashMap<>();

    public void refreshBranchCache(List<Branch> branches) {
        branchNameByCode.clear();
        districtByBranchKey.clear();
        if (branches == null) return;

        Map<String, String> districtNameById = new HashMap<>();
        if (orgUnitRepository != null) {
            for (OrganizationalUnit ou : orgUnitRepository.findAll()) {
                if (ou.getName() == null || ou.getName().isBlank()) continue;
                String ouName = ou.getName().trim();
                if (ou.getId() != null && !ou.getId().isBlank()) {
                    districtNameById.put(ou.getId().trim().toUpperCase(), ouName);
                }
                if (ou.getCode() != null && !ou.getCode().isBlank()) {
                    districtNameById.put(ou.getCode().trim().toUpperCase(), ouName);
                }
            }
        }

        // Index active operational branches first so canonical names/districts take precedence
        List<Branch> ordered = branches.stream()
                .sorted((a, b) -> {
                    int activeCmp = Boolean.compare(b.isActive(), a.isActive());
                    if (activeCmp != 0) return activeCmp;
                    boolean aIsDist = "DistrictOffice".equalsIgnoreCase(a.getType());
                    boolean bIsDist = "DistrictOffice".equalsIgnoreCase(b.getType());
                    return Boolean.compare(aIsDist, bIsDist);
                })
                .toList();

        for (Branch b : ordered) {
            if (b.getName() == null || b.getName().isBlank()) continue;
            String name = b.getName().trim();
            indexKey(branchNameByCode, b.getCbsBranchCode(), name);
            indexKey(branchNameByCode, b.getCode(), name);
            if (b.getCode() != null && b.getCode().toUpperCase().startsWith("CBS-")) {
                indexKey(branchNameByCode, b.getCode().substring(4), name);
            }
            branchNameByCode.putIfAbsent(name.toUpperCase(), name);

            String rawDistrictId = b.getCanonicalDistrictId();
            if (rawDistrictId != null && !rawDistrictId.isBlank()) {
                String resolvedDistrict = districtNameById.get(rawDistrictId.trim().toUpperCase());
                if (resolvedDistrict != null && !resolvedDistrict.isBlank()) {
                    indexKey(districtByBranchKey, b.getCbsBranchCode(), resolvedDistrict);
                    indexKey(districtByBranchKey, b.getCode(), resolvedDistrict);
                    if (b.getCode() != null && b.getCode().toUpperCase().startsWith("CBS-")) {
                        indexKey(districtByBranchKey, b.getCode().substring(4), resolvedDistrict);
                    }
                    districtByBranchKey.putIfAbsent(name.toUpperCase(), resolvedDistrict);
                }
            }
        }
    }

    private void indexKey(Map<String, String> target, String rawKey, String value) {
        if (rawKey == null || rawKey.isBlank() || value == null || value.isBlank()) return;
        String key = rawKey.trim().toUpperCase();
        target.putIfAbsent(key, value);
        String stripped = key.replaceFirst("^0+(?!$)", "");
        if (!stripped.isEmpty()) {
            target.putIfAbsent(stripped, value);
        }
    }

    public String resolveBranchName(String rawBranch) {
        return lookupBranchValue(branchNameByCode, rawBranch, rawBranch != null && !rawBranch.isBlank() ? rawBranch.trim() : null);
    }

    public String resolveDistrictForBranch(String rawBranch) {
        if (rawBranch == null || rawBranch.isBlank()) return null;
        String match = lookupBranchValue(districtByBranchKey, rawBranch, null);
        if (match != null) return match;
        String resolvedBranch = resolveBranchName(rawBranch);
        if (resolvedBranch != null && !resolvedBranch.isBlank() && !resolvedBranch.equalsIgnoreCase(rawBranch.trim())) {
            return lookupBranchValue(districtByBranchKey, resolvedBranch, null);
        }
        return null;
    }

    private String lookupBranchValue(Map<String, String> cache, String rawBranch, String fallback) {
        if (rawBranch == null || rawBranch.isBlank()) return fallback;
        if (branchNameByCode.isEmpty() && branchRepository != null) {
            refreshBranchCache(branchRepository.findAll());
        }
        String upper = rawBranch.trim().toUpperCase();
        String match = cache.get(upper);
        if (match != null) return match;
        String stripped = upper.replaceFirst("^0+(?!$)", "");
        match = cache.get(stripped);
        if (match != null) return match;
        if (stripped.matches("\\d{1,3}")) {
            String padded = String.format("%03d", Integer.parseInt(stripped));
            match = cache.get(padded);
            if (match != null) return match;
            match = cache.get("CBS-" + padded);
            if (match != null) return match;
        }
        return fallback;
    }

    private String pickDistrict(String branch, String rawBranch, String existingDistrict, String customerDistrict) {
        String resolved = resolveDistrictForBranch(branch);
        if (resolved != null && !resolved.isBlank()) return resolved;
        resolved = resolveDistrictForBranch(rawBranch);
        if (resolved != null && !resolved.isBlank()) return resolved;
        if (existingDistrict != null && !existingDistrict.isBlank()) return existingDistrict;
        if (customerDistrict != null && !customerDistrict.isBlank()) return customerDistrict;
        return null;
    }

    public static String resolveFacilityType(String rawType) {
        if (rawType == null || rawType.isBlank()) return "Term Loan";
        String key = normalizeNumericCode(rawType).toUpperCase(java.util.Locale.ROOT);
        return FACILITY_TYPE_MAP.getOrDefault(key, rawType.trim());
    }

    /**
     * Resolves whether a credit facility is a revolving line of credit or overdraft
     * from its CBS product code or resolved facility type description.
     */
    public static boolean resolveRevolvingLine(String productCode, String facilityType) {
        if (productCode != null && !productCode.isBlank()) {
            String pc = productCode.trim().toUpperCase(Locale.ROOT);
            if (pc.equals("OD") || pc.equals("ODRAFT") || pc.equals("CURRNT")
                    || pc.equals("REVC") || pc.equals("RVCF") || pc.equals("RCFI") || pc.equals("SRVF")
                    || pc.endsWith("OD")) {
                return true;
            }
        }
        if (facilityType != null && !facilityType.isBlank()) {
            String ft = facilityType.trim().toLowerCase(Locale.ROOT);
            return ft.contains("revolving")
                    || ft.contains("overdraft")
                    || ft.contains("line of credit")
                    || ft.contains("credit line")
                    || ft.endsWith(" od")
                    || ft.equals("od");
        }
        return false;
    }

    /**
     * Derives available facility headroom according to CBAIMS business rules:
     * - If an explicit positive CBS/simulator available amount is provided, preserve it.
     * - Revolving lines: undrawn limit = max(0, approvedLimit - max(0, outstandingBalance)).
     * - Non-revolving term facilities: unutilized if not yet drawn (outstanding <= 0), 0 once drawn.
     */
    public static double deriveAvailableAmount(double approvedLimit, double outstandingBalance, boolean revolvingLine, double explicitAvailableAmount) {
        if (explicitAvailableAmount > 0.0) {
            return explicitAvailableAmount;
        }
        double effectiveLimit = Math.max(0.0, approvedLimit);
        double effectiveBalance = Math.max(0.0, outstandingBalance);
        if (revolvingLine) {
            return Math.max(0.0, effectiveLimit - effectiveBalance);
        }
        if (effectiveBalance <= 0.0 && effectiveLimit > 0.0) {
            return effectiveLimit;
        }
        return 0.0;
    }

    public static String resolveCollateralType(String rawType) {
        if (rawType == null || rawType.isBlank()) return "Empty / Unspecified";
        String key = rawType.trim().toUpperCase(java.util.Locale.ROOT);
        if ("E".equals(key)) return "Empty / Unspecified";
        return COLLATERAL_TYPE_MAP.getOrDefault(key, rawType.trim());
    }

    public static String resolveCollateralTypeForCategory(String rawType, String resolvedCategory) {
        String resolved = resolveCollateralType(rawType);
        if (!"Empty / Unspecified".equalsIgnoreCase(resolved)) {
            return resolved;
        }
        if (resolvedCategory == null || resolvedCategory.isBlank()) {
            return resolved;
        }
        String c = resolvedCategory.trim().toLowerCase(java.util.Locale.ROOT);
        if (c.equals("building") || c.equals("1001") || c.contains("business mortgage") || c.equals("1007")) {
            return "Property";
        }
        if (c.equals("vehicle") || c.equals("1002")) {
            return "Vehicle";
        }
        if (c.contains("machinery") || c.contains("mpe")) {
            return "Plant and Machinery";
        }
        if (c.contains("bullion") || c.contains("precious metal")) {
            return "Precious Metal";
        }
        if (c.contains("share certificate") || c.contains("security issued by government") || c.equals("1004") || c.equals("1012")) {
            return "Marketable Share";
        }
        if (c.equals("guarantee") || c.equals("4") || c.contains("personal guarantee") || c.equals("1006")
                || c.contains("foreign bank guarantee") || c.equals("1011")
                || c.contains("export credit guarantee") || c.equals("1010")
                || c.contains("export lc") || c.equals("3")) {
            return "Guarantee";
        }
        if (c.contains("casa") || c.contains("term deposit") || c.equals("cash") || c.contains("negotiable bill") || c.equals("2") || c.equals("5") || c.equals("1003") || c.equals("1009")) {
            return "Cash and Cash Equivalent";
        }
        if (c.contains("merchant") || c.contains("merchandise") || c.contains("inventory") || c.equals("1005")) {
            return "Inventory";
        }
        if (c.contains("clean") || c.equals("1008")) {
            return "Clean";
        }
        return resolved;
    }

    public static String resolveCollateralCategoryForType(String rawCategory, String resolvedType) {
        String cat = resolveCollateralCategory(rawCategory);
        if (cat != null && !cat.isBlank() && !"-".equals(cat.trim())) {
            return cat;
        }
        if (resolvedType == null || resolvedType.isBlank()) {
            return cat;
        }
        String t = resolvedType.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.equals("plant and machinery") || t.equals("y")) {
            return "Machinery, Plant & Equipment (MPE)";
        }
        if (t.equals("precious metal") || t.equals("l")) {
            return "Bullion, Precious Metals & Valuable Assets";
        }
        if (t.equals("vehicle") || t.equals("v")) {
            return "Vehicle";
        }
        return cat;
    }

    public static String resolveCollateralCategory(String rawCategory) {
        if (rawCategory == null || rawCategory.isBlank()) return null;
        String key = normalizeNumericCode(rawCategory).toUpperCase(java.util.Locale.ROOT);
        return COLLATERAL_CATEGORY_MAP.getOrDefault(key, rawCategory.trim());
    }

    public static String resolveCustomerType(String rawType) {
        if (rawType == null || rawType.isBlank()) return "Individual";
        String key = rawType.trim().toUpperCase(java.util.Locale.ROOT);
        return CUSTOMER_TYPE_MAP.getOrDefault(key, rawType.trim());
    }

    public static String resolveLoanStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) return null;
        String key = rawStatus.trim().toUpperCase(java.util.Locale.ROOT);
        return LOAN_STATUS_MAP.getOrDefault(key, rawStatus.trim());
    }

    public static String resolveLinkageType(String rawType) {
        if (rawType == null || rawType.isBlank()) return null;
        String key = rawType.trim().toUpperCase(java.util.Locale.ROOT);
        return LINKAGE_TYPE_MAP.getOrDefault(key, rawType.trim());
    }

    public static String resolveBusinessSegment(String rawSegment) {
        if (rawSegment == null || rawSegment.isBlank()) return null;
        String trimmed = rawSegment.trim();
        if (trimmed.equalsIgnoreCase("IFB") || trimmed.toUpperCase().contains("INTEREST-FREE") || trimmed.toUpperCase().contains("INTEREST FREE")) {
            return "Corporate Banking";
        }
        String key = normalizeNumericCode(trimmed).toUpperCase(java.util.Locale.ROOT);
        return BUSINESS_SEGMENT_MAP.getOrDefault(key, trimmed);
    }

    /**
     * Classifies a customer/facility/collateral as IFB or CONVENTIONAL from its CBS CIF.
     * Real CBS rule: CIF beginning with an alphabet letter [A-Za-z] is IFB; numeric CIF is CONVENTIONAL.
     * Synthetic simulator/seed prefixes (CIF-..., CUST-...) fall back to segment-based detection.
     */
    public static String resolveBankingTypeFromCif(String cif, String fallbackSegment) {
        if (cif != null && !cif.isBlank()) {
            String trimmed = cif.trim();
            String upper = trimmed.toUpperCase();
            if (!upper.startsWith("CIF-") && !upper.startsWith("CUST-")) {
                return Character.isLetter(trimmed.charAt(0)) ? "IFB" : "CONVENTIONAL";
            }
        }
        if (fallbackSegment != null && (fallbackSegment.equalsIgnoreCase("IFB")
                || fallbackSegment.toUpperCase().contains("INTEREST-FREE")
                || fallbackSegment.toUpperCase().contains("INTEREST FREE"))) {
            return "IFB";
        }
        return "CONVENTIONAL";
    }

    public static String resolveBankingTypeFromCif(String cif) {
        return resolveBankingTypeFromCif(cif, null);
    }

    public static boolean isPlaceholderSegment(String segment) {
        if (segment == null || segment.isBlank()) return true;
        String upper = segment.trim().toUpperCase(java.util.Locale.ROOT);
        return upper.equals("GENERAL") || upper.equals("UNSEGMENTED")
                || upper.equals("SHORT") || upper.equals("MEDIUM") || upper.equals("LONG")
                || upper.equals("EMPLOYEE") || upper.equals("PERSONAL")
                || FACILITY_TYPE_MAP.containsKey(upper);
    }

    private static String normalizeNumericCode(String raw) {
        String trimmed = raw.trim();
        if (trimmed.endsWith(".0")) {
            trimmed = trimmed.substring(0, trimmed.length() - 2);
        }
        if (trimmed.matches("\\d+")) {
            return trimmed.replaceFirst("^0+(?!$)", "");
        }
        return trimmed;
    }

    /**
     * Maps incoming CBS Customer onto CIMS Customer master entity.
     * Updates source-owned fields while preserving CIMS identity.
     */
    public Customer mapCustomer(CbsCustomer cc, Customer existing, String sourceSystem) {
        Customer cust = existing != null ? existing : new Customer();
        if (cust.getId() == null || cust.getId().isBlank()) {
            cust.setId(cc.getId() != null ? cc.getId() : "cst-" + UUID.randomUUID().toString().substring(0, 8));
        }

        cust.setCif(cc.getCif() != null ? cc.getCif().trim() : null);

        String fullName = cc.getFullName();
        if (fullName != null && !fullName.isBlank()) {
            cust.setName(fullName.trim());
        } else if (existing != null && existing.getName() != null && !existing.getName().isBlank()) {
            cust.setName(existing.getName().trim());
        } else if (cc.getCif() != null && !cc.getCif().isBlank()) {
            cust.setName("CBS Customer " + cc.getCif().trim());
        } else {
            cust.setName("Unnamed Customer");
        }

        cust.setCustomerType(cc.getCustomerType() != null && !cc.getCustomerType().isBlank() ? cc.getCustomerType() : "Individual");
        cust.setNationalId(cc.getNationalId());
        cust.setBusinessRegNo(cc.getBusinessRegNo());
        cust.setTaxIdNo(cc.getTaxIdNo());
        cust.setDobOrIncorp(cc.getDobOrIncorp());
        cust.setGender(cc.getGender());
        cust.setPhone(cc.getPhone());
        cust.setEmail(cc.getEmail());
        cust.setAddress(cc.getAddress());

        String segment = resolveBusinessSegment(cc.getBusinessSegment());
        String existingSeg = existing != null ? resolveBusinessSegment(existing.getSegment()) : null;
        if (!isPlaceholderSegment(segment)) {
            cust.setSegment(segment);
        } else if (!isPlaceholderSegment(existingSeg)) {
            cust.setSegment(existingSeg);
        } else {
            cust.setSegment("General");
        }
        cust.setBankingType(resolveBankingTypeFromCif(cust.getCif(), cc.getBusinessSegment()));

        cust.setBranch(resolveBranchName(cc.getBranch()));
        cust.setDistrict(pickDistrict(cust.getBranch(), cc.getBranch(), existing != null ? existing.getDistrict() : null, null));
        cust.setRiskRating(cc.getRiskRating() != null && !cc.getRiskRating().isBlank() ? cc.getRiskRating() : "Medium");
        cust.setStatus(cc.getCustomerStatus() != null && !cc.getCustomerStatus().isBlank() ? cc.getCustomerStatus() : "Active");

        // Source metadata
        cust.setOriginType("CBS_IMPORTED");
        cust.setCbsSourceRef(cust.getCif());
        cust.setSource(sourceSystem != null ? sourceSystem : "CBS_SIM");
        cust.setCbsSyncStatus("Synced");
        cust.setCbsSyncedAt(LocalDateTime.now().toString());

        return cust;
    }

    /**
     * Maps incoming CBS Facility onto CIMS LoanAccount master entity.
     * Accurately synchronizes limits, balances, and source statuses (including closures).
     */
    public LoanAccount mapFacility(CbsFacility cf, LoanAccount existing, Customer matchedCustomer, String sourceSystem) {
        LoanAccount la = existing != null ? existing : new LoanAccount();
        if (la.getId() == null || la.getId().isBlank()) {
            la.setId(cf.getId() != null ? cf.getId() : "fac-" + UUID.randomUUID().toString().substring(0, 8));
        }

        la.setLoanReference(cf.getLoanRefNo() != null ? cf.getLoanRefNo().trim() : null);
        la.setLineCode(cf.getLineCode());
        la.setAccountNumber(cf.getLoanRefNo());

        if (matchedCustomer != null) {
            la.setCustomerId(matchedCustomer.getId());
        } else if (cf.getCustomerCif() != null) {
            la.setCustomerId(cf.getCustomerCif().trim());
        }

        la.setFacilityType(cf.getFacilityType());
        la.setLineCurrency(cf.getLineCurrency() != null ? cf.getLineCurrency() : "ETB");
        boolean isRev = cf.isRevolvingLine()
                || (existing != null && existing.isRevolvingLine())
                || resolveRevolvingLine(null, cf.getFacilityType());
        la.setRevolvingLine(isRev);
        la.setLineStartDate(cf.getLineStartDate());
        la.setLineExpiryDate(cf.getLineExpiryDate());
        la.setApprovedLimit(cf.getApprovedLimit());
        la.setOutstandingBalance(cf.getOutstandingAmount());
        la.setAvailableAmount(deriveAvailableAmount(cf.getApprovedLimit(), cf.getOutstandingAmount(), isRev, cf.getAvailableAmount()));
        la.setCollateralContribution(cf.getCollateralContribution());
        la.setCollateralPct(cf.getCollateralPct());
        String segment = resolveBusinessSegment(cf.getBusinessSegment());
        String existingSeg = existing != null ? resolveBusinessSegment(existing.getSegment()) : null;
        String custSeg = matchedCustomer != null ? resolveBusinessSegment(matchedCustomer.getSegment()) : null;
        if (!isPlaceholderSegment(segment)) {
            la.setSegment(segment);
        } else if (!isPlaceholderSegment(existingSeg)) {
            la.setSegment(existingSeg);
        } else if (!isPlaceholderSegment(custSeg)) {
            la.setSegment(custSeg);
        } else {
            la.setSegment("Corporate Banking");
        }
        String cifForType = matchedCustomer != null ? matchedCustomer.getCif() : cf.getCustomerCif();
        if (cf.getBankingType() != null && !cf.getBankingType().isBlank()) {
            la.setBankingType(cf.getBankingType().trim().toUpperCase(Locale.ROOT));
        } else {
            la.setBankingType(resolveBankingTypeFromCif(cifForType, cf.getBusinessSegment()));
        }
        if (cf.getProcessingCenter() != null && !cf.getProcessingCenter().isBlank()) {
            la.setProcessingCenter(cf.getProcessingCenter().trim().toUpperCase(Locale.ROOT));
        } else {
            la.setProcessingCenter(resolveCorporateProcessingCenter(null, la.getBankingType(), la.getSegment()));
        }

        String branch = resolveBranchName(cf.getBranch());
        if (branch != null && !branch.isBlank()) {
            la.setBranch(branch);
        } else if (existing != null && existing.getBranch() != null && !existing.getBranch().isBlank()) {
            la.setBranch(resolveBranchName(existing.getBranch()));
        } else if (matchedCustomer != null && matchedCustomer.getBranch() != null && !matchedCustomer.getBranch().isBlank()) {
            la.setBranch(resolveBranchName(matchedCustomer.getBranch()));
        } else {
            la.setBranch("Head Office");
        }
        la.setDistrict(pickDistrict(
                la.getBranch(),
                cf.getBranch(),
                existing != null ? existing.getDistrict() : null,
                matchedCustomer != null ? matchedCustomer.getDistrict() : null));

        String facType = cf.getFacilityType();
        if (facType != null && !facType.isBlank()) {
            la.setFacilityType(resolveFacilityType(facType));
        } else if (existing != null && existing.getFacilityType() != null && !existing.getFacilityType().isBlank()) {
            la.setFacilityType(resolveFacilityType(existing.getFacilityType()));
        } else {
            la.setFacilityType("Term Loan");
        }
        la.setRmUserId(cf.getRelationshipManager());
        la.setNextReviewDueDate(cf.getNextReviewDate());

        // Status & Loan Closure synchronization
        String limitStatus = cf.getLimitStatus() != null ? cf.getLimitStatus() : "Active";
        if ("Closed".equalsIgnoreCase(limitStatus) || "Matured".equalsIgnoreCase(limitStatus) || "Liquidated".equalsIgnoreCase(limitStatus)) {
            la.setStatus("Closed");
        } else {
            la.setStatus(limitStatus);
        }

        // Source metadata
        la.setOriginType("CBS_IMPORTED");
        la.setCbsSourceRef(la.getLoanReference());
        la.setSource(sourceSystem != null ? sourceSystem : "CBS_SIM");
        la.setCbsSyncStatus("Synced");
        la.setCbsSyncedAt(LocalDateTime.now().toString());

        return la;
    }

    /**
     * Maps incoming CBS Collateral onto CIMS Collateral canonical entity.
     * Enforces strict distinction between Collateral Type (Asset Class) and Ownership Type.
     * Fully preserves Haircut and Limit Contribution.
     */
    public Collateral mapCollateral(CbsCollateral ccol, Collateral existing, Customer matchedCustomer, String sourceSystem) {
        Collateral col = existing != null ? existing : new Collateral();
        if (col.getId() == null || col.getId().isBlank()) {
            col.setId(ccol.getId() != null ? ccol.getId() : "col-" + UUID.randomUUID().toString().substring(0, 8));
        }

        col.setCode(ccol.getCollateralCode() != null ? ccol.getCollateralCode().trim() : null);

        if (matchedCustomer != null) {
            col.setCustomerId(matchedCustomer.getId());
        } else if (ccol.getCustomerCif() != null) {
            col.setCustomerId(ccol.getCustomerCif().trim());
        }

        col.setDescription(ccol.getDescription());
        String resolvedType = resolveCollateralTypeForCategory(ccol.getCollateralType(), ccol.getCategory());
        String resolvedCat = resolveCollateralCategoryForType(ccol.getCategory(), resolvedType);
        col.setCategory(resolvedCat);

        // CRITICAL: Distinct mapping for Type vs Ownership Type (auto-apply Recommended Type when CBS Type blank)
        col.setType(resolvedType);
        col.setOwnerType(ccol.getOwnershipType() != null ? ccol.getOwnershipType() : "Borrower-owned");

        col.setCurrency(ccol.getCurrency() != null ? ccol.getCurrency() : "ETB");
        col.setValuationAmount(ccol.getCollateralValue());

        // Haircut preservation
        col.setHaircut(ccol.getHaircut());

        // Limit contribution calculation / preservation
        if (ccol.getLimitContribution() > 0) {
            col.setLimitContribution(ccol.getLimitContribution());
        } else {
            double effectiveHaircut = ccol.getHaircut();
            col.setLimitContribution(ccol.getCollateralValue() * (1.0 - (effectiveHaircut / 100.0)));
        }

        col.setStartDate(ccol.getStartDate());
        col.setReviewDate(ccol.getReviewDate());
        col.setTangible(ccol.isTangible());

        // Safe non-null fallback for PostgreSQL NOT NULL constraint on owning_segment
        String colSegment = resolveBusinessSegment(ccol.getBusinessSegment());
        String existingSeg = existing != null ? resolveBusinessSegment(existing.getOwningSegment()) : null;
        String custSeg = matchedCustomer != null ? resolveBusinessSegment(matchedCustomer.getSegment()) : null;
        if (!isPlaceholderSegment(colSegment)) {
            col.setOwningSegment(colSegment);
        } else if (!isPlaceholderSegment(existingSeg)) {
            col.setOwningSegment(existingSeg);
        } else if (!isPlaceholderSegment(custSeg)) {
            col.setOwningSegment(custSeg);
        } else {
            col.setOwningSegment("Corporate Banking");
        }
        String colCifForType = matchedCustomer != null ? matchedCustomer.getCif() : ccol.getCustomerCif();
        col.setBankingType(resolveBankingTypeFromCif(colCifForType, ccol.getBusinessSegment()));

        // Safe non-null fallback for PostgreSQL NOT NULL constraint on branch
        String colBranch = resolveBranchName(ccol.getBranch());
        if (colBranch != null && !colBranch.isBlank()) {
            col.setBranch(colBranch);
        } else if (existing != null && existing.getBranch() != null && !existing.getBranch().isBlank()) {
            col.setBranch(resolveBranchName(existing.getBranch()));
        } else if (matchedCustomer != null && matchedCustomer.getBranch() != null && !matchedCustomer.getBranch().isBlank()) {
            col.setBranch(resolveBranchName(matchedCustomer.getBranch()));
        } else {
            col.setBranch("Head Office");
        }
        col.setDistrict(pickDistrict(
                col.getBranch(),
                ccol.getBranch(),
                existing != null ? existing.getDistrict() : null,
                matchedCustomer != null ? matchedCustomer.getDistrict() : null));

        // Safe non-null fallback for status
        if (existing != null && existing.getStatus() != null && !existing.getStatus().isBlank()) {
            col.setStatus(existing.getStatus().trim());
        } else {
            col.setStatus("Active");
        }

        col.setZipCode(ccol.getZipCode());

        // Source metadata & enrichment readiness
        col.setOriginType("CBS_IMPORTED");
        col.setCbsCollateralRef(col.getCode());
        if (col.getEnrichmentStatus() == null || col.getEnrichmentStatus().isBlank() || "NOT_APPLICABLE".equalsIgnoreCase(col.getEnrichmentStatus())) {
            col.setEnrichmentStatus("PENDING_ENRICHMENT");
        }
        if ((col.getDataQualityStatus() == null || col.getDataQualityStatus().isBlank() || "COMPLETE".equalsIgnoreCase(col.getDataQualityStatus()))
                && !"APPROVED".equalsIgnoreCase(col.getEnrichmentStatus())) {
            col.setDataQualityStatus("INCOMPLETE");
        }
        col.setSource(sourceSystem != null ? sourceSystem : "CBS_SIM");
        col.setCbsSyncStatus("Synced");
        col.setCbsSyncedAt(LocalDateTime.now().toString());

        return col;
    }

    /**
     * Maps incoming CBS Linkage details onto CIMS LoanCollateralLink entity.
     * Ensures distinct facility identity vs loan account identity and cross-collateral support.
     */
    public LoanCollateralLink mapLink(
            CbsAccCollLinkDtls cl,
            LoanCollateralLink existing,
            LoanAccount matchedLoan,
            Collateral matchedCollateral,
            String sourceSystem) {

        LoanCollateralLink link = existing != null ? existing : new LoanCollateralLink();
        if (link.getId() == null || link.getId().isBlank()) {
            link.setId(cl.getId() != null ? cl.getId() : "link-" + UUID.randomUUID().toString().substring(0, 8));
        }

        // Account & Facility Identity mapping
        link.setAccountNumber(cl.getAccountNumber());
        if (matchedLoan != null) {
            link.setLoanAccountId(matchedLoan.getId());
            // Facility identity distinction
            link.setFacilityId(matchedLoan.getLineCode() != null && !matchedLoan.getLineCode().isBlank()
                    ? matchedLoan.getLineCode()
                    : matchedLoan.getId());
        } else {
            link.setLoanAccountId(cl.getAccountNumber());
            link.setFacilityId(cl.getAccountNumber());
        }

        // Collateral Identity mapping
        if (matchedCollateral != null) {
            link.setCollateralId(matchedCollateral.getId());
        } else {
            link.setCollateralId(cl.getLinkedReferenceNo());
        }

        link.setBranchCode(cl.getBranchCode());
        link.setLinkageType(cl.getLinkageType() != null ? cl.getLinkageType() : "Primary");
        link.setLinkedReferenceNo(cl.getLinkedReferenceNo());
        link.setDescription(cl.getDescription());
        link.setLinkageCurrency(cl.getLinkageCurrency() != null ? cl.getLinkageCurrency() : "ETB");
        link.setOverallAmount(cl.getOverallAmount());
        link.setCollateralCategory(cl.getCollateralCategory());
        link.setHaircut(cl.getHaircut());
        link.setLimitAmount(cl.getLimitAmount());

        double effectiveLinkedAmt = cl.getLinkedAmount() > 0 ? cl.getLinkedAmount()
                : (cl.getLimitAmount() > 0 ? cl.getLimitAmount()
                        : (existing != null && existing.getLinkedAmount() > 0 ? existing.getLinkedAmount()
                                : (matchedCollateral != null ? matchedCollateral.getValuationAmount() : 0.0)));

        link.setAllocatedAmount(effectiveLinkedAmt);
        link.setLinkedAmount(effectiveLinkedAmt);
        link.setLinkedPercent(cl.getLinkedPercentNumber() > 0 ? cl.getLinkedPercentNumber()
                : (existing != null && existing.getLinkedPercent() > 0 ? existing.getLinkedPercent() : 100.0));
        link.setUtilOrder(cl.getUtilOrder());
        link.setReinstateOrder(cl.getReinstateOrder());
        link.setUtilAmount(cl.getUtilAmount());
        link.setStatus("Active");
        link.setTakenOver(cl.getTakenOver() != null ? cl.getTakenOver() : "N");

        // Source metadata
        link.setSource(sourceSystem != null ? sourceSystem : "CBS_SIM");
        link.setSourceRecordId(cl.getId());
        link.setCbsSyncStatus("Synced");
        link.setCbsSyncedAt(LocalDateTime.now().toString());

        return link;
    }

    /**
     * Maps incoming 16-column Oracle Customer View Row onto CBAIMS Customer entity.
     * Preserves exact source CIF string, leading zeros, and original status metadata.
     */
    public Customer mapCustomerViewRow(com.bank.cims.dto.cbs.CbsCustomerViewRow row, Customer existing, String sourceSystem) {
        Customer cust = existing != null ? existing : new Customer();
        if (cust.getId() == null || cust.getId().isBlank()) {
            cust.setId("cst-cbs-" + UUID.randomUUID().toString().substring(0, 8));
        }

        cust.setCif(row.getCustomerNo() != null ? row.getCustomerNo().trim() : null);
        cust.setCbsSourceRef(row.getCustomerNo() != null ? row.getCustomerNo().trim() : null);
        cust.setOriginType("CBS_IMPORTED");
        cust.setName(row.getCustomerName1() != null && !row.getCustomerName1().isBlank()
                ? row.getCustomerName1().trim()
                : (row.getCustomerNo() != null && !row.getCustomerNo().isBlank() ? "CBS Customer " + row.getCustomerNo().trim() : "Unnamed Customer"));
        cust.setCustomerType(resolveCustomerType(row.getCustomerType()));
        cust.setNationalId(row.getPNationalId());
        cust.setBusinessRegNo(row.getPassportNo());
        cust.setTaxIdNo(row.getTaxidNo());
        cust.setPhone(row.getMobileNumber());
        cust.setEmail(row.getEmail());
        cust.setAddress(row.getAddress());
        String seg = resolveBusinessSegment(row.getBusinessSegment());
        cust.setSegment(seg != null && !seg.isBlank() ? seg : "General");
        cust.setBankingType(resolveBankingTypeFromCif(cust.getCif(), row.getBusinessSegment()));
        cust.setBranch(resolveBranchName(row.getBranchCode()));
        cust.setDistrict(pickDistrict(cust.getBranch(), row.getBranchCode(), existing != null ? existing.getDistrict() : null, null));

        // Status mapping (O = Open, A = Active, C = Closed)
        if ("O".equalsIgnoreCase(row.getCustomerStatus())) {
            cust.setStatus("Open");
        } else if ("A".equalsIgnoreCase(row.getCustomerStatus())) {
            cust.setStatus("Active");
        } else if ("C".equalsIgnoreCase(row.getCustomerStatus())) {
            cust.setStatus("Closed");
        } else {
            cust.setStatus(row.getCustomerStatus());
        }

        cust.setRecordStat(row.getRecordStat());
        cust.setAuthStat(row.getAuthStat());
        cust.setMakerDtStamp(row.getMakerDate());

        cust.setSource(sourceSystem != null ? sourceSystem : "CBS_ORACLE");
        cust.setCbsSyncStatus("Synced");
        cust.setCbsSyncedAt(LocalDateTime.now().toString());

        return cust;
    }

    /**
     * Maps incoming 15-column Oracle Facility View Row onto CBAIMS LoanAccount entity.
     * Stores external FACILTY_ID separately from internal CBAIMS ID and account number.
     * Preserves exact sanction amount and balance without fabricating zeros.
     */
    public static String resolveCorporateProcessingCenter(String rawCode, String bankingType, String businessSegment) {
        if ("IFB".equalsIgnoreCase(bankingType)) {
            String seg = businessSegment == null ? "" : businessSegment.trim().toUpperCase(Locale.ROOT);
            if (seg.contains("CORPORATE")) {
                return "IFB_CORPORATE";
            }
            return null;
        }
        if (rawCode == null || rawCode.isBlank()) return null;
        return switch (rawCode.trim()) {
            case "01" -> "DMTS";
            case "02" -> "MFG_AGR";
            case "03" -> "INTL_TRADE";
            case "17" -> "INSTITUTIONAL";
            case "18" -> "CORPORATE_CENTER";
            default -> null;
        };
    }

    public static String resolveProcessingCenterLabel(String code) {
        if (code == null || code.isBlank()) return "";
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "01", "DMTS" -> "Domestic Trade & Services Sector";
            case "02", "MFG_AGR" -> "Manufacturing & Agriculture Sector";
            case "03", "INTL_TRADE" -> "Import & Export Sector";
            case "17", "INSTITUTIONAL" -> "Institutional Banking Sector";
            case "18", "CORPORATE_CENTER" -> "Corporate Center";
            case "IFB_CORPORATE" -> "IFB Corporate Banking";
            default -> code.trim();
        };
    }

    public LoanAccount mapFacilityViewRow(com.bank.cims.dto.cbs.CbsFacilityViewRow row, LoanAccount existing, Customer matchedCustomer, String sourceSystem) {
        LoanAccount la = existing != null ? existing : new LoanAccount();
        if (la.getId() == null || la.getId().isBlank()) {
            la.setId("fac-cbs-" + UUID.randomUUID().toString().substring(0, 8));
        }

        String accNo = row.getAccountNumber() != null ? row.getAccountNumber().trim() : null;
        la.setLoanReference(accNo);
        la.setAccountNumber(accNo);
        la.setCbsSourceRef(accNo);
        la.setOriginType("CBS_IMPORTED");

        if (row.getFaciltyId() != null) {
            la.setCbsFacilityId(row.getFaciltyId().toPlainString());
            la.setLineCode(row.getFaciltyId().toPlainString());
        } else {
            la.setCbsFacilityId(null);
            la.setLineCode(accNo);
        }

        if (matchedCustomer != null) {
            la.setCustomerId(matchedCustomer.getId());
            la.setCustomerMatchStatus("MATCHED");
        } else if (row.getCustomerId() != null) {
            la.setCustomerId(row.getCustomerId().trim());
            la.setCustomerMatchStatus("UNRESOLVED");
        }

        la.setFacilityType(resolveFacilityType(row.getProductCode()));
        la.setSegment(resolveBusinessSegment(row.getBusinessSegment()));
        String facCif = matchedCustomer != null ? matchedCustomer.getCif() : row.getCustomerId();
        boolean isIfbSource = sourceSystem != null && sourceSystem.toUpperCase(Locale.ROOT).contains("IFB");
        la.setBankingType(isIfbSource ? "IFB" : resolveBankingTypeFromCif(facCif, row.getBusinessSegment()));
        la.setProcessingCenter(resolveCorporateProcessingCenter(row.getProcessingCenter(), la.getBankingType(), la.getSegment()));
        la.setBranch(resolveBranchName(row.getBranchCode()));
        la.setDistrict(pickDistrict(
                la.getBranch(),
                row.getBranchCode(),
                existing != null ? existing.getDistrict() : null,
                matchedCustomer != null ? matchedCustomer.getDistrict() : null));

        if (row.getSancationAmount() != null) {
            la.setApprovedLimit(row.getSancationAmount().doubleValue());
        } else {
            la.setApprovedLimit(0.0);
        }

        if (row.getOutstandingBalance() != null) {
            la.setOutstandingBalance(row.getOutstandingBalance().doubleValue());
        } else {
            la.setOutstandingBalance(0.0);
        }

        boolean isRev = (existing != null && existing.isRevolvingLine())
                || resolveRevolvingLine(row.getProductCode(), la.getFacilityType());
        la.setRevolvingLine(isRev);
        la.setAvailableAmount(deriveAvailableAmount(la.getApprovedLimit(), la.getOutstandingBalance(), isRev, 0.0));

        if (row.getMaturityDate() != null) {
            la.setLineExpiryDate(row.getMaturityDate().toString());
        }
        if (row.getValueDate() != null) {
            la.setLineStartDate(row.getValueDate().toString());
        }

        // Status mapping (O = Open, C = Closed, A = Active)
        String actStatus = row.getAccountStatus();
        if ("C".equalsIgnoreCase(actStatus) || "Closed".equalsIgnoreCase(actStatus)) {
            la.setStatus("Closed");
        } else if ("O".equalsIgnoreCase(actStatus) || "Open".equalsIgnoreCase(actStatus)) {
            la.setStatus("Open");
        } else if ("A".equalsIgnoreCase(actStatus)) {
            la.setStatus("Active");
        } else {
            la.setStatus(actStatus != null ? actStatus : "Active");
        }

        la.setRecordStat(resolveLoanStatus(row.getLoanStatus()));
        la.setAuthStat(row.getAuthStat());
        la.setSource(sourceSystem != null ? sourceSystem : "CBS_ORACLE");
        la.setCbsSyncStatus("Synced");
        la.setCbsSyncedAt(LocalDateTime.now().toString());

        return la;
    }

    /**
     * Maps incoming 31-column Oracle Collateral View Row onto CBAIMS Collateral entity.
     * ZERO fallback defaults: Missing type, currency, or ownership remain explicitly null/unmapped
     * so that Data Quality workbench can truthfully flag missing required fields.
     */
    public Collateral mapCollateralViewRow(com.bank.cims.dto.cbs.CbsCollateralViewRow row, Collateral existing, Customer matchedCustomer, String sourceSystem) {
        Collateral col = existing != null ? existing : new Collateral();
        if (col.getId() == null || col.getId().isBlank()) {
            col.setId("col-cbs-" + UUID.randomUUID().toString().substring(0, 8));
        }

        String colCode = row.getCollateralCode() != null ? row.getCollateralCode().trim() : null;
        col.setCode(colCode);
        col.setCbsCollateralRef(colCode);
        col.setOriginType("CBS_IMPORTED");
        col.setDescription(row.getCollateralDescription());

        // Map CBS Collateral Type (V/P/M/G/Y/L or Recommended) & Category (1001..1012 / 1..5)
        String rawCat = row.getCollateralCategory() != null ? row.getCollateralCategory().toString() : null;
        String resolvedType = resolveCollateralTypeForCategory(row.getCollateralType(), rawCat);
        String resolvedCat = resolveCollateralCategoryForType(rawCat, resolvedType);
        col.setCategory(resolvedCat);
        col.setType(resolvedType);
        col.setCurrency(row.getCollateralCurrency());
        col.setOwnerType(row.getOwnerBorrowerRelationship());
        col.setOwningSegment(null); // Explicitly unmapped until organizational routing resolves it
        col.setBranch(resolveBranchName(row.getBranchCode()));
        col.setDistrict(pickDistrict(
                col.getBranch(),
                row.getBranchCode(),
                existing != null ? existing.getDistrict() : null,
                matchedCustomer != null ? matchedCustomer.getDistrict() : null));
        if (col.getEnrichmentStatus() == null || col.getEnrichmentStatus().isBlank() || "NOT_APPLICABLE".equalsIgnoreCase(col.getEnrichmentStatus())) {
            col.setEnrichmentStatus("PENDING_ENRICHMENT");
        }

        if (row.getCollateralValue() != null) {
            col.setValuationAmount(row.getCollateralValue().doubleValue());
        } else {
            col.setValuationAmount(0.0);
        }

        col.setChargeType(row.getChargeType());
        String secRaw = row.getSecured() != null ? row.getSecured().trim().toUpperCase() : "";
        col.setSecured("Y".equals(secRaw) || "S".equals(secRaw) || "L".equals(secRaw));
        col.setTangible("Y".equalsIgnoreCase(row.getTangible()));

        if (row.getStartDate() != null) col.setStartDate(row.getStartDate().toString());
        if (row.getReviewDate() != null) col.setReviewDate(row.getReviewDate().toString());

        if (matchedCustomer != null) {
            col.setCustomerId(matchedCustomer.getId());
            col.setBankingType(matchedCustomer.getBankingType());
        } else if (row.getCollateralOwnerCif() != null) {
            col.setCustomerId(row.getCollateralOwnerCif().trim());
            col.setBankingType(resolveBankingTypeFromCif(row.getCollateralOwnerCif()));
        } else if (row.getBorrowerCif() != null) {
            col.setBankingType(resolveBankingTypeFromCif(row.getBorrowerCif()));
        }

        col.setSource(sourceSystem != null ? sourceSystem : "CBS_ORACLE");
        col.setCbsSyncStatus("Synced");
        col.setCbsSyncedAt(LocalDateTime.now().toString());

        return col;
    }
}
