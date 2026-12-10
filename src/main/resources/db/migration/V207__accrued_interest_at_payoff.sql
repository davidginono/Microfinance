ALTER TABLE loan_product_settings
    DROP CONSTRAINT loan_product_settings_early_payoff_interest_check,
    ADD CONSTRAINT loan_product_settings_early_payoff_interest_check
        CHECK (early_payoff_interest IN ('EXCLUDE_OPEN_PERIOD', 'ELAPSED_DAYS', 'ACCRUED_INTEREST'));

ALTER TABLE loan_monthly_interest_terms
    DROP CONSTRAINT loan_monthly_interest_terms_payoff_interest_check,
    ADD CONSTRAINT loan_monthly_interest_terms_payoff_interest_check
        CHECK (payoff_interest IN ('EXCLUDE_OPEN_PERIOD', 'ELAPSED_DAYS', 'ACCRUED_INTEREST'));
