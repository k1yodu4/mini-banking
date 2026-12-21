package com.minibanking.ledger.service;

import com.minibanking.common.exception.BusinessException;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.LedgerEntryRepository;
import com.minibanking.ledger.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class LedgerPostingEngine {

    public static final String SYSTEM_CASH_VAULT_NUMBER = "100000000001";
    public static final String SYSTEM_INTEREST_EXPENSE_NUMBER = "100000000002";

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final EntityManager entityManager;

    @Autowired
    public LedgerPostingEngine(AccountRepository accountRepository,
                               TransactionRepository transactionRepository,
                               LedgerEntryRepository ledgerEntryRepository,
                               EntityManager entityManager) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.entityManager = entityManager;
    }

    public LedgerPostingEngine(AccountRepository accountRepository,
                               TransactionRepository transactionRepository,
                               LedgerEntryRepository ledgerEntryRepository) {
        this(accountRepository, transactionRepository, ledgerEntryRepository, null);
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class PostingLeg {
        private Long accountId;
        private EntryType entryType;
        private BigDecimal amount;
        private String description;
    }

    public record PostedResult(Transaction transaction, List<LedgerEntry> entries) {}

    /**
     * Core Double-Entry Posting Engine (FR-12, NFR 2.1, NFR 2.2, NFR 2.4, Issue 3).
     * - Locks involved accounts strictly in ascending account_id order (SELECT ... FOR UPDATE).
     * - Strictly forbids ANY transaction on FROZEN or CLOSED accounts (Issue 3).
     * - Enforces SUM(DEBIT) == SUM(CREDIT) with >= 2 entries.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PostedResult postDoubleEntry(TransactionType type,
                                        Long primarySourceAccountId,
                                        Long primaryDestinationAccountId,
                                        BigDecimal headlineAmount,
                                        String description,
                                        String idempotencyKey,
                                        String actor,
                                        UUID originalTransactionId,
                                        List<PostingLeg> rawLegs) {
        return postDoubleEntry(
                type,
                primarySourceAccountId,
                primaryDestinationAccountId,
                headlineAmount,
                description,
                idempotencyKey,
                actor,
                originalTransactionId,
                rawLegs,
                false
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PostedResult postDoubleEntry(TransactionType type,
                                        Long primarySourceAccountId,
                                        Long primaryDestinationAccountId,
                                        BigDecimal headlineAmount,
                                        String description,
                                        String idempotencyKey,
                                        String actor,
                                        UUID originalTransactionId,
                                        List<PostingLeg> rawLegs,
                                        boolean allowFrozenForCompensation) {
        List<PostingLeg> legs = rawLegs.stream()
                .filter(l -> l.getAmount() != null && l.getAmount().compareTo(BigDecimal.ZERO) > 0)
                .toList();

        if (legs.size() < 2) {
            throw BusinessException.badRequest("INVALID_DOUBLE_ENTRY",
                    "Giao dịch ghi kép bắt buộc phải có ít nhất 2 bút toán (1 Nợ, 1 Có)");
        }

        BigDecimal totalDebit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalCredit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        boolean hasDebit = false;
        boolean hasCredit = false;

        for (PostingLeg leg : legs) {
            BigDecimal scaled = leg.getAmount().setScale(4, RoundingMode.HALF_UP);
            leg.setAmount(scaled);
            if (leg.getEntryType() == EntryType.DEBIT) {
                totalDebit = totalDebit.add(scaled);
                hasDebit = true;
            } else {
                totalCredit = totalCredit.add(scaled);
                hasCredit = true;
            }
        }

        if (!hasDebit || !hasCredit || totalDebit.compareTo(totalCredit) != 0) {
            throw BusinessException.badRequest("UNBALANCED_LEDGER_ENTRIES",
                    String.format("Bút toán không cân bằng: Tổng Nợ (%s) != Tổng Có (%s)", totalDebit, totalCredit));
        }

        // NFR 2.2: Flush pending inserts, then lock & refresh all involved accounts in strictly ascending account_id order
        // so Hibernate L1 Cache can NEVER serve a stale pre-lock Account balance under concurrent transactions!
        if (entityManager != null) {
            entityManager.flush();
        }

        List<Long> sortedAccountIds = legs.stream()
                .map(PostingLeg::getAccountId)
                .distinct()
                .sorted()
                .toList();

        Map<Long, Account> lockedAccounts = new LinkedHashMap<>();
        for (Long accId : sortedAccountIds) {
            Account locked = accountRepository.findByIdForUpdate(accId)
                    .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản ID=" + accId));
            if (entityManager != null && entityManager.contains(locked)) {
                entityManager.refresh(locked, LockModeType.PESSIMISTIC_WRITE);
            }
            lockedAccounts.put(accId, locked);
        }

        Map<PostingLeg, BigDecimal> legBalanceAfter = new IdentityHashMap<>();
        for (PostingLeg leg : legs) {
            Account acc = lockedAccounts.get(leg.getAccountId());
            if (acc.getStatus() == AccountStatus.FROZEN && !allowFrozenForCompensation) {
                throw BusinessException.badRequest("ACCOUNT_FROZEN",
                        "Tài khoản " + acc.getAccountNumber() + " đang bị khóa (FROZEN), không thể giao dịch");
            }
            if (acc.getStatus() == AccountStatus.CLOSED) {
                throw BusinessException.badRequest("ACCOUNT_CLOSED",
                        "Tài khoản " + acc.getAccountNumber() + " đã đóng (CLOSED), không thể thực hiện giao dịch");
            }

            BigDecimal current = acc.getBalance().setScale(4, RoundingMode.HALF_UP);
            BigDecimal updated;
            if (acc.getNormalBalance() == NormalBalance.CREDIT) {
                updated = (leg.getEntryType() == EntryType.CREDIT)
                        ? current.add(leg.getAmount())
                        : current.subtract(leg.getAmount());
                if (updated.compareTo(BigDecimal.ZERO) < 0) {
                    throw BusinessException.badRequest("INSUFFICIENT_BALANCE",
                            "Số dư khả dụng của tài khoản " + acc.getAccountNumber() + " không đủ để thực hiện giao dịch");
                }
            } else {
                updated = (leg.getEntryType() == EntryType.DEBIT)
                        ? current.add(leg.getAmount())
                        : current.subtract(leg.getAmount());
            }

            acc.setBalance(updated);
            legBalanceAfter.put(leg, updated);
        }

        accountRepository.saveAll(lockedAccounts.values());

        Account srcAcc = primarySourceAccountId != null ? lockedAccounts.get(primarySourceAccountId) : null;
        Account dstAcc = primaryDestinationAccountId != null ? lockedAccounts.get(primaryDestinationAccountId) : null;

        String refCode = generateReferenceCode();
        Transaction tx = Transaction.builder()
                .referenceCode(refCode)
                .type(type)
                .status(TransactionStatus.SUCCESS)
                .sourceAccountId(primarySourceAccountId)
                .sourceAccountNumber(srcAcc != null ? srcAcc.getAccountNumber() : null)
                .destinationAccountId(primaryDestinationAccountId)
                .destinationAccountNumber(dstAcc != null ? dstAcc.getAccountNumber() : null)
                .amount(headlineAmount.setScale(4, RoundingMode.HALF_UP))
                .currency("VND")
                .description(description)
                .idempotencyKey(idempotencyKey)
                .originalTransactionId(originalTransactionId)
                .createdBy(actor)
                .build();
        tx = transactionRepository.save(tx);

        List<LedgerEntry> savedEntries = new ArrayList<>(legs.size());
        for (PostingLeg leg : legs) {
            Account acc = lockedAccounts.get(leg.getAccountId());
            LedgerEntry entry = LedgerEntry.builder()
                    .transactionId(tx.getId())
                    .referenceCode(refCode)
                    .accountId(acc.getId())
                    .accountNumber(acc.getAccountNumber())
                    .entryType(leg.getEntryType())
                    .amount(leg.getAmount())
                    .balanceAfter(legBalanceAfter.get(leg))
                    .description(leg.getDescription() != null ? leg.getDescription() : description)
                    .build();
            savedEntries.add(ledgerEntryRepository.save(entry));
        }

        return new PostedResult(tx, savedEntries);
    }

    private String generateReferenceCode() {
        String datePart = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        int rand = ThreadLocalRandom.current().nextInt(100000, 999999);
        return "TXN-" + datePart + "-" + rand + "-" + (System.nanoTime() % 1000);
    }
}
