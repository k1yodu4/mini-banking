package com.minibanking.ledger.service;

import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.ledger.dto.LedgerDtos.AccountGroupReconciliation;
import com.minibanking.ledger.dto.LedgerDtos.AccountReconciliationItem;
import com.minibanking.ledger.dto.LedgerDtos.ReconciliationReport;
import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.entity.AccountType;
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
    private final CustomerDirectoryClient customerClient;

    public ReconciliationService(AccountRepository accountRepository,
                                 LedgerEntryRepository ledgerEntryRepository,
                                 CustomerDirectoryClient customerClient) {
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.customerClient = customerClient;
    }

    /**
     * Full Ledger Reconciliation grouped by AccountType: SYSTEM, PAYMENT, SAVINGS (FR-16 & Issue 7).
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
        Map<UUID, CustomerSummaryDto> custById = customerClient.batchByCustomerIds(
                allAccounts.stream().map(Account::getCustomerId).toList()
        );

        List<AccountReconciliationItem> allItems = new ArrayList<>(allAccounts.size());
        Map<AccountType, List<AccountReconciliationItem>> itemsByType = new EnumMap<>(AccountType.class);
        for (AccountType t : List.of(AccountType.SYSTEM, AccountType.PAYMENT, AccountType.SAVINGS)) {
            itemsByType.put(t, new ArrayList<>());
        }

        int totalMismatches = 0;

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
                totalMismatches++;
            }

            CustomerSummaryDto cust = acc.getCustomerId() != null ? custById.get(acc.getCustomerId()) : null;
            String displayName = (acc.getAccountType() != AccountType.SYSTEM && cust != null && cust.getFullName() != null)
                    ? cust.getFullName()
                    : acc.getAccountName();

            AccountReconciliationItem item = AccountReconciliationItem.builder()
                    .accountId(acc.getId())
                    .accountNumber(acc.getAccountNumber())
                    .accountName(displayName)
                    .accountType(acc.getAccountType())
                    .status(acc.getStatus())
                    .normalBalance(acc.getNormalBalance())
                    .storedBalance(stored)
                    .totalDebit(d)
                    .totalCredit(c)
                    .computedLedgerBalance(computed)
                    .discrepancy(diff)
                    .matched(matched)
                    .build();

            allItems.add(item);
            itemsByType.computeIfAbsent(acc.getAccountType(), k -> new ArrayList<>()).add(item);
        }

        List<AccountGroupReconciliation> groups = List.of(
                buildGroup(AccountType.SYSTEM, "Tài khoản Hệ thống (SYSTEM — Quỹ Tiền mặt & Chi phí Lãi)",
                        NormalBalance.DEBIT, itemsByType.get(AccountType.SYSTEM)),
                buildGroup(AccountType.PAYMENT, "Tài khoản Thanh toán Khách hàng (PAYMENT)",
                        NormalBalance.CREDIT, itemsByType.get(AccountType.PAYMENT)),
                buildGroup(AccountType.SAVINGS, "Tài khoản Tiết kiệm Khách hàng (SAVINGS)",
                        NormalBalance.CREDIT, itemsByType.get(AccountType.SAVINGS))
        );

        BigDecimal systemAssetExpenseBalance = groups.get(0).getGroupComputedBalance();
        BigDecimal customerLiabilityBalance = groups.get(1).getGroupComputedBalance()
                .add(groups.get(2).getGroupComputedBalance())
                .setScale(4, RoundingMode.HALF_UP);

        return ReconciliationReport.builder()
                .checkedAt(Instant.now())
                .systemTotalDebit(sysDebit)
                .systemTotalCredit(sysCredit)
                .totalSystemAssetExpenseBalance(systemAssetExpenseBalance)
                .totalCustomerLiabilityBalance(customerLiabilityBalance)
                .systemBalanced(sysBalanced && systemAssetExpenseBalance.compareTo(customerLiabilityBalance) == 0)
                .totalAccountsChecked(allItems.size())
                .mismatchedAccountsCount(totalMismatches)
                .healthy(sysBalanced && totalMismatches == 0
                        && systemAssetExpenseBalance.compareTo(customerLiabilityBalance) == 0)
                .groups(groups)
                .accounts(allItems)
                .build();
    }

    private AccountGroupReconciliation buildGroup(AccountType type,
                                                  String label,
                                                  NormalBalance normalBalance,
                                                  List<AccountReconciliationItem> list) {
        BigDecimal grpDebit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal grpCredit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal grpStored = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal grpComputed = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        int mismatches = 0;

        for (AccountReconciliationItem item : list) {
            grpDebit = grpDebit.add(item.getTotalDebit());
            grpCredit = grpCredit.add(item.getTotalCredit());
            grpStored = grpStored.add(item.getStoredBalance());
            grpComputed = grpComputed.add(item.getComputedLedgerBalance());
            if (!item.isMatched()) {
                mismatches++;
            }
        }

        return AccountGroupReconciliation.builder()
                .accountType(type)
                .groupLabel(label)
                .normalBalance(normalBalance)
                .accountCount(list.size())
                .mismatchedCount(mismatches)
                .groupTotalDebit(grpDebit)
                .groupTotalCredit(grpCredit)
                .groupStoredBalance(grpStored)
                .groupComputedBalance(grpComputed)
                .matched(mismatches == 0 && grpStored.compareTo(grpComputed) == 0)
                .accounts(list)
                .build();
    }
}
