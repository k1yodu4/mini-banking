package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.EntryType;
import com.minibanking.ledger.entity.LedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByTransactionIdOrderByIdAsc(UUID transactionId);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM LedgerEntry e WHERE e.entryType = :entryType")
    BigDecimal sumByEntryType(@Param("entryType") EntryType entryType);

    @Query("SELECT e.accountId, e.entryType, COALESCE(SUM(e.amount), 0) FROM LedgerEntry e GROUP BY e.accountId, e.entryType")
    List<Object[]> sumGroupedByAccountAndEntryType();

    @Query("""
        SELECT e.entryType, COALESCE(SUM(e.amount), 0)
        FROM LedgerEntry e
        WHERE e.accountId = :accountId AND e.createdAt < :beforeInstant
        GROUP BY e.entryType
        """)
    List<Object[]> sumAccountEntriesBefore(@Param("accountId") Long accountId,
                                           @Param("beforeInstant") Instant beforeInstant);

    @Query("""
        SELECT e FROM LedgerEntry e
        WHERE e.accountId = :accountId
          AND e.createdAt >= :fromInstant
          AND e.createdAt < :toInstant
        ORDER BY e.createdAt ASC, e.id ASC
        """)
    List<LedgerEntry> findStatementEntries(@Param("accountId") Long accountId,
                                           @Param("fromInstant") Instant fromInstant,
                                           @Param("toInstant") Instant toInstant);
}
