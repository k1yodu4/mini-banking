package com.minibanking.ledger.config;

import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.service.LedgerPostingEngine;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Component
@Order(2)
public class LedgerDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(LedgerDataInitializer.class);

    public static final UUID CUSTOMER1_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public static final UUID CUSTOMER2_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");
    public static final UUID CUSTOMER1_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    public static final UUID CUSTOMER2_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");

    private final AccountRepository accountRepository;
    private final LedgerPostingEngine postingEngine;
    private final TransactionTemplate transactionTemplate;

    public LedgerDataInitializer(AccountRepository accountRepository,
                                 LedgerPostingEngine postingEngine,
                                 TransactionTemplate transactionTemplate) {
        this.accountRepository = accountRepository;
        this.postingEngine = postingEngine;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        transactionTemplate.executeWithoutResult(status -> {
            Account cashVault = ensureSystemAccount(
                    LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER,
                    "SYSTEM_CASH_VAULT",
                    NormalBalance.DEBIT
            );
            ensureSystemAccount(
                    LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER,
                    "SYSTEM_INTEREST_EXPENSE",
                    NormalBalance.DEBIT
            );

            seedDemoPaymentAccount(cashVault, "190200000001", CUSTOMER1_USER_ID, CUSTOMER1_ID,
                    "NGUYEN VAN AN", new BigDecimal("50000000.0000"));
            seedDemoPaymentAccount(cashVault, "190200000002", CUSTOMER2_USER_ID, CUSTOMER2_ID,
                    "TRAN THI BINH", new BigDecimal("25000000.0000"));
        });
    }

    private Account ensureSystemAccount(String number, String name, NormalBalance normalBalance) {
        return accountRepository.findByAccountNumber(number)
                .orElseGet(() -> {
                    Account sys = Account.builder()
                            .accountNumber(number)
                            .accountName(name)
                            .accountType(AccountType.SYSTEM)
                            .normalBalance(normalBalance)
                            .status(AccountStatus.ACTIVE)
                            .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                            .currency("VND")
                            .build();
                    log.info("Created system ledger account {} ({})", name, number);
                    return accountRepository.save(sys);
                });
    }

    private void seedDemoPaymentAccount(Account cashVault,
                                        String accountNumber,
                                        UUID userId,
                                        UUID customerId,
                                        String accountName,
                                        BigDecimal initialAmount) {
        if (accountRepository.findByAccountNumber(accountNumber).isEmpty()) {
            Account acc = Account.builder()
                    .accountNumber(accountNumber)
                    .userId(userId)
                    .customerId(customerId)
                    .accountName(accountName)
                    .accountType(AccountType.PAYMENT)
                    .normalBalance(NormalBalance.CREDIT)
                    .status(AccountStatus.ACTIVE)
                    .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                    .currency("VND")
                    .build();
            acc = accountRepository.save(acc);

            String desc = "Khởi tạo số dư ban đầu tài khoản mẫu " + accountNumber;
            postingEngine.postDoubleEntry(
                    TransactionType.INITIAL_DEPOSIT,
                    cashVault.getId(),
                    acc.getId(),
                    initialAmount,
                    desc,
                    "SEED-INIT-" + accountNumber,
                    "SYSTEM_SEEDER",
                    null,
                    List.of(
                            PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                    .amount(initialAmount).description(desc).build(),
                            PostingLeg.builder().accountId(acc.getId()).entryType(EntryType.CREDIT)
                                    .amount(initialAmount).description(desc).build()
                    )
            );
            log.info("Seeded demo payment account {} ({}) with {} VND via double-entry ledger",
                    accountNumber, accountName, initialAmount);
        }
    }
}
