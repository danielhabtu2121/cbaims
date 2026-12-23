-- ============================================================================
-- V87: Widen CBS-populated text columns so Oracle VARCHAR2(105..4000) values
--      never trigger PostgreSQL "value too long for type character varying(50)"
--      during live CBS synchronization (e.g., MK012 owner_type = 52 chars).
-- ============================================================================

ALTER TABLE cims_collaterals ALTER COLUMN owner_type TYPE TEXT;
ALTER TABLE cims_collaterals ALTER COLUMN description TYPE TEXT;
ALTER TABLE cims_collaterals ALTER COLUMN charge_type TYPE VARCHAR(255);
ALTER TABLE cims_collaterals ALTER COLUMN type TYPE VARCHAR(255);
ALTER TABLE cims_collaterals ALTER COLUMN category TYPE VARCHAR(255);
ALTER TABLE cims_collaterals ALTER COLUMN owning_segment TYPE VARCHAR(255);
ALTER TABLE cims_collaterals ALTER COLUMN branch TYPE VARCHAR(255);

ALTER TABLE cims_customers ALTER COLUMN phone TYPE VARCHAR(255);
