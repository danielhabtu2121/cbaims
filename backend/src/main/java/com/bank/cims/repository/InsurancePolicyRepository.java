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
    Optional<InsurancePolicy> findFirstByPolicyNumberIgnoreCase(String policyNumber);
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

    @org.springframework.data.jpa.repository.Query("SELECT UPPER(TRIM(p.customerId)), COUNT(p) FROM InsurancePolicy p WHERE p.customerId IS NOT NULL AND UPPER(TRIM(p.customerId)) IN :custKeys GROUP BY UPPER(TRIM(p.customerId))")
    List<Object[]> countByCustomerKeys(@org.springframework.data.repository.query.Param("custKeys") Collection<String> custKeys);
}
