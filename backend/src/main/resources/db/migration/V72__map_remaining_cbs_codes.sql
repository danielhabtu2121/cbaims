-- ============================================================================
-- V72: Normalize remaining CBS Product, Collateral, Customer, and Status codes
-- Integrated from upstream Daniel V70.
-- ============================================================================

UPDATE cims_loan_accounts
SET facility_type = CASE UPPER(TRIM(facility_type))
    WHEN 'ESAL' THEN 'ESA Loan'
    WHEN 'STFL' THEN 'Staff Loan'
    WHEN 'PLSN' THEN 'Personal Loan For NGO Staff'
    WHEN 'MRBH' THEN 'Murabaha Financing Product'
    WHEN 'PLSD' THEN 'Personal loan for good depositor'
    WHEN 'IESL' THEN 'IFB ESA'
    WHEN 'DMTSOD' THEN 'Domestic Trade Service OD'
    WHEN 'MACD' THEN 'MASTERCARD FOUNDATION FOR IFB'
    WHEN 'DBCI' THEN 'Dube Ale-i non staff'
    WHEN 'RESA' THEN 'RESA Account Class'
    WHEN 'GTEE' THEN 'Guarantee facility'
    WHEN 'MNFGOD' THEN 'Manufacturing OD'
    WHEN 'IMPTOD' THEN 'Import OD'
    WHEN 'QARD' THEN 'Qard Al Hassen Financing Product'
    WHEN 'EXPTOD' THEN 'Export OD'
    WHEN 'CURRNT' THEN 'Current Account Class'
    WHEN 'DACI' THEN 'Dube Ale-i staff'
    WHEN 'MERC' THEN 'Merchandise Term Loans'
    WHEN 'ODRAFT' THEN 'Overdraft Account Class'
    WHEN 'CMWFOD' THEN 'Construction Machinery OD'
    WHEN 'MNTL' THEN 'Manufacturing Term Loans'
    WHEN 'IMTL' THEN 'Import Term Loans'
    WHEN 'AECI' THEN 'MURABAHA AEC'
    WHEN 'ALBC' THEN 'Advance loans for bills'
    WHEN 'BLCO' THEN 'Building and Construction TL'
    WHEN 'FSDG' THEN 'Guilit Financing (Cosap)'
    WHEN 'AGCROD' THEN 'Agricultural Overdraft'
    WHEN 'TRTL' THEN 'Transport Term Loans'
    WHEN 'TRSTOD' THEN 'Transport OD Account Class'
    WHEN 'TWRF' THEN 'SHARIK WAREHOUSE RECEIPT TIJARAH FINANCING'
    WHEN 'MRBA' THEN 'Murabaha Automobile Financing'
    WHEN 'AGTL' THEN 'Agricultural Term Loan'
    WHEN 'MRBP' THEN 'Murabaha Plus Financing Product'
    WHEN 'NSCL' THEN 'Non staff consumer loans-others'
    WHEN 'OEAF' THEN 'Overseas Employment Agency Financing'
    WHEN 'RMBH' THEN 'RMBH (Not exist)'
    WHEN 'EXTL' THEN 'Export Term loans'
    WHEN 'GQWF' THEN 'Gulit Women''s Qard Working Finance'
    WHEN 'MEWC' THEN 'Mekenet Womans Credit'
    WHEN 'SRVF' THEN 'Sharik Revolving Value Chain Financing'
    WHEN 'MRLC' THEN 'Murabaha L/C settlement Financing'
    WHEN 'KTEE' THEN 'Kafala Guarantee - Local'
    WHEN 'SMAS' THEN 'DBE-Agri-MSME Program'
    WHEN 'QARP' THEN 'Qard Al Hassan Financing Product'
    WHEN 'MNGLOD' THEN 'Mining OD Account Class'
    WHEN 'SMCP' THEN 'DBE-KFW-Post Conflict Program'
    ELSE facility_type
END
WHERE UPPER(TRIM(facility_type)) IN (
    'ESAL','STFL','PLSN','MRBH','PLSD','IESL','DMTSOD','MACD','DBCI','RESA','GTEE',
    'MNFGOD','IMPTOD','QARD','EXPTOD','CURRNT','DACI','MERC','ODRAFT','CMWFOD',
    'MNTL','IMTL','AECI','ALBC','BLCO','FSDG','AGCROD','TRTL','TRSTOD','TWRF',
    'MRBA','AGTL','MRBP','NSCL','OEAF','RMBH','EXTL','GQWF','MEWC','SRVF',
    'MRLC','KTEE','SMAS','QARP','MNGLOD','SMCP'
);

UPDATE cims_collaterals
SET type = CASE UPPER(TRIM(type))
    WHEN 'V' THEN 'Vehicle'
    WHEN 'P' THEN 'Property'
    WHEN 'E' THEN 'Empty / Unspecified'
    WHEN 'M' THEN 'Miscellaneous'
    WHEN 'G' THEN 'Guarantee'
    WHEN 'Y' THEN 'Plant and machinery'
    WHEN 'L' THEN 'Precious Metal'
    ELSE type
END
WHERE UPPER(TRIM(type)) IN ('V','P','E','M','G','Y','L');

UPDATE cims_collaterals
SET category = 'Building & CDT'
WHERE TRIM(category) IN ('1', '1.0');

UPDATE cims_customers
SET customer_type = CASE UPPER(TRIM(customer_type))
    WHEN 'I' THEN 'Individual'
    WHEN 'C' THEN 'Corporate'
    WHEN 'B' THEN 'Bank'
    ELSE customer_type
END
WHERE UPPER(TRIM(customer_type)) IN ('I','C','B');

UPDATE cims_customers
SET status = CASE UPPER(TRIM(status))
    WHEN 'O' THEN 'Open'
    WHEN 'C' THEN 'Closed'
    WHEN 'A' THEN 'Active'
    ELSE status
END
WHERE UPPER(TRIM(status)) IN ('O','C','A');

UPDATE cims_loan_accounts
SET status = CASE UPPER(TRIM(status))
    WHEN 'O' THEN 'Open'
    WHEN 'C' THEN 'Closed'
    WHEN 'A' THEN 'Active'
    ELSE status
END
WHERE UPPER(TRIM(status)) IN ('O','C','A');

UPDATE cims_loan_accounts
SET record_stat = CASE UPPER(TRIM(record_stat))
    WHEN 'A' THEN 'Active'
    WHEN 'V' THEN 'Reversed'
    WHEN 'L' THEN 'Liquidated'
    WHEN 'H' THEN 'Hold'
    WHEN 'Y' THEN 'Sales confirmation pending'
    ELSE record_stat
END
WHERE UPPER(TRIM(record_stat)) IN ('A','V','L','H','Y');
