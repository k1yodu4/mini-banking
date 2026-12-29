package com.minibanking.ledger.entity;

public enum TransactionType {
    INITIAL_DEPOSIT,
    INTERNAL_TRANSFER,
    SAVING_DEPOSIT,
    SAVING_SETTLEMENT,
    TOP_UP,
    MOBILE_TOPUP,
    MOBILE_TOPUP_REFUND,
    ADJUSTMENT,
    REVERSAL // Preserved for legacy historical records only (Issue 8)
}
