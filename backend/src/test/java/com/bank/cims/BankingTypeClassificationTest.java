package com.bank.cims;

import com.bank.cims.model.Branch;
import com.bank.cims.model.Customer;
import com.bank.cims.model.LoanAccount;
import com.bank.cims.service.cbs.CbsMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BankingTypeClassificationTest {

    @Test
    void testCifBasedBankingTypeDetection() {
        // Real CBS: CIF starting with alphabet letter -> IFB
        assertEquals("IFB", CbsMapper.resolveBankingTypeFromCif("A123456"));
        assertEquals("IFB", CbsMapper.resolveBankingTypeFromCif("i009812"));
        assertEquals("IFB", CbsMapper.resolveBankingTypeFromCif("Z999001"));

        // Real CBS: Numeric CIF -> CONVENTIONAL
        assertEquals("CONVENTIONAL", CbsMapper.resolveBankingTypeFromCif("0012345"));
        assertEquals("CONVENTIONAL", CbsMapper.resolveBankingTypeFromCif("9876543"));

        // Synthetic simulator/seed prefix guard
        assertEquals("CONVENTIONAL", CbsMapper.resolveBankingTypeFromCif("CIF-000105", "Corporate Banking"));
        assertEquals("IFB", CbsMapper.resolveBankingTypeFromCif("CIF-000105", "Interest-Free Banking (IFB)"));
    }

    @Test
    void testBusinessSegmentMappingForBothConventionalAndIfb() {
        assertEquals("Corporate Banking", CbsMapper.resolveBusinessSegment("0"));
        assertEquals("MSME Banking", CbsMapper.resolveBusinessSegment("1"));
        assertEquals("Retail Banking", CbsMapper.resolveBusinessSegment("2"));
    }

    @Test
    void testBranchBankingModePatternDetection() {
        Branch ifbBranch = new Branch();
        ifbBranch.setCode("CBS-I34");
        ifbBranch.setName("Merkato IFB Branch");
        ifbBranch.setBankingMode(null);
        assertEquals("IFB_DEDICATED", ifbBranch.getBankingMode());

        Branch hybridBranch = new Branch();
        hybridBranch.setCode("CBS-001");
        hybridBranch.setName("Beklo Bet Branch");
        hybridBranch.setBankingMode(null);
        assertEquals("HYBRID", hybridBranch.getBankingMode());
    }

    @Test
    void testDefaultsOnEntities() {
        Customer c = new Customer();
        assertEquals("CONVENTIONAL", c.getBankingType());

        LoanAccount la = new LoanAccount();
        assertEquals("CONVENTIONAL", la.getBankingType());
    }

    @Test
    void testRemainingCbsCodeMappings() {
        assertEquals("Murabaha Financing Product", CbsMapper.resolveFacilityType("MRBH"));
        assertEquals("Qard Al Hassen Financing Product", CbsMapper.resolveFacilityType("QARD"));
        assertEquals("Guarantee facility", CbsMapper.resolveFacilityType("GTEE"));
        assertEquals("DBE-KFW-Post Conflict Program", CbsMapper.resolveFacilityType("SMCP"));

        assertEquals("Vehicle", CbsMapper.resolveCollateralType("V"));
        assertEquals("Property", CbsMapper.resolveCollateralType("P"));
        assertEquals("Empty / Unspecified", CbsMapper.resolveCollateralType("E"));
        assertEquals("Guarantee", CbsMapper.resolveCollateralType("G"));
        assertEquals("Plant and machinery", CbsMapper.resolveCollateralType("Y"));
        assertEquals("Precious Metal", CbsMapper.resolveCollateralType("L"));

        assertEquals("Building & CDT", CbsMapper.resolveCollateralCategory("1"));
        assertEquals("Individual", CbsMapper.resolveCustomerType("I"));
        assertEquals("Corporate", CbsMapper.resolveCustomerType("C"));
        assertEquals("Bank", CbsMapper.resolveCustomerType("B"));

        assertEquals("Active", CbsMapper.resolveLoanStatus("A"));
        assertEquals("Reversed", CbsMapper.resolveLoanStatus("V"));
        assertEquals("Liquidated", CbsMapper.resolveLoanStatus("L"));
        assertEquals("Hold", CbsMapper.resolveLoanStatus("H"));
        assertEquals("Sales confirmation pending", CbsMapper.resolveLoanStatus("Y"));

        assertEquals("Pool collateral", CbsMapper.resolveLinkageType("P"));
    }
}

