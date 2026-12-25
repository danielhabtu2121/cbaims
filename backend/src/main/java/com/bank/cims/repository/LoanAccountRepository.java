package com.bank.cims.repository;

import com.bank.cims.model.LoanAccount;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface LoanAccountRepository extends JpaRepository<LoanAccount, String> {
    List<LoanAccount> findByCustomerId(String customerId);
    List<LoanAccount> findByCustomerIdIn(Collection<String> customerIds);

    @Query("SELECT l FROM LoanAccount l WHERE l.customerId IS NOT NULL AND UPPER(TRIM(l.customerId)) IN :custKeys")
    List<LoanAccount> findByCustomerKeysUpper(@Param("custKeys") Collection<String> custKeys);
    List<LoanAccount> findByBranch(String branch);
    List<LoanAccount> findByBranchIn(Collection<String> branches);
    List<LoanAccount> findBySegment(String segment);
    List<LoanAccount> findBySegmentIn(Collection<String> segments);
    List<LoanAccount> findByRmUserId(String rmUserId);
    Optional<LoanAccount> findByLoanReference(String loanReference);
    Optional<LoanAccount> findFirstByLoanReferenceIgnoreCase(String loanReference);
    Optional<LoanAccount> findFirstByLineCodeIgnoreCase(String lineCode);

    @Query("SELECT l FROM LoanAccount l WHERE LOWER(l.id) = LOWER(:query) " +
           "OR LOWER(l.loanReference) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (l.lineCode IS NOT NULL AND LOWER(l.lineCode) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (l.accountNumber IS NOT NULL AND LOWER(l.accountNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (l.customerId IS NOT NULL AND LOWER(l.customerId) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR EXISTS (SELECT 1 FROM Customer cu WHERE (cu.id = l.customerId OR cu.cif = l.customerId) AND LOWER(cu.name) LIKE LOWER(CONCAT('%', :query, '%')))")
    List<LoanAccount> searchLoanAccounts(@Param("query") String query, Pageable pageable);

    @Query("SELECT l FROM LoanAccount l ORDER BY l.outstandingBalance DESC")
    List<LoanAccount> findTopByOutstandingBalance(Pageable pageable);

    default org.springframework.data.domain.Page<LoanAccount> findPaged(
            String query,
            String segment,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, null, applyBranchFilter, branches, pageable);
    }

    default org.springframework.data.domain.Page<LoanAccount> findPaged(
            String query,
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, bankingType, applyBranchFilter, branches, null, pageable);
    }

    default org.springframework.data.domain.Page<LoanAccount> findPaged(
            String query,
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            String processingCenter,
            Pageable pageable) {
        if (applyBranchFilter && (branches == null || branches.isEmpty())) {
            return org.springframework.data.domain.Page.empty(pageable);
        }
        String q = query != null ? query.trim() : "";
        String seg = segment != null ? segment.trim() : "";
        String bt = bankingType != null ? bankingType.trim() : "";
        String pc = processingCenter != null ? processingCenter.trim() : "";
        Collection<String> safeBranches = (branches != null && !branches.isEmpty()) ? branches : java.util.List.of("_NONE_");
        if (q.isEmpty()) {
            return findPagedNoSearch(seg, bt, applyBranchFilter, safeBranches, pc, pageable);
        }
        return findPagedWithSearch(q, seg, bt, applyBranchFilter, safeBranches, pc, pageable);
    }

    default org.springframework.data.domain.Slice<LoanAccount> findScopedSlice(
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findScopedSlice(segment, bankingType, applyBranchFilter, branches, null, pageable);
    }

    default org.springframework.data.domain.Slice<LoanAccount> findScopedSlice(
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            String processingCenter,
            Pageable pageable) {
        if (applyBranchFilter && (branches == null || branches.isEmpty())) {
            return new org.springframework.data.domain.SliceImpl<>(java.util.List.of(), pageable, false);
        }
        String seg = segment != null ? segment.trim() : "";
        String bt = bankingType != null ? bankingType.trim() : "";
        String pc = processingCenter != null ? processingCenter.trim() : "";
        Collection<String> safeBranches = (branches != null && !branches.isEmpty()) ? branches : java.util.List.of("_NONE_");
        return findScopedSliceRaw(seg, bt, applyBranchFilter, safeBranches, pc, pageable);
    }

    @Query("SELECT l FROM LoanAccount l WHERE (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter)))")
    org.springframework.data.domain.Page<LoanAccount> findPagedNoSearch(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT l FROM LoanAccount l WHERE (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter)))")
    org.springframework.data.domain.Slice<LoanAccount> findScopedSliceRaw(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT l FROM LoanAccount l WHERE (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "AND (LOWER(l.id) = LOWER(:query) OR LOWER(l.loanReference) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (l.lineCode IS NOT NULL AND LOWER(l.lineCode) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (l.accountNumber IS NOT NULL AND LOWER(l.accountNumber) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (l.customerId IS NOT NULL AND LOWER(l.customerId) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR EXISTS (SELECT 1 FROM Customer cu WHERE (cu.id = l.customerId OR cu.cif = l.customerId) AND LOWER(cu.name) LIKE LOWER(CONCAT('%', :query, '%'))))")
    org.springframework.data.domain.Page<LoanAccount> findPagedWithSearch(
            @Param("query") String query,
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT UPPER(TRIM(l.customerId)), COUNT(l) FROM LoanAccount l WHERE l.customerId IS NOT NULL AND UPPER(TRIM(l.customerId)) IN :custKeys GROUP BY UPPER(TRIM(l.customerId))")
    List<Object[]> countByCustomerKeys(@Param("custKeys") Collection<String> custKeys);

    @Query("SELECT UPPER(TRIM(l.customerId)), COUNT(DISTINCT lnk.collateralId) FROM LoanAccount l JOIN LoanCollateralLink lnk ON lnk.loanAccountId = l.id WHERE l.customerId IS NOT NULL AND UPPER(TRIM(l.customerId)) IN :custKeys AND (lnk.status IS NULL OR UPPER(lnk.status) <> 'RELEASED') GROUP BY UPPER(TRIM(l.customerId))")
    List<Object[]> countLinkedCollateralsByCustomerKeys(@Param("custKeys") Collection<String> custKeys);
}
