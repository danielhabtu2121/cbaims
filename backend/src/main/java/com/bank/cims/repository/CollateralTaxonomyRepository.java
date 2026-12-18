package com.bank.cims.repository;

import com.bank.cims.model.CollateralTaxonomy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CollateralTaxonomyRepository extends JpaRepository<CollateralTaxonomy, String> {
    List<CollateralTaxonomy> findByActiveTrue();
    List<CollateralTaxonomy> findByCategory(String category);
    List<CollateralTaxonomy> findByCategoryIgnoreCase(String category);
    List<CollateralTaxonomy> findBySubCategoryIgnoreCase(String subCategory);
    Optional<CollateralTaxonomy> findFirstByCbsCategoryCodeIgnoreCaseAndActiveTrue(String cbsCategoryCode);
    Optional<CollateralTaxonomy> findFirstByCbsTypeCodeIgnoreCaseAndActiveTrue(String cbsTypeCode);
}
