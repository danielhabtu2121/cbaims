package com.bank.cims.repository;

import com.bank.cims.model.CollateralOwner;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface CollateralOwnerRepository extends JpaRepository<CollateralOwner, String> {
    List<CollateralOwner> findByCollateralId(String collateralId);
    List<CollateralOwner> findByCollateralIdAndStatus(String collateralId, String status);

    @Query("SELECT co FROM CollateralOwner co WHERE co.idNumber IS NOT NULL AND UPPER(TRIM(co.idNumber)) IN :cifKeys")
    List<CollateralOwner> findByCifKeysUpper(@Param("cifKeys") Collection<String> cifKeys);
}
