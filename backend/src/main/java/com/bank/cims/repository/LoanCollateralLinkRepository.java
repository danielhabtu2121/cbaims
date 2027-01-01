package com.bank.cims.repository;

import com.bank.cims.model.LoanCollateralLink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface LoanCollateralLinkRepository extends JpaRepository<LoanCollateralLink, String> {
    List<LoanCollateralLink> findByLoanAccountId(String loanAccountId);
    List<LoanCollateralLink> findByLoanAccountIdIn(Collection<String> loanAccountIds);
    List<LoanCollateralLink> findByCollateralId(String collateralId);
    List<LoanCollateralLink> findByCollateralIdIn(Collection<String> collateralIds);
    List<LoanCollateralLink> findByFacilityId(String facilityId);
    List<LoanCollateralLink> findByFacilityIdIn(Collection<String> facilityIds);
    boolean existsByLoanAccountIdAndCollateralId(String loanAccountId, String collateralId);
    List<LoanCollateralLink> findByCollateralIdAndLoanAccountId(String collateralId, String loanAccountId);
    List<LoanCollateralLink> findByCollateralIdAndLoanAccountIdAndStatus(String collateralId, String loanAccountId, String status);
    List<LoanCollateralLink> findByCollateralIdAndStatus(String collateralId, String status);
    List<LoanCollateralLink> findByLoanAccountIdAndStatus(String loanAccountId, String status);
    List<LoanCollateralLink> findByFacilityIdAndStatus(String facilityId, String status);
    List<LoanCollateralLink> findByStatus(String status);
    List<LoanCollateralLink> findByStatusAndMakerId(String status, String makerId);
    List<LoanCollateralLink> findByStatusIgnoreCaseAndMakerIdIgnoreCase(String status, String makerId);
    boolean existsByCollateralIdAndLoanAccountIdAndStatus(String collateralId, String loanAccountId, String status);
    List<LoanCollateralLink> findByCustomerId(String customerId);
    void deleteByCollateralId(String collateralId);
    void deleteByLoanAccountId(String loanAccountId);

    @org.springframework.data.jpa.repository.Query("SELECT l.loanAccountId, COUNT(DISTINCT l.collateralId) FROM LoanCollateralLink l WHERE l.loanAccountId IN :loanIds AND (l.status IS NULL OR UPPER(l.status) NOT IN ('RELEASED', 'ENDED', 'CANCELLED', 'REJECTED', 'HISTORICAL')) GROUP BY l.loanAccountId")
    List<Object[]> countActiveCollateralsByLoanAccountIds(@org.springframework.data.repository.query.Param("loanIds") Collection<String> loanIds);

    @org.springframework.data.jpa.repository.Query("SELECT l FROM LoanCollateralLink l WHERE (l.status IS NULL OR UPPER(l.status) NOT IN ('RELEASED', 'ENDED', 'CANCELLED', 'REJECTED', 'HISTORICAL')) AND (UPPER(TRIM(l.loanAccountId)) IN :facKeys OR (l.facilityId IS NOT NULL AND UPPER(TRIM(l.facilityId)) IN :facKeys) OR (l.accountNumber IS NOT NULL AND UPPER(TRIM(l.accountNumber)) IN :facKeys))")
    List<LoanCollateralLink> findActiveByFacilityKeysUpper(@org.springframework.data.repository.query.Param("facKeys") Collection<String> facKeys);
}
