package com.bank.cims.repository;

import com.bank.cims.model.Customer;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, String> {
    Optional<Customer> findFirstByCifIgnoreCase(String cif);
    Optional<Customer> findByCifIgnoreCase(String cif);
    Optional<Customer> findFirstByNameIgnoreCase(String name);
    default Optional<Customer> findByCif(String cif) {
        return findFirstByCifIgnoreCase(cif);
    }

    Optional<Customer> findFirstByNationalIdIgnoreCase(String nationalId);
    Optional<Customer> findFirstByTaxIdNoIgnoreCase(String taxIdNo);
    Optional<Customer> findFirstByBusinessRegNoIgnoreCase(String businessRegNo);

    List<Customer> findByBranch(String branch);
    List<Customer> findByBranchIn(Collection<String> branches);
    List<Customer> findBySegment(String segment);
    List<Customer> findBySegmentIn(Collection<String> segments);

    @Query("SELECT c FROM Customer c WHERE LOWER(c.id) = LOWER(:query) " +
           "OR LOWER(c.name) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR LOWER(c.cif) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (c.taxIdNo IS NOT NULL AND LOWER(c.taxIdNo) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.phone IS NOT NULL AND LOWER(c.phone) LIKE LOWER(CONCAT('%', :query, '%')))")
    List<Customer> searchCustomers(@Param("query") String query, Pageable pageable);

    default org.springframework.data.domain.Page<Customer> findPaged(
            String query,
            String segment,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, null, applyBranchFilter, branches, pageable);
    }

    default org.springframework.data.domain.Page<Customer> findPaged(
            String query,
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findPaged(query, segment, bankingType, applyBranchFilter, branches, null, pageable);
    }

    default org.springframework.data.domain.Page<Customer> findPaged(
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

    default org.springframework.data.domain.Slice<Customer> findScopedSlice(
            String segment,
            String bankingType,
            boolean applyBranchFilter,
            Collection<String> branches,
            Pageable pageable) {
        return findScopedSlice(segment, bankingType, applyBranchFilter, branches, null, pageable);
    }

    default org.springframework.data.domain.Slice<Customer> findScopedSlice(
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

    @Query("SELECT c FROM Customer c WHERE ( " +
           "  EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.cif IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.cif " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    :processingCenter = '' " +
           "    AND NOT EXISTS (SELECT 1 FROM LoanAccount l2 WHERE l2.customerId = c.id) " +
           "    AND (c.cif IS NULL OR NOT EXISTS (SELECT 1 FROM LoanAccount l3 WHERE l3.customerId = c.cif)) " +
           "    AND (:segment = '' OR UPPER(c.segment) = UPPER(:segment)) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "    AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches)) " +
           "  ) " +
           ")")
    org.springframework.data.domain.Page<Customer> findPagedNoSearch(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT c FROM Customer c WHERE ( " +
           "  EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.cif IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.cif " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    :processingCenter = '' " +
           "    AND NOT EXISTS (SELECT 1 FROM LoanAccount l2 WHERE l2.customerId = c.id) " +
           "    AND (c.cif IS NULL OR NOT EXISTS (SELECT 1 FROM LoanAccount l3 WHERE l3.customerId = c.cif)) " +
           "    AND (:segment = '' OR UPPER(c.segment) = UPPER(:segment)) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "    AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches)) " +
           "  ) " +
           ")")
    org.springframework.data.domain.Slice<Customer> findScopedSliceRaw(
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);

    @Query("SELECT c FROM Customer c WHERE ( " +
           "  EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.id " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  ) " +
           "  OR (c.cif IS NOT NULL AND EXISTS ( " +
           "    SELECT 1 FROM LoanAccount l " +
           "    WHERE l.customerId = c.cif " +
           "      AND (:segment = '' OR UPPER(l.segment) = UPPER(:segment)) " +
           "      AND (:bankingType = '' OR UPPER(COALESCE(l.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "      AND (:applyBranchFilter = false OR (l.branch IS NOT NULL AND UPPER(TRIM(l.branch)) IN :branches)) " +
           "      AND (:processingCenter = '' OR (l.processingCenter IS NOT NULL AND UPPER(TRIM(l.processingCenter)) = UPPER(:processingCenter))) " +
           "  )) " +
           "  OR ( " +
           "    :processingCenter = '' " +
           "    AND NOT EXISTS (SELECT 1 FROM LoanAccount l2 WHERE l2.customerId = c.id) " +
           "    AND (c.cif IS NULL OR NOT EXISTS (SELECT 1 FROM LoanAccount l3 WHERE l3.customerId = c.cif)) " +
           "    AND (:segment = '' OR UPPER(c.segment) = UPPER(:segment)) " +
           "    AND (:bankingType = '' OR UPPER(COALESCE(c.bankingType, 'CONVENTIONAL')) = UPPER(:bankingType)) " +
           "    AND (:applyBranchFilter = false OR (c.branch IS NOT NULL AND UPPER(TRIM(c.branch)) IN :branches)) " +
           "  ) " +
           ") " +
           "AND (LOWER(c.id) = LOWER(:query) OR LOWER(c.name) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR LOWER(c.cif) LIKE LOWER(CONCAT('%', :query, '%')) " +
           "OR (c.taxIdNo IS NOT NULL AND LOWER(c.taxIdNo) LIKE LOWER(CONCAT('%', :query, '%'))) " +
           "OR (c.phone IS NOT NULL AND LOWER(c.phone) LIKE LOWER(CONCAT('%', :query, '%'))))")
    org.springframework.data.domain.Page<Customer> findPagedWithSearch(
            @Param("query") String query,
            @Param("segment") String segment,
            @Param("bankingType") String bankingType,
            @Param("applyBranchFilter") boolean applyBranchFilter,
            @Param("branches") Collection<String> branches,
            @Param("processingCenter") String processingCenter,
            Pageable pageable);
}
