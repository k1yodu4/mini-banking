package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.Transaction;
import com.minibanking.ledger.entity.TransactionStatus;
import com.minibanking.ledger.entity.TransactionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {
    Optional<Transaction> findByReferenceCode(String referenceCode);

    Optional<Transaction> findFirstBySourceAccountIdAndTypeAndStatusOrderByCreatedAtDesc(
            Long sourceAccountId, TransactionType type, TransactionStatus status);

    @Query("""
        SELECT COUNT(t) > 0 FROM Transaction t
        WHERE t.status = :status
          AND (t.sourceAccountId = :accountId OR t.destinationAccountId = :accountId)
        """)
    boolean existsByAccountAndStatus(@Param("accountId") Long accountId, @Param("status") TransactionStatus status);
}
