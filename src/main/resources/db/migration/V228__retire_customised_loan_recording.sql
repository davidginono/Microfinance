-- The flag identifies the old internal product. Named products share its loan_type code.
UPDATE loan_product_settings
SET active = false, product_status = 'RETIRED', updated_at = CURRENT_TIMESTAMP
WHERE custom_recording_configuration AND (active OR product_status IS DISTINCT FROM 'RETIRED');

ALTER TABLE loan_product_settings ADD CONSTRAINT ck_retired_recording_product
    CHECK (NOT custom_recording_configuration OR (active IS FALSE AND product_status IS NOT DISTINCT FROM 'RETIRED'));
