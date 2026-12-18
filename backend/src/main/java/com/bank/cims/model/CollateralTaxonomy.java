package com.bank.cims.model;

import jakarta.persistence.*;

@Entity
@Table(name = "cims_collateral_taxonomies")
public class CollateralTaxonomy {
    @Id
    private String id;

    @Column(nullable = false, length = 150)
    private String category;

    @Column(name = "sub_category", nullable = false, length = 200)
    private String subCategory;

    @Column(name = "cbs_type_code", length = 20)
    private String cbsTypeCode;

    @Column(name = "cbs_category_code", length = 20)
    private String cbsCategoryCode;

    @Column(name = "field_profile", length = 50)
    private String fieldProfile = "GENERAL";

    @Column(name = "default_haircut")
    private Double defaultHaircut;

    private boolean insuranceMandatory;

    @Column(name = "mandatory_coverage_type", columnDefinition = "TEXT")
    private String mandatoryCoverageType;

    @Column(name = "insurance_policy_mode", length = 40)
    private String insurancePolicyMode = "MANDATORY";

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(name = "updated_at", length = 50)
    private String updatedAt;

    private boolean active = true;

    public CollateralTaxonomy() {}

    public CollateralTaxonomy(String id, String category, String subCategory, boolean insuranceMandatory, String mandatoryCoverageType) {
        this.id = id;
        this.category = category;
        this.subCategory = subCategory;
        this.insuranceMandatory = insuranceMandatory;
        this.mandatoryCoverageType = mandatoryCoverageType;
        this.insurancePolicyMode = insuranceMandatory ? "MANDATORY" : "OPTIONAL";
    }

    public CollateralTaxonomy(
            String id,
            String category,
            String subCategory,
            String cbsTypeCode,
            String cbsCategoryCode,
            String fieldProfile,
            boolean insuranceMandatory,
            String mandatoryCoverageType,
            String insurancePolicyMode,
            String notes) {
        this.id = id;
        this.category = category;
        this.subCategory = subCategory;
        this.cbsTypeCode = cbsTypeCode;
        this.cbsCategoryCode = cbsCategoryCode;
        this.fieldProfile = fieldProfile;
        this.insuranceMandatory = insuranceMandatory;
        this.mandatoryCoverageType = mandatoryCoverageType;
        this.insurancePolicyMode = insurancePolicyMode != null ? insurancePolicyMode : (insuranceMandatory ? "MANDATORY" : "OPTIONAL");
        this.notes = notes;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getSubCategory() { return subCategory; }
    public void setSubCategory(String subCategory) { this.subCategory = subCategory; }

    /** Explicit semantic alias: Collateral Type (Excel Col B / G, e.g. Property, Vehicle, Plant and Machinery) */
    @com.fasterxml.jackson.annotation.JsonProperty("collateralType")
    public String getCollateralType() { return category; }

    /** Explicit semantic alias: Collateral Category (Excel Col D, e.g. Building, Business Mortgage, Vehicle) */
    @com.fasterxml.jackson.annotation.JsonProperty("collateralCategory")
    public String getCollateralCategory() { return subCategory; }
    public String getCbsTypeCode() { return cbsTypeCode; }
    public void setCbsTypeCode(String cbsTypeCode) { this.cbsTypeCode = cbsTypeCode; }
    public String getCbsCategoryCode() { return cbsCategoryCode; }
    public void setCbsCategoryCode(String cbsCategoryCode) { this.cbsCategoryCode = cbsCategoryCode; }
    public String getFieldProfile() { return fieldProfile; }
    public void setFieldProfile(String fieldProfile) { this.fieldProfile = fieldProfile; }
    public Double getDefaultHaircut() { return defaultHaircut; }
    public void setDefaultHaircut(Double defaultHaircut) { this.defaultHaircut = defaultHaircut; }
    public boolean isInsuranceMandatory() { return insuranceMandatory; }
    public void setInsuranceMandatory(boolean insuranceMandatory) { this.insuranceMandatory = insuranceMandatory; }
    public String getMandatoryCoverageType() { return mandatoryCoverageType; }
    public void setMandatoryCoverageType(String mandatoryCoverageType) { this.mandatoryCoverageType = mandatoryCoverageType; }
    public String getInsurancePolicyMode() { return insurancePolicyMode; }
    public void setInsurancePolicyMode(String insurancePolicyMode) { this.insurancePolicyMode = insurancePolicyMode; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
