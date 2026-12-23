package com.bank.cims.repository;

import com.bank.cims.model.OrgUnitAuthority;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrgUnitAuthorityRepository extends JpaRepository<OrgUnitAuthority, String> {
    List<OrgUnitAuthority> findByTargetTypeIgnoreCaseAndTargetIdAndAuthorityRoleIgnoreCaseAndActiveTrueOrderByIsPrimaryDescUpdatedAtDesc(
            String targetType, String targetId, String authorityRole);
    List<OrgUnitAuthority> findByTargetTypeIgnoreCaseAndTargetIdAndActiveTrue(String targetType, String targetId);
    List<OrgUnitAuthority> findByUserIdAndActiveTrue(String userId);
    List<OrgUnitAuthority> findByActiveTrueOrderByAuthorityRoleAscTargetIdAsc();
}
