package com.minibanking.ledger.entity;

public enum NormalBalance {
    DEBIT,  // Bank Assets & Expenses (SYSTEM_CASH_VAULT, SYSTEM_INTEREST_EXPENSE)
    CREDIT  // Customer Deposit Liabilities (PAYMENT, SAVINGS)
}
