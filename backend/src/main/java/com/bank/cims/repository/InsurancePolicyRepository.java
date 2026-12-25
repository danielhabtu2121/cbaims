package com.bank.cims.repository;

import com.bank.cims.model.InsurancePolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface InsurancePolicyRepository extends JpaRepository<InsurancePolicy, String> {
    List<InsurancePolicy> findByCollateralId(String collateralId);
    List<InsurancePolicy> findByCollateralIdIn(Collection<String> collateralIds);
    List<InsurancePolicy> findByCollateralIdAndStatus(String collateralId, String status);
    List<InsurancePolicy> findByCustomerId(String customerId);
    List<InsurancePolicy> findByCustomerIdAndStatus(String customerId, String status);
    List<InsurancePolicy> findByStatus(String status);
    List<InsurancePolicy> findByStatusIgnoreCase(String status);
    org.springframework.data.domain.Page<InsurancePolicy> findByStatusNotIgnoreCase(String status, org.springframework.data.domain.Pageable pageable);
    Optional<InsurancePolicy> findFirstByPolicyNumberIgnoreCase(String policyNumber);
    @org.springframework.data.jpa.repository.Query("SELECT p FROM InsurancePolicy p WHERE p.policyNumber IS NOT NULL AND UPPER(TRIM(p.policyNumber)) = UPPER(TRIM(:policyNumber))")
    List<InsurancePolicy> findAllByPolicyNumberTrimmedIgnoreCaseRaw(@org.springframework.data.repository.query.Param("policyNumber") String policyNumber);

    default List<InsurancePolicy> findAllByPolicyNumberTrimmedIgnoreCase(String policyNumber) {
        if (policyNumber == null || policyNumber.isBlank()) return java.util.Collections.emptyList();
        return findAllByPolicyNumberTrimmedIgnoreCaseRaw(policyNumber.trim());
    }

    List<InsurancePolicy> findByPreviousPolicyId(String previousPolicyId);
    default Optional<InsurancePolicy> findByPolicyNumber(String policyNumber) {
        return findFirstByPolicyNumberIgnoreCase(policyNumber);
    }
    default Optional<InsurancePolicy> findByPolicyNumberIgnoreCase(String policyNumber) {
        return findFirstByPolicyNumberIgnoreCase(policyNumber);
    }
    List<InsurancePolicy> findByReplacesPolicyId(String replacesPolicyId);
    List<InsurancePolicy> findByRenewedFromPolicyId(String renewedFromPolicyId);
    List<InsurancePolicy> findByInsurerId(String insurerId);
    List<InsurancePolicy> findByLoanAccountId(String loanAccountId);

    @org.springframework.data.jpa.repository.Query("SELECT p FROM InsurancePolicy p WHERE p.customerId IS NOT NULL AND UPPER(TRIM(p.customerId)) IN :custKeys")
    List<InsurancePolicy> findByCustomerKeysUpper(@org.springframework.data.repository.query.Param("custKeys") Collection<String> custKeys);

    @org.springframework.data.jpa.repository.Query("SELECT p FROM InsurancePolicy p WHERE p.collateralId IS NOT NULL AND UPPER(TRIM(p.collateralId)) IN :colKeys")
    List<InsurancePolicy> findByCollateralKeysUpper(@org.springframework.data.repository.query.Param("colKeys") Collection<String> colKeys);

    @org.springframework.data.jpa.repository.Query("SELECT UPPER(TRIM(p.customerId)), COUNT(p) FROM InsurancePolicy p WHERE p.customerId IS NOT NULL AND UPPER(TRIM(p.customerId)) IN :custKeys GROUP BY UPPER(TRIM(p.customerId))")
    List<Object[]> countByCustomerKeys(@org.springframework.data.repository.query.Param("custKeys") Collection<String> custKeys);
}
