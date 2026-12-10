package com.sacco.mvp.domain;

/** The contracted treatment of an open instalment period on full early repayment. */
public enum EarlyPayoffInterest {
    EXCLUDE_OPEN_PERIOD,
    ELAPSED_DAYS,
    ACCRUED_INTEREST
}
