package com.bank.cims.dto;

/**
 * Restricted cross-branch collateral discovery view (#5).
 * Deliberately excludes customer details, owner identities, title deeds, valuation breakdown,
 * and document records when surfaced to users outside the registering branch.
 */
public class CrossBranchCollateralSummaryDto {
    private String id;
    private String code;
    private String category;
    private String type;
    private String registeredBranch;
    private double availableValue;
    private String currency;
    private String utilizationStatus;
    private boolean available;
    private boolean inOwnScope;

    public CrossBranchCollateralSummaryDto() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getRegisteredBranch() { return registeredBranch; }
    public void setRegisteredBranch(String registeredBranch) { this.registeredBranch = registeredBranch; }

    public double getAvailableValue() { return availableValue; }
    public void setAvailableValue(double availableValue) { this.availableValue = availableValue; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public String getUtilizationStatus() { return utilizationStatus; }
    public void setUtilizationStatus(String utilizationStatus) { this.utilizationStatus = utilizationStatus; }

    public boolean isAvailable() { return available; }
    public void setAvailable(boolean available) { this.available = available; }

    public boolean isInOwnScope() { return inOwnScope; }
    public void setInOwnScope(boolean inOwnScope) { this.inOwnScope = inOwnScope; }
}
