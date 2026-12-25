package com.bank.cims.repository;

import com.bank.cims.model.Collateral;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface CollateralRepository extends JpaRepository<Collateral, String> {
    List<Collateral> findByCustomerId(String customerId);
    List<Collateral> findByCustomerIdIn(Collection<String> customerIds);

    @Query("SELECT c FROM Collateral c WHERE c.customerId IS NOT NULL AND UPPER(TRIM(c.customerId)) IN :custKeys")
    List<Collateral> findByCustomerKeysUpper(@Param("custKeys") Collection<String> custKeys);
    List<Collateral> findByOwningSegment(String owningSegment);
    List<Collateral> findByOwningSegmentIn(Collection<String> owningSegments);
    List<Collateral> findByBranch(String branch);
    List<Collateral> findByBranchIn(Collection<String> branches);
    List<Collateral> findByBranchAndOwningSegment(String branch, String owningSegment);
    Optional<Collateral> findByCode(String code);
    Optional<Collateral> findFirstByCodeIgnoreCase(String code);

    @Query("SELECT c FROM Collateral c WHERE LOWER(c.id) = LOWER(:query) " +
           "OR LOWER(c.code) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (c.description IS NOT NULL AND LOWER(c.description) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.titleDeedNumber IS NOT NULL AND LOWER(c.titleDeedNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.lhcNumber IS NOT NULL AND LOWER(c.lhcNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.vehiclePlateNumber IS NOT NULL AND LOWER(c.vehiclePlateNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.vehicleChassisNumber IS NOT NULL AND LOWER(c.vehicleChassisNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.customerId IS NOT NULL AND LOWER(c.customerId) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR EXISTS (SELECT 1 FROM Customer cu WHERE (cu.id = c.customerId OR cu.cif = c.customerId) AND LOWER(cu.name) LIKE LOWER(CONCAT('%', :query, '%')))")
    List<Collateral> searchCollaterals(@Param("query") String query, Pageable pageable);

    @Query("SELECT c FROM Collateral c ORDER BY c.valuationAmount DESC")
    List<Collateral> findTopByMarketValue(Pageable pageable);

    @Query("SELECT c FROM Collateral c WHERE " +
           "UPPER(COALESCE(c.authStat, '')) = 'A' AND UPPER(COALESCE(c.status, '')) IN ('ACTIVE', 'APPROVED', 'VERIFIED', 'REGISTERED', 'PARTIALLY ALLOCATED') AND " +
           "(:query IS NULL OR :query = '' OR LOWER(c.id) = LOWER(:query) OR LOWER(c.code) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (c.category IS NOT NULL AND LOWER(c.category) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.type IS NOT NULL AND LOWER(c.type) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.branch IS NOT NULL AND LOWER(c.branch) LIKE LOWER(CONCAT('%', :query, '%'))))")
    List<Collateral> searchActiveCollateralsForCrossBranchDiscovery(@Param("query") String query, Pageable pageable);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Collateral c WHERE c.id = :id")
    Optional<Collateral> findByIdForUpdate(@Param("id") String id);

    org.springframework.data.domain.Page<Collateral> findByOriginType(String originType, Pageable pageable);
    long countByOriginType(String originType);
    Optional<Collateral> findByCbsCollateralRef(String cbsCollateralRef);
    long countByOriginTypeAndDataQualityStatus(String originType, String dataQualityStatus);
    long countByOriginTypeAndEnrichmentStatus(String originType, String enrichmentStatus);
    List<Collateral> findByOriginType(String originType);
    List<Collateral> findByOriginTypeAndDataQualityStatus(String originType, String dataQualityStatus);

    default org.springframework.data.domain.Page<Collateral> findPaged(
            String query,
            String segment,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, null, origin, applyBranchFilter, branches, false, false, pageable);
    }

    default org.springframework.data.domain.Page<Collateral> findPaged(
            String query,
            String segment,
            String bankingType,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, bankingType, origin, applyBranchFilter, branches, false, false, pageable);
    }

    default org.springframework.data.domain.Page<Collateral> findPaged(
            String query,
            String segment,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            boolean approvedOnly,
            boolean excludeDrafts,
            Pageable pageable) {
        return findPaged(query, segment, null, origin, applyBranchFilter, branches, approvedOnly, excludeDrafts, pageable);
    }

    List<Collateral> findByStatusIgnoreCase(String status);

    default org.springframework.data.domain.Page<Collateral> findPaged(
            String query,
            String segment,
            String bankingType,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            boolean approvedOnly,
            boolean excludeDrafts,
            Pageable pageable) {
        return findPaged(query, segment, bankingType, origin, applyBranchFilter, branches, null, approvedOnly, excludeDrafts, pageable);
    }

    default org.springframework.data.domain.Page<Collateral> findPaged(
            String query,
            String segment,
            String bankingType,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            String processingCenter,
            boolean approvedOnly,
            boolean excludeDrafts,
            Pageable pageable) {
        if (applyBranchFilter && (branches == null || branches.isEmpty())) {
            return org.springframework.data.domain.Page.empty(pageable);
        }
        String q = query != null ? query.trim() : "";
        String seg = segment != null ? segment.trim() : "";
        String bt = bankingType != null ? bankingType.trim() : "";
        String orig = origin != null ? origin.trim() : "";
        String pc = processingCenter != null ? processingCenter.trim() : "";
        Collection<String> safeBranches = (branches != null && !branches.isEmpty()) ? branches : java.util.List.of("_NONE_");
        if (q.isEmpty()) {
            return findPagedNoSearch(seg, bt, orig, applyBranchFilter, safeBranches, pc, approvedOnly, excludeDrafts, pageable);
        }
        return findPagedWithSearch(q, seg, bt, orig, applyBranchFilter, safeBranches, pc, approvedOnly, excludeDrafts, pageable);
    }

    default org.springframework.data.domain.Slice<Collateral> findScopedSlice(
            String segment,
            String bankingType,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findScopedSlice(segment, bankingType, origin, applyBranchFilter, branches, null, pageable);
    }

    default org.springframework.data.domain.Slice<Collateral> findScopedSlice(
            String segment,
            String bankingType,
            String origin,
            boolean applyBranchFilter,
            Collection<String> branches,
            String processingCenter,
            Pageable pageable) {
        if (applyBranchFilter && (branches == null || branches.isEmpty())) {
            return new org.springframework.data.domain.SliceImpl<>(java.util.List.of(), pageable, false);
        }
        String seg = segment != null ? segment.trim() : "";
        String bt = bankingType != null ? bankingType.trim() : "";
        String orig = origin != null ? origin.trim() : "";
        String pc = processingCenter != null ? processingCenter.trim() : "";
        Collection<String> safeBranches = (branches != null && !branches.isEmpty()) ? branches : java.util.List.of("_NONE_");
        return findScopedSliceRaw(seg, bt, orig, applyBranchFilter, safeBranches, pc, pageable);
    }

    @Query("SELECT c FROM Collateral c WHERE (:origin = '' OR UPPER(c.originType) = UPPER(:origin)) " +
           "AND (:applyBranchFilter = false " +
           "  OR (c.branch IS NOT NULL AND TRIM(c.branch) <> '' AND UPPER(TRIM(c.branch)) IN :branches) " +
           "  OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND ( " +
           "    EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.id AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches) " +
           "    OR (c.code IS NOT NULL AND EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.code AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "    OR (c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "  ))) " +
           "AND ( " +
           "  (:processingCenter <> '' AND c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType))) " +
           "  OR EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.code IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.code " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk2 WHERE lnk2.collateralId = c.id AND (lnk2.status IS NULL OR UPPER(lnk2.status) <> 'RELEASED')) " +
           "    AND (c.code IS NULL OR NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk3 WHERE lnk3.collateralId = c.code AND (lnk3.status IS NULL OR UPPER(lnk3.status) <> 'RELEASED'))) " +
           "    AND ( " +
           "      (:segment = '' OR UPPER(c.owningSegment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:processingCenter = '' OR (c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter))) " +
           "      AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches) " +
           "        OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches))) " +
           "    ) " +
           "  ) " +
           ") " +
           "AND (:excludeDrafts = false OR LOWER(TRIM(COALESCE(c.status, ''))) <> 'draft') " +
           "AND (:approvedOnly = false OR (UPPER(TRIM(COALESCE(c.authStat, ''))) = 'A' " +
           "AND LOWER(TRIM(COALESCE(c.status, ''))) NOT IN ('draft', 'pending approval', 'pending exception approval', 'rejected', 'returned', 'cancelled')))")
    org.springframework.data.domain.Page<Collateral> findPagedNoSearch(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("origin") String origin,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            @Param("approvedOnly") boolean approvedOnly,
            @Param("excludeDrafts") boolean excludeDrafts,
            Pageable pageable);

    @Query("SELECT c FROM Collateral c WHERE (:origin = '' OR UPPER(c.originType) = UPPER(:origin)) " +
           "AND (:applyBranchFilter = false " +
           "  OR (c.branch IS NOT NULL AND TRIM(c.branch) <> '' AND UPPER(TRIM(c.branch)) IN :branches) " +
           "  OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND ( " +
           "    EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.id AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches) " +
           "    OR (c.code IS NOT NULL AND EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.code AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "    OR (c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "  ))) " +
           "AND ( " +
           "  (:processingCenter <> '' AND c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType))) " +
           "  OR EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.code IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.code " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk2 WHERE lnk2.collateralId = c.id AND (lnk2.status IS NULL OR UPPER(lnk2.status) <> 'RELEASED')) " +
           "    AND (c.code IS NULL OR NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk3 WHERE lnk3.collateralId = c.code AND (lnk3.status IS NULL OR UPPER(lnk3.status) <> 'RELEASED'))) " +
           "    AND ( " +
           "      (:segment = '' OR UPPER(c.owningSegment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:processingCenter = '' OR (c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter))) " +
           "      AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches) " +
           "        OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches))) " +
           "    ) " +
           "  ) " +
           ")")
    org.springframework.data.domain.Slice<Collateral> findScopedSliceRaw(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("origin") String origin,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT c FROM Collateral c WHERE (:origin = '' OR UPPER(c.originType) = UPPER(:origin)) " +
           "AND (:applyBranchFilter = false " +
           "  OR (c.branch IS NOT NULL AND TRIM(c.branch) <> '' AND UPPER(TRIM(c.branch)) IN :branches) " +
           "  OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND ( " +
           "    EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.id AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches) " +
           "    OR (c.code IS NOT NULL AND EXISTS (SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l WHERE lnk.loanAccountId = l.id AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') AND lnk.collateralId = c.code AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "    OR (c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "  ))) " +
           "AND ( " +
           "  (:processingCenter <> '' AND c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType))) " +
           "  OR EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.code IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanCollateralLink lnk, LoanAccount l " +
           "    WHERE lnk.loanAccountId = l.id " +
           "      AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') " +
           "      AND lnk.collateralId = c.code " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk2 WHERE lnk2.collateralId = c.id AND (lnk2.status IS NULL OR UPPER(lnk2.status) <> 'RELEASED')) " +
           "    AND (c.code IS NULL OR NOT EXISTS (SELECT 1 FROM LoanCollateralLink lnk3 WHERE lnk3.collateralId = c.code AND (lnk3.status IS NULL OR UPPER(lnk3.status) <> 'RELEASED'))) " +
           "    AND ( " +
           "      (:segment = '' OR UPPER(c.owningSegment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:processingCenter = '' OR (c.processingCenter IS NOT NULL AND UPPER(TRIM(c.processingCenter)) = UPPER(:processingCenter))) " +
           "      AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches) " +
           "        OR ((c.branch IS NULL OR TRIM(c.branch) = '') AND c.customerId IS NOT NULL AND EXISTS (SELECT 1 FROM LoanAccount l WHERE l.customerId = c.customerId AND l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches))) " +
           "    ) " +
           "  ) " +
           ") " +
           "AND (:excludeDrafts = false OR LOWER(TRIM(COALESCE(c.status, ''))) <> 'draft') " +
           "AND (:approvedOnly = false OR (UPPER(TRIM(COALESCE(c.authStat, ''))) = 'A' " +
           "AND LOWER(TRIM(COALESCE(c.status, ''))) NOT IN ('draft', 'pending approval', 'pending exception approval', 'rejected', 'returned', 'cancelled'))) " +
           "AND (LOWER(c.id) = LOWER(:query) OR LOWER(c.code) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (c.description IS NOT NULL AND LOWER(c.description) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.titleDeedNumber IS NOT NULL AND LOWER(c.titleDeedNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.lhcNumber IS NOT NULL AND LOWER(c.lhcNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.vehiclePlateNumber IS NOT NULL AND LOWER(c.vehiclePlateNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.vehicleChassisNumber IS NOT NULL AND LOWER(c.vehicleChassisNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.customerId IS NOT NULL AND LOWER(c.customerId) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR EXISTS (SELECT 1 FROM Customer cu WHERE (cu.id = c.customerId OR cu.cif = c.customerId) AND LOWER(cu.name) LIKE LOWER(CONCAT('%', :query, '%'))))")
    org.springframework.data.domain.Page<Collateral> findPagedWithSearch(
            @Param("query") String query,
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("origin") String origin,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            @Param("approvedOnly") boolean approvedOnly,
            @Param("excludeDrafts") boolean excludeDrafts,
            Pageable pageable);

    @Query("SELECT UPPER(TRIM(c.customerId)), COUNT(c) FROM Collateral c WHERE c.customerId IS NOT NULL AND UPPER(TRIM(c.customerId)) IN :custKeys GROUP BY UPPER(TRIM(c.customerId))")
    List<Object[]> countByCustomerKeys(@Param("custKeys") Collection<String> custKeys);

    @Query("SELECT c FROM Collateral c WHERE " +
           "(:code <> '' AND LOWER(c.code) = LOWER(:code)) OR " +
           "(:titleDeedNumber <> '' AND c.titleDeedNumber IS NOT NULL AND LOWER(c.titleDeedNumber) = LOWER(:titleDeedNumber)) OR " +
           "(:propertyCertNumber <> '' AND c.propertyCertNumber IS NOT NULL AND LOWER(c.propertyCertNumber) = LOWER(:propertyCertNumber)) OR " +
           "(:registrationNumber <> '' AND c.registrationNumber IS NOT NULL AND LOWER(c.registrationNumber) = LOWER(:registrationNumber)) OR " +
           "(:vehiclePlateNumber <> '' AND c.vehiclePlateNumber IS NOT NULL AND LOWER(c.vehiclePlateNumber) = LOWER(:vehiclePlateNumber)) OR " +
           "(:vehicleChassisNumber <> '' AND c.vehicleChassisNumber IS NOT NULL AND LOWER(c.vehicleChassisNumber) = LOWER(:vehicleChassisNumber))")
    List<Collateral> findPotentialDuplicates(
            @Param("code") String code,
            @Param("titleDeedNumber") String titleDeedNumber,
            @Param("propertyCertNumber") String propertyCertNumber,
            @Param("registrationNumber") String registrationNumber,
            @Param("vehiclePlateNumber") String vehiclePlateNumber,
            @Param("vehicleChassisNumber") String vehicleChassisNumber);

    default List<Collateral> findPotentialDuplicatesForCollateral(Collateral collateral) {
        if (collateral == null) return java.util.Collections.emptyList();
        String code = collateral.getCode() != null && !collateral.getCode().isBlank() ? collateral.getCode() : "";
        String title = collateral.getTitleDeedNumber() != null && !collateral.getTitleDeedNumber().isBlank() ? collateral.getTitleDeedNumber() : "";
        String propCert = collateral.getPropertyCertNumber() != null && !collateral.getPropertyCertNumber().isBlank() ? collateral.getPropertyCertNumber() : "";
        String reg = collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank() ? collateral.getRegistrationNumber() : "";
        String plate = collateral.getVehiclePlateNumber() != null && !collateral.getVehiclePlateNumber().isBlank() ? collateral.getVehiclePlateNumber() : "";
        String chassis = collateral.getVehicleChassisNumber() != null && !collateral.getVehicleChassisNumber().isBlank() ? collateral.getVehicleChassisNumber() : "";
        if (code.isEmpty() && title.isEmpty() && propCert.isEmpty() && reg.isEmpty() && plate.isEmpty() && chassis.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return findPotentialDuplicates(code, title, propCert, reg, plate, chassis);
    }
}
