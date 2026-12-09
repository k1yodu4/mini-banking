package com.minibanking.ledger.service;

import com.minibanking.common.security.SecurityContext;
import com.minibanking.ledger.dto.LedgerDtos.AccountReconciliationItem;
import com.minibanking.ledger.dto.LedgerDtos.ReconciliationReport;
import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.entity.EntryType;
import com.minibanking.ledger.entity.NormalBalance;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.LedgerEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Service
public class ReconciliationService {

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public ReconciliationService(AccountRepository accountRepository,
                                 LedgerEntryRepository ledgerEntryRepository) {
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    /**
     * Full Ledger Reconciliation (FR-16):
     * 1. Verifies system-wide Trial Balance: SUM(DEBIT) == SUM(CREDIT).
     * 2. Verifies every Account's stored balance matches SUM(ledger_entries) according to its NormalBalance.
     */
    @Transactional(readOnly = true)
    public ReconciliationReport reconcileAll() {
        SecurityContext.requireAdmin();

        BigDecimal sysDebit = ledgerEntryRepository.sumByEntryType(EntryType.DEBIT).setScale(4, RoundingMode.HALF_UP);
        BigDecimal sysCredit = ledgerEntryRepository.sumByEntryType(EntryType.CREDIT).setScale(4, RoundingMode.HALF_UP);
        boolean sysBalanced = sysDebit.compareTo(sysCredit) == 0;

        Map<Long, BigDecimal> debitByAccount = new HashMap<>();
        Map<Long, BigDecimal> creditByAccount = new HashMap<>();

        for (Object[] row : ledgerEntryRepository.sumGroupedByAccountAndEntryType()) {
            Long accId = (Long) row[0];
            EntryType entryType = (EntryType) row[1];
            BigDecimal sum = ((BigDecimal) row[2]).setScale(4, RoundingMode.HALF_UP);
            if (entryType == EntryType.DEBIT) {
                debitByAccount.put(accId, sum);
            } else {
                creditByAccount.put(accId, sum);
            }
        }

        List<Account> allAccounts = accountRepository.findAllByOrderByIdAsc();
        List<AccountReconciliationItem> items = new ArrayList<>(allAccounts.size());
        int mismatches = 0;

        for (Account acc : allAccounts) {
            BigDecimal d = debitByAccount.getOrDefault(acc.getId(), BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            BigDecimal c = creditByAccount.getOrDefault(acc.getId(), BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            BigDecimal computed = (acc.getNormalBalance() == NormalBalance.CREDIT)
                    ? c.subtract(d)
                    : d.subtract(c);
            BigDecimal stored = acc.getBalance().setScale(4, RoundingMode.HALF_UP);
            BigDecimal diff = stored.subtract(computed).setScale(4, RoundingMode.HALF_UP);
            boolean matched = diff.compareTo(BigDecimal.ZERO) == 0;
            if (!matched) {
                mismatches++;
            }
            items.add(AccountReconciliationItem.builder()
                    .accountId(acc.getId())
                    .accountNumber(acc.getAccountNumber())
                    .accountName(acc.getAccountName())
                    .accountType(acc.getAccountType())
                    .normalBalance(acc.getNormalBalance())
                    .storedBalance(stored)
                    .totalDebit(d)
                    .totalCredit(c)
                    .computedLedgerBalance(computed)
                    .discrepancy(diff)
                    .matched(matched)
                    .build());
        }

        return ReconciliationReport.builder()
                .checkedAt(Instant.now())
                .systemTotalDebit(sysDebit)
                .systemTotalCredit(sysCredit)
                .systemBalanced(sysBalanced)
                .totalAccountsChecked(items.size())
                .mismatchedAccountsCount(mismatches)
                .healthy(sysBalanced && mismatches == 0)
                .accounts(items)
                .build();
    }
}
