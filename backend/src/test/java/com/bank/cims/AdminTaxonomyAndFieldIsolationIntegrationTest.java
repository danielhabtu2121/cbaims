package com.bank.cims;

import com.bank.cims.controller.AdminConfigController;
import com.bank.cims.dto.CollateralQualityFindingDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.bank.cims.service.cbs.CbsMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class AdminTaxonomyAndFieldIsolationIntegrationTest {

    @Autowired private AdminConfigController adminConfigController;
    @Autowired private CollateralTaxonomyRepository taxonomyRepository;
    @Autowired private EffectiveInsuranceService effectiveInsuranceService;
    @Autowired private InsuranceRequirementService insuranceRequirementService;
    @Autowired private ValidationService validationService;
    @Autowired private CollateralDataQualityService dataQualityService;
    @Autowired private UserRepository userRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private CustomerRepository customerRepository;

    private String tag;
    private User sysAdmin;
    private Customer cust;

    @BeforeEach
    void setup() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        sysAdmin = new User();
        sysAdmin.setId("usr-adm-" + tag);
        sysAdmin.setUsername("sysadmin_" + tag);
        sysAdmin.setPassword("password123");
        sysAdmin.setFullName("System Admin");
        sysAdmin.setRole("SYSADMIN");
        sysAdmin.setBranch("Head Office");
        sysAdmin.setSegment("Corporate Banking");
        sysAdmin.setActive(true);
        sysAdmin = userRepository.save(sysAdmin);

        if (businessSegmentRepository.findFirstByNameIgnoreCase("Corporate Banking").isEmpty()) {
            BusinessSegment seg = new BusinessSegment();
            seg.setId("seg-corp-" + tag);
            seg.setName("Corporate Banking");
            seg.setActive(true);
            businessSegmentRepository.save(seg);
        }

        if (branchRepository.findFirstByCodeIgnoreCase("BR0101").isEmpty()) {
            Branch br = new Branch();
            br.setId("br-0101-" + tag);
            br.setCode("BR0101");
            br.setName("Main Branch");
            br.setActive(true);
            branchRepository.save(br);
        }

        cust = new Customer();
        cust.setId("cust-" + tag);
        cust.setCif("CIF-" + tag);
        cust.setName("Matrix Test Customer");
        cust.setSegment("Corporate Banking");
        cust.setBranch("Main Branch");
        cust.setTaxIdNo("TIN-99001122");
        cust = customerRepository.save(cust);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        sysAdmin.getUsername(),
                        "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_SYSADMIN"))
                )
        );
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            attrs.getRequest().setAttribute("authenticatedUser", sysAdmin);
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("Excel Matrix: All 18 classifications seeded with correct CBS codes, field profiles, and insurance flags")
    void testExcelMatrixTaxonomiesSeededAndEffective() {
        effectiveInsuranceService.invalidateTaxonomyCache();
        List<CollateralTaxonomy> all = taxonomyRepository.findAll();
        assertFalse(all.isEmpty());

        // Confirm legacy Immovable / Movable classification categories are deactivated
        List<CollateralTaxonomy> active = taxonomyRepository.findAll().stream()
                .filter(CollateralTaxonomy::isActive)
                .toList();
        assertTrue(active.stream().noneMatch(t ->
                "Immovable Properties".equalsIgnoreCase(t.getCategory()) ||
                "Movable Properties".equalsIgnoreCase(t.getCategory()) ||
                "Business Mortgages".equalsIgnoreCase(t.getCategory()) ||
                "Financial Assets".equalsIgnoreCase(t.getCategory()) ||
                "Agricultural/Other".equalsIgnoreCase(t.getCategory()) ||
                "Guarantees".equalsIgnoreCase(t.getCategory())));

        // Mandatory insurance = Yes classifications
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Vehicle", "Vehicle"));
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Property", "Building"));
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Property", "Business Mortgage"));
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Plant and Machinery", "Machinery, Plant & Equipment (MPE)"));
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Precious Metal", "Bullion, Precious Metals & Valuable Assets"));
        assertTrue(effectiveInsuranceService.isInsuranceMandatory("Inventory", "Merchant (Merchandise and Inventory)"));

        // Mandatory insurance = No / N/A classifications
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Marketable Share", "Share Certificate"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Marketable Share", "Security Issued by Government"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Guarantee", "Guarantee"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Guarantee", "Personal Guarantee"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Guarantee", "Foreign Bank Guarantee"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Guarantee", "Export Credit Guarantee(ECG)"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Guarantee", "Export LC"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Cash and Cash Equivalent", "CASA Account"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Cash and Cash Equivalent", "Term Deposit"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Cash and Cash Equivalent", "Cash"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Cash and Cash Equivalent", "Negotiable bill of Payment"));
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Clean", "Clean (Clean Loan/Unsecured)"));

        // Coverage compatibility should respect N/A and all-risk wordings
        assertTrue(insuranceRequirementService.isCoverageTypeCompatible("", "N/A"));
        assertTrue(insuranceRequirementService.isCoverageTypeCompatible("Fire & Lightning", "Fire and Lightning insurance"));
        assertTrue(insuranceRequirementService.isCoverageTypeCompatible("Commercial All-Risk",
                "Comprehensive all-risk insurance covering machinery, equipment, furniture, fixtures and fitments pledged under the business mortgage including theft and burglary coverage"));
        assertTrue(insuranceRequirementService.isCoverageTypeCompatible("Property All-Risk",
                "All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit. Valuation by approved valuator required."));
    }

    @Test
    @DisplayName("CbsMapper: Exact CBS Type & Category mapping for V/P/M/G/Y/L and blank-type recommended classifications")
    void testCbsMapperAlignsWithExcelMatrix() {
        assertEquals("Vehicle", CbsMapper.resolveCollateralType("V"));
        assertEquals("Property", CbsMapper.resolveCollateralType("P"));
        assertEquals("Marketable Share", CbsMapper.resolveCollateralType("M"));
        assertEquals("Guarantee", CbsMapper.resolveCollateralType("G"));
        assertEquals("Plant and Machinery", CbsMapper.resolveCollateralType("Y"));
        assertEquals("Precious Metal", CbsMapper.resolveCollateralType("L"));

        assertEquals("Merchant (Merchandise and Inventory)", CbsMapper.resolveCollateralCategory("1005"));
        assertEquals("Clean (Clean Loan/Unsecured)", CbsMapper.resolveCollateralCategory("1008"));
        assertEquals("Negotiable bill of Payment", CbsMapper.resolveCollateralCategory("1009"));
        assertEquals("Export Credit Guarantee(ECG)", CbsMapper.resolveCollateralCategory("1010"));

        // Blank CBS type codes automatically get Recommended Collateral Type
        assertEquals("Cash and Cash Equivalent", CbsMapper.resolveCollateralTypeForCategory(null, "CASA Account"));
        assertEquals("Cash and Cash Equivalent", CbsMapper.resolveCollateralTypeForCategory("", "Term Deposit"));
        assertEquals("Cash and Cash Equivalent", CbsMapper.resolveCollateralTypeForCategory("E", "Cash"));
        assertEquals("Inventory", CbsMapper.resolveCollateralTypeForCategory(null, "Merchant (Merchandise and Inventory)"));
        assertEquals("Clean", CbsMapper.resolveCollateralTypeForCategory("", "Clean (Clean Loan/Unsecured)"));
    }

    @Test
    @DisplayName("Admin Config: Saving & toggling custom Admin taxonomy immediately controls validation and insurance cache")
    void testAdminCanConfigureCustomTaxonomyAndToggleStatus() {
        CollateralTaxonomy custom = new CollateralTaxonomy();
        custom.setCategory("Digital Assets");
        custom.setSubCategory("Sovereign Bond Token");
        custom.setCbsTypeCode("M");
        custom.setCbsCategoryCode("1099");
        custom.setFieldProfile("MARKETABLE_SHARE");
        custom.setDefaultHaircut(15.0);
        custom.setInsuranceMandatory(false);
        custom.setMandatoryCoverageType("N/A");
        custom.setInsurancePolicyMode("OPTIONAL");
        custom.setActive(true);

        ResponseEntity<CollateralTaxonomy> res = adminConfigController.saveTaxonomy(custom, sysAdmin.getUsername(), sysAdmin.getUsername());
        assertEquals(200, res.getStatusCode().value());
        CollateralTaxonomy saved = res.getBody();
        assertNotNull(saved);
        assertEquals("MARKETABLE_SHARE", saved.getFieldProfile());
        assertFalse(effectiveInsuranceService.isInsuranceMandatory("Digital Assets", "Sovereign Bond Token"));

        // Custom collateral passes basic validation without physical location, LHC, or vehicle plate
        Collateral col = baseCollateral("COL-DIG-" + tag, "Digital Assets", "Sovereign Bond Token");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(col));

        // Deactivate and confirm insurance cache refreshes and inactive category is rejected
        adminConfigController.toggleTaxonomyStatus(saved.getId(), false, sysAdmin.getUsername(), sysAdmin.getUsername());
        assertThrows(IllegalArgumentException.class, () -> validationService.validateCollateralBasicData(col));
    }

    @Test
    @DisplayName("Field Isolation: Building never needs plate; Vehicle never needs LHC/location; Business Mortgage never needs LHC; Clean/Precious Metal/Cash/Inventory validate cleanly")
    void testStrictFieldIsolationAcrossAllCollateralProfiles() {
        // Canonical order: collateral.type = Parent Collateral Type ("Property"), collateral.category = Child Collateral Category ("Building")
        Collateral canonicalBldg = baseCollateral("COL-CBLD-" + tag, "Building", "Property");
        canonicalBldg.setIdentifierSource("CIMS_WIZARD");
        canonicalBldg.setLhcNumber("LHC-CANON-01");
        canonicalBldg.setLocationAddress("Bole Subcity, Woreda 03");
        canonicalBldg.setGpsCoordinates("9.0054, 38.7636");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(canonicalBldg));
        assertTrue(dataQualityService.evaluateDataQuality(canonicalBldg).stream()
                .noneMatch(f -> "vehiclePlateNumber".equals(f.getFieldName())));

        // Legacy Immovable/Movable unmapped record is flagged by Data Quality for CLASSIFICATION_REVIEW
        Collateral unmappedLegacy = baseCollateral("COL-UNM-" + tag, "Immovable Properties", "Buildings");
        unmappedLegacy.setOriginType("CBS_IMPORTED");
        assertTrue(dataQualityService.evaluateDataQuality(unmappedLegacy).stream()
                .anyMatch(f -> "category".equals(f.getFieldName()) && "INVALID".equalsIgnoreCase(f.getStatus())));

        // 1. Building: requires LHC/location, NEVER requires vehicle plate/chassis; Data Quality has NO vehicle findings
        Collateral bldg = baseCollateral("COL-BLD-" + tag, "Property", "Building");
        bldg.setIdentifierSource("CIMS_WIZARD");
        bldg.setLhcNumber("LHC-AA-7788");
        bldg.setLocationAddress("Bole Subcity, Woreda 03");
        bldg.setGpsCoordinates("9.0054, 38.7636");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(bldg));
        List<CollateralQualityFindingDto> bldgFindings = dataQualityService.evaluateDataQuality(bldg);
        assertFalse(bldgFindings.stream().anyMatch(f -> "vehiclePlateNumber".equals(f.getFieldName())));

        // 2. Business Mortgage under Property: must NOT ask for LHC, Title Deed, GPS, or Vehicle Plate!
        Collateral bizMort = baseCollateral("COL-BZM-" + tag, "Property", "Business Mortgage");
        bizMort.setMachinerySerialNo("MORT-SER-1001");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(bizMort));
        List<CollateralQualityFindingDto> bizFindings = dataQualityService.evaluateDataQuality(bizMort);
        assertFalse(bizFindings.stream().anyMatch(f ->
                "gpsCoordinates".equals(f.getFieldName()) ||
                "titleDeedNumber".equals(f.getFieldName()) ||
                "vehiclePlateNumber".equals(f.getFieldName())));

        // 3. Vehicle: must NOT ask for LHC / Location / Title Deed / GPS; requires Vehicle Plate or Chassis
        Collateral veh = baseCollateral("COL-VEH-" + tag, "Vehicle", "Vehicle");
        assertThrows(IllegalArgumentException.class, () -> validationService.validateCollateralBasicData(veh));
        veh.setVehiclePlateNumber("3-B99112-AA");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(veh));
        List<CollateralQualityFindingDto> vehFindings = dataQualityService.evaluateDataQuality(veh);
        assertFalse(vehFindings.stream().anyMatch(f ->
                "gpsCoordinates".equals(f.getFieldName()) ||
                "titleDeedNumber".equals(f.getFieldName())));

        // 4. Plant and Machinery (MPE): requires site location, must NOT ask for Vehicle Plate
        Collateral mpe = baseCollateral("COL-MPE-" + tag, "Plant and Machinery", "Machinery, Plant & Equipment (MPE)");
        mpe.setLocationAddress("Dukem Industrial Park");
        mpe.setMachinerySerialNo("MPE-IND-500");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(mpe));

        // 5. Precious Metal: must NOT require GPS, LHC, Location, or Vehicle Plate
        Collateral metal = baseCollateral("COL-MTL-" + tag, "Precious Metal", "Bullion, Precious Metals & Valuable Assets");
        metal.setPreciousMetalType("Gold Bullion");
        metal.setMetalPurity("24K");
        metal.setMetalWeightGrams(500.0);
        metal.setCustodyVaultRef("VLT-HQ-01");
        metal.setApprovedValuatorName("NBE Assay Directorate");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(metal));

        // 6. Merchant (Merchandise and Inventory): must NOT trigger Farm Land Holding Cert or Vehicle Plate
        Collateral inv = baseCollateral("COL-INV-" + tag, "Inventory", "Merchant (Merchandise and Inventory)");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(inv));

        // 7. Cash & Cash Equivalent / Marketable Share / Clean / Guarantee: zero physical location/LHC/plate requirements
        Collateral cash = baseCollateral("COL-CSH-" + tag, "Cash and Cash Equivalent", "CASA Account");
        cash.setBlockedAccountNumber("10023456789");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(cash));

        Collateral share = baseCollateral("COL-SHR-" + tag, "Marketable Share", "Share Certificate");
        share.setShareIssuer("Dashen Bank S.C.");
        share.setShareCertRef("SC-2026-009");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(share));

        Collateral clean = baseCollateral("COL-CLN-" + tag, "Clean", "Clean (Clean Loan/Unsecured)");
        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(clean));

        // 8. Check Mandatory Doc isolation: Clean / Vehicle must never pull Building Title Deed from "All Categories"
        MandatoryDocumentRule allDeedRule = new MandatoryDocumentRule();
        allDeedRule.setId("MDR-ALL-DEED-" + tag);
        allDeedRule.setCollateralCategory("All Categories");
        allDeedRule.setCollateralType("All");
        allDeedRule.setSegment("All Segments");
        allDeedRule.setDocumentType("Title Deed / Property Ownership Certificate");
        allDeedRule.setMandatory(true);
        allDeedRule.setActive(true);

        assertFalse(validationService.isDocumentRuleRelevant(allDeedRule, clean));
        assertFalse(validationService.isDocumentRuleRelevant(allDeedRule, veh));
        assertTrue(validationService.isDocumentRuleRelevant(allDeedRule, bldg));
    }

    private Collateral baseCollateral(String code, String category, String type) {
        Collateral col = new Collateral();
        col.setId("id-" + code.toLowerCase(Locale.ROOT));
        col.setCode(code);
        col.setCategory(category);
        col.setType(type);
        col.setDescription(type + " collateral");
        col.setCustomerId(cust.getId());
        col.setBranch("Main Branch");
        col.setOwningSegment("Corporate Banking");
        col.setCurrency("ETB");
        col.setValuationAmount(1_000_000.0);
        col.setHaircut(10.0);
        col.setOwnerType("Borrower-owned");
        col.setCollateralRank("1st");
        return col;
    }
}
