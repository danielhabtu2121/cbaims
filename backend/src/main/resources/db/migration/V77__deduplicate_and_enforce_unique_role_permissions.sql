-- ============================================================================
-- V75: Deduplicate role permissions and enforce uniqueness on (role_code, screen_name)
-- Integrated from Daniel commit 26195a51 (originally V54), adapted for RO/RM consolidation
-- so Role Permissions Matrix updates persist cleanly without duplicate-row conflicts.
-- ============================================================================

-- 1. Canonicalize any stray legacy maker/checker role codes in cims_role_permissions
DELETE FROM cims_role_permissions legacy
WHERE UPPER(TRIM(legacy.role_code)) IN ('CRO', 'BRO')
  AND EXISTS (
      SELECT 1 FROM cims_role_permissions canon
      WHERE UPPER(TRIM(canon.role_code)) = 'RO'
        AND LOWER(TRIM(canon.screen_name)) = LOWER(TRIM(legacy.screen_name))
  );

UPDATE cims_role_permissions
SET role_code = 'RO'
WHERE UPPER(TRIM(role_code)) IN ('CRO', 'BRO');

DELETE FROM cims_role_permissions legacy
WHERE UPPER(TRIM(legacy.role_code)) IN ('SRM', 'BRM')
  AND EXISTS (
      SELECT 1 FROM cims_role_permissions canon
      WHERE UPPER(TRIM(canon.role_code)) = 'RM'
        AND LOWER(TRIM(canon.screen_name)) = LOWER(TRIM(legacy.screen_name))
  );

UPDATE cims_role_permissions
SET role_code = 'RM'
WHERE UPPER(TRIM(role_code)) IN ('SRM', 'BRM');

-- 2. Normalize role_code uppercase and screen_name trimmed
UPDATE cims_role_permissions
SET role_code = UPPER(TRIM(role_code)),
    screen_name = TRIM(screen_name);

-- 3. Remove obsolete numeric ID duplicate rows where modern semantic ID rows exist
DELETE FROM cims_role_permissions
WHERE id ~ '^perm-[0-9]+$'
  AND (role_code, screen_name) IN (
      SELECT role_code, screen_name FROM cims_role_permissions WHERE id !~ '^perm-[0-9]+$'
  );

-- 4. Clean up any remaining duplicate rows by retaining the latest entry
DELETE FROM cims_role_permissions a USING cims_role_permissions b
WHERE a.ctid < b.ctid
  AND UPPER(TRIM(a.role_code)) = UPPER(TRIM(b.role_code))
  AND LOWER(TRIM(a.screen_name)) = LOWER(TRIM(b.screen_name));

-- 5. Enforce unique constraint on (role_code, screen_name)
ALTER TABLE cims_role_permissions
  DROP CONSTRAINT IF EXISTS uq_role_screen;

ALTER TABLE cims_role_permissions
  ADD CONSTRAINT uq_role_screen UNIQUE (role_code, screen_name);
