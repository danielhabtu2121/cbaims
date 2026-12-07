ALTER TABLE cims_collaterals ADD COLUMN IF NOT EXISTS draft_payload_json TEXT;
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS draft_payload_json TEXT;

