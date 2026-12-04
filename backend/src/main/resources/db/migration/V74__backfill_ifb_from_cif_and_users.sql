-- ============================================================================
-- V74: Backfill IFB banking_type from CIF rule & IFB dedicated branches
-- Integrated from upstream Daniel V72:
-- - Real CBS rule: CIF starting with [A-Za-z] (excluding synthetic CIF-/CUST-) is IFB
-- - Propagates IFB to customers, loans, collaterals, and users assigned exclusively to IFB-dedicated branches
-- - Preserves custom users' identities, roles, branches, districts, segments, and hierarchies
-- ============================================================================

-- 1. Customers with letter-prefixed CIFs -> IFB
UPDATE cims_customers
SET banking_type = 'IFB'
WHERE cif IS NOT NULL
  AND TRIM(cif) ~ '^[A-Za-z]'
  AND UPPER(TRIM(cif)) NOT LIKE 'CIF-%'
  AND UPPER(TRIM(cif)) NOT LIKE 'CUST-%'
  AND COALESCE(UPPER(banking_type), '') <> 'IFB';

-- 2. Loan accounts belonging to IFB CIFs or IFB customers -> IFB
UPDATE cims_loan_accounts
SET banking_type = 'IFB'
WHERE COALESCE(UPPER(banking_type), '') <> 'IFB'
  AND (
    (customer_id IS NOT NULL
     AND TRIM(customer_id) ~ '^[A-Za-z]'
     AND UPPER(TRIM(customer_id)) NOT LIKE 'CIF-%'
     AND UPPER(TRIM(customer_id)) NOT LIKE 'CUST-%')
    OR customer_id IN (SELECT id FROM cims_customers WHERE UPPER(banking_type) = 'IFB')
  );

-- 3. Collaterals belonging to IFB CIFs, IFB customers, or linked to IFB loans -> IFB
UPDATE cims_collaterals
SET banking_type = 'IFB'
WHERE COALESCE(UPPER(banking_type), '') <> 'IFB'
  AND (
    (customer_id IS NOT NULL
     AND TRIM(customer_id) ~ '^[A-Za-z]'
     AND UPPER(TRIM(customer_id)) NOT LIKE 'CIF-%'
     AND UPPER(TRIM(customer_id)) NOT LIKE 'CUST-%')
    OR customer_id IN (SELECT id FROM cims_customers WHERE UPPER(banking_type) = 'IFB')
    OR id IN (
      SELECT l.collateral_id
      FROM cims_loan_collateral_links l
      JOIN cims_loan_accounts f ON l.loan_account_id = f.id
      WHERE UPPER(f.banking_type) = 'IFB'
    )
  );

-- 4. Users assigned to IFB-dedicated branches -> banking_type = 'IFB'
-- Leaves all Conventional/Hybrid branch users (including Bole/Merkato/HO/Main custom users) at 'ALL'.
UPDATE cims_users
SET banking_type = 'IFB'
WHERE COALESCE(UPPER(banking_type), 'ALL') IN ('ALL', 'CONVENTIONAL', '')
  AND (
    branch IN (SELECT name FROM cims_branches WHERE UPPER(COALESCE(banking_mode, '')) = 'IFB_DEDICATED')
    OR UPPER(COALESCE(branch, '')) LIKE '%IFB%'
  );
