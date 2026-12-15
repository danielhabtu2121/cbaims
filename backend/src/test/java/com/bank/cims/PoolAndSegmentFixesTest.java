package com.bank.cims;

import com.bank.cims.config.JwtTokenAuthenticationFilter;
import com.bank.cims.config.SecurityAuthenticationInterceptor;
import com.bank.cims.dto.cbs.CbsCollateralViewRow;
import com.bank.cims.dto.cbs.CbsCustomerViewRow;
import com.bank.cims.dto.cbs.CbsFacilityViewRow;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.CollateralDataQualityService;
import com.bank.cims.service.ExposureCalculationService;
import com.bank.cims.service.TokenService;
import com.bank.cims.service.ValidationService;
import com.bank.cims.service.cbs.CbsGateway;
import com.bank.cims.service.cbs.CbsMapper;
import com.bank.cims.service.cbs.CbsThreeViewImportService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class PoolAndSegmentFixesTest {

    @Mock private TokenService tokenService;
    @Mock private UserRepository userRepository;

    @Mock private BranchRepository branchRepository;
    @Mock private BusinessSegmentRepository businessSegmentRepository;
    @Mock private CollateralTaxonomyRepository collateralTaxonomyRepository;
    @Mock private CollateralRepository collateralRepository;
    @Mock private CollateralOwnerRepository collateralOwnerRepository;

    @Mock private CbsGateway cbsGateway;
    @Mock private CustomerRepository customerRepository;
    @Mock private LoanAccountRepository loanAccountRepository;
    @Mock private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Mock private DistrictHierarchyRepository districtHierarchyRepository;
    @Mock private CbsCodeMappingRepository codeMappingRepository;
    @Mock private CbsImportBatchRepository batchRepository;
    @Mock private CbsCustomerRawSnapshotRepository customerSnapshotRepository;
    @Mock private CbsFacilityRawSnapshotRepository facilitySnapshotRepository;
    @Mock private CbsCollateralRawSnapshotRepository collateralSnapshotRepository;
    @Mock private CbsCustomerProvenanceLogRepository customerProvenanceRepository;
    @Mock private CbsFacilityProvenanceLogRepository facilityProvenanceRepository;
    @Mock private CbsCollateralProvenanceLogRepository collateralProvenanceRepository;
    @Mock private CbsUnresolvedEntityRepository unresolvedEntityRepository;
    @Mock private CbsUnresolvedLinkageRepository unresolvedLinkageRepository;
    @Mock private CbsDuplicateCollisionRepository duplicateCollisionRepository;
    @Mock private CbsCollateralDuplicateReviewRepository collateralDuplicateReviewRepository;
    @Mock private CollateralDataQualityService dataQualityService;
    @Mock private ExposureCalculationService exposureCalculationService;

    @Test
    void testAuthFilterAndInterceptorAvoidDoubleSessionAndUserLookup() throws Exception {
        JwtTokenAuthenticationFilter filter = new JwtTokenAuthenticationFilter();
        ReflectionTestUtils.setField(filter, "tokenService", tokenService);
        ReflectionTestUtils.setField(filter, "userRepository", userRepository);

        SecurityAuthenticationInterceptor interceptor = new SecurityAuthenticationInterceptor();
        ReflectionTestUtils.setField(interceptor, "tokenService", tokenService);
        ReflectionTestUtils.setField(interceptor, "userRepository", userRepository);

        User activeUser = new User();
        activeUser.setId("usr-1");
        activeUser.setUsername("ro_user");
        activeUser.setRole("RO");
        activeUser.setActive(true);

        TokenService.TokenClaims claims = new TokenService.TokenClaims(
                "usr-1", "ro_user", "RO", "sess-1", System.currentTimeMillis(), System.currentTimeMillis() + 60000);

        when(tokenService.validateAndExtract("Bearer tok-123", true)).thenReturn(claims);
        when(userRepository.findById("usr-1")).thenReturn(Optional.of(activeUser));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/collaterals");
        request.addHeader("Authorization", "Bearer tok-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);
        verify(chain, times(1)).doFilter(request, response);

        boolean allowed = interceptor.preHandle(request, response, new Object());
        assertTrue(allowed);

        // Session validation & DB user lookup must execute once per request, never twice
        verify(tokenService, times(1)).validateAndExtract("Bearer tok-123", true);
        verify(userRepository, times(1)).findById("usr-1");
        interceptor.afterCompletion(request, response, new Object(), null);
    }

    @Test
    void testRetiredIfbSegmentNormalizedAndInactiveSegmentRejectedWithoutFullTableScan() {
        ValidationService validationService = new ValidationService();
        ReflectionTestUtils.setField(validationService, "branchRepository", branchRepository);
        ReflectionTestUtils.setField(validationService, "businessSegmentRepository", businessSegmentRepository);
        ReflectionTestUtils.setField(validationService, "collateralTaxonomyRepository", collateralTaxonomyRepository);
        ReflectionTestUtils.setField(validationService, "collateralRepository", collateralRepository);
        ReflectionTestUtils.setField(validationService, "collateralOwnerRepository", collateralOwnerRepository);

        Branch activeBranch = new Branch();
        activeBranch.setId("br-1");
        activeBranch.setCode("BR0101");
        activeBranch.setName("Bole Branch");
        activeBranch.setActive(true);
        when(branchRepository.findAll()).thenReturn(List.of(activeBranch));

        BusinessSegment corpActive = new BusinessSegment("SEG-1", "Corporate Banking", "Corporate", "Standard", true);
        when(businessSegmentRepository.findAll()).thenReturn(List.of(corpActive));

        CollateralTaxonomy tax = new CollateralTaxonomy("tax-veh", "Vehicle", "Motor Vehicle", true, "Motor Comprehensive");
        when(collateralTaxonomyRepository.findAll()).thenReturn(List.of(tax));
        when(collateralRepository.findPotentialDuplicatesForCollateral(any())).thenReturn(Collections.emptyList());

        Collateral retiredIfbCol = new Collateral();
        retiredIfbCol.setId("col-test-ifb");
        retiredIfbCol.setCode("COL-IFB-1");
        retiredIfbCol.setCategory("Vehicle");
        retiredIfbCol.setType("Motor Vehicle");
        retiredIfbCol.setVehiclePlateNumber("AA-2-99881");
        retiredIfbCol.setCurrency("ETB");
        retiredIfbCol.setBranch("Bole Branch");
        retiredIfbCol.setOwningSegment("IFB");
        retiredIfbCol.setValuationAmount(2_500_000.0);

        assertDoesNotThrow(() -> validationService.validateCollateralBasicData(retiredIfbCol));
        assertEquals("Corporate Banking", retiredIfbCol.getOwningSegment());
        assertEquals("IFB", retiredIfbCol.getBankingType());
        verify(collateralRepository, never()).findAll();
        verify(collateralRepository, times(1)).findPotentialDuplicatesForCollateral(retiredIfbCol);

        // When Corporate Banking is genuinely inactive, validation must reject it
        corpActive.setActive(false);
        IllegalArgumentException inactiveErr = assertThrows(IllegalArgumentException.class,
                () -> validationService.validateCollateralBasicData(retiredIfbCol));
        assertTrue(inactiveErr.getMessage().contains("inactive business segment"));
    }

    @Test
    void testCbsThreeViewImportExecutesOracleFetchOutsideTransaction() {
        CbsThreeViewImportService service = new CbsThreeViewImportService();
        CbsMapper mapper = new CbsMapper();
        ReflectionTestUtils.setField(service, "cbsGateway", cbsGateway);
        ReflectionTestUtils.setField(service, "cbsMapper", mapper);
        ReflectionTestUtils.setField(service, "customerRepository", customerRepository);
        ReflectionTestUtils.setField(service, "loanAccountRepository", loanAccountRepository);
        ReflectionTestUtils.setField(service, "collateralRepository", collateralRepository);
        ReflectionTestUtils.setField(service, "loanCollateralLinkRepository", loanCollateralLinkRepository);
        ReflectionTestUtils.setField(service, "collateralOwnerRepository", collateralOwnerRepository);
        ReflectionTestUtils.setField(service, "branchRepository", branchRepository);
        ReflectionTestUtils.setField(service, "businessSegmentRepository", businessSegmentRepository);
        ReflectionTestUtils.setField(service, "districtHierarchyRepository", districtHierarchyRepository);
        ReflectionTestUtils.setField(service, "userRepository", userRepository);
        ReflectionTestUtils.setField(service, "codeMappingRepository", codeMappingRepository);
        ReflectionTestUtils.setField(service, "batchRepository", batchRepository);
        ReflectionTestUtils.setField(service, "customerSnapshotRepository", customerSnapshotRepository);
        ReflectionTestUtils.setField(service, "facilitySnapshotRepository", facilitySnapshotRepository);
        ReflectionTestUtils.setField(service, "collateralSnapshotRepository", collateralSnapshotRepository);
        ReflectionTestUtils.setField(service, "customerProvenanceRepository", customerProvenanceRepository);
        ReflectionTestUtils.setField(service, "facilityProvenanceRepository", facilityProvenanceRepository);
        ReflectionTestUtils.setField(service, "collateralProvenanceRepository", collateralProvenanceRepository);
        ReflectionTestUtils.setField(service, "unresolvedEntityRepository", unresolvedEntityRepository);
        ReflectionTestUtils.setField(service, "unresolvedLinkageRepository", unresolvedLinkageRepository);
        ReflectionTestUtils.setField(service, "duplicateCollisionRepository", duplicateCollisionRepository);
        ReflectionTestUtils.setField(service, "collateralDuplicateReviewRepository", collateralDuplicateReviewRepository);
        ReflectionTestUtils.setField(service, "dataQualityService", dataQualityService);
        ReflectionTestUtils.setField(service, "exposureCalculationService", exposureCalculationService);

        AtomicBoolean txActive = new AtomicBoolean(false);
        AtomicInteger txCount = new AtomicInteger(0);
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                txActive.set(true);
                txCount.incrementAndGet();
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                txActive.set(false);
            }

            @Override
            public void rollback(TransactionStatus status) {
                txActive.set(false);
            }
        };
        ReflectionTestUtils.setField(service, "transactionManager", txManager);

        when(cbsGateway.getMode()).thenReturn("REAL");
        when(batchRepository.save(any(CbsImportBatch.class))).thenAnswer(i -> i.getArgument(0));
        when(customerRepository.saveAll(any())).thenAnswer(i -> i.getArgument(0));
        when(loanAccountRepository.saveAll(any())).thenAnswer(i -> i.getArgument(0));
        when(collateralRepository.saveAll(any())).thenAnswer(i -> i.getArgument(0));

        CbsFacilityViewRow facRow = new CbsFacilityViewRow();
        facRow.setFaciltyId(new BigDecimal("9001"));
        facRow.setAccountNumber("LN-9001");
        facRow.setCustomerId("CIF9001");
        facRow.setBranchCode("101");
        facRow.setBusinessSegment("Corporate Banking");
        facRow.setSancationAmount(BigDecimal.valueOf(500_000));
        facRow.setOutstandingBalance(BigDecimal.valueOf(500_000));
        facRow.setAccountStatus("A");
        facRow.setAuthStat("A");

        CbsCollateralViewRow colRow = new CbsCollateralViewRow();
        colRow.setCollateralCode("COL-9001");
        colRow.setCollateralType("B");
        colRow.setCollateralCategory(new BigDecimal("1"));
        colRow.setCollateralCurrency("ETB");
        colRow.setAccountNumber("LN-9001");
        colRow.setFacilityId(new BigDecimal("9001"));
        colRow.setCollateralOwnerCif("CIF9001");
        colRow.setBorrowerCif("CIF9001");
        colRow.setBranchCode("101");
        colRow.setCollateralValue(BigDecimal.valueOf(1_000_000));
        colRow.setAuthStat("A");
        colRow.setRecordStat("O");

        CbsCustomerViewRow custRow = new CbsCustomerViewRow();
        custRow.setCustomerNo("CIF9001");
        custRow.setCustomerName1("Test Corporate");
        custRow.setCustomerType("C");
        custRow.setAuthStat("A");
        custRow.setRecordStat("O");

        when(cbsGateway.fetchFacilityViewRows()).thenAnswer(inv -> {
            assertFalse(txActive.get(), "Facility Oracle view fetch must NOT hold a Postgres transaction");
            return List.of(facRow);
        });
        when(cbsGateway.fetchCollateralViewRows()).thenAnswer(inv -> {
            assertFalse(txActive.get(), "Collateral Oracle view fetch must NOT hold a Postgres transaction");
            return List.of(colRow);
        });
        when(cbsGateway.fetchCustomerViewRowsByCifs(any())).thenAnswer(inv -> {
            assertFalse(txActive.get(), "Customer Oracle view fetch must NOT hold a Postgres transaction");
            return List.of(custRow);
        });

        var res = service.executeThreeViewsImport("BATCH-TX-ISOLATION", "sysadmin", 50);
        assertEquals("COMPLETED", res.getStatus());
        assertEquals(2, txCount.get(), "Should use 2 separate short transactions (batch start + import persist)");
        assertFalse(txActive.get());
    }
}
