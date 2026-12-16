package com.minibanking.saving.repository;

import com.minibanking.saving.entity.SavingDeposit;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavingDepositRepository extends JpaRepository<SavingDeposit, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM SavingDeposit d WHERE d.id = :id")
    Optional<SavingDeposit> findByIdForUpdate(@Param("id") UUID id);

    List<SavingDeposit> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<SavingDeposit> findAllByOrderByCreatedAtDesc();

    List<SavingDeposit> findByUserIdAndStatusInOrderByCreatedAtDesc(UUID userId, Collection<String> statuses);

    List<SavingDeposit> findByStatusInOrderByCreatedAtDesc(Collection<String> statuses);

    Optional<SavingDeposit> findByOpenIdempotencyKey(String openIdempotencyKey);

    boolean existsByDepositNumber(String depositNumber);

    @Query("""
        SELECT d FROM SavingDeposit d
        WHERE d.sagaStatus = 'OPEN_COMPENSATING'
           OR (d.sagaStatus IN ('OPENING', 'SETTLING') AND (d.updatedAt IS NULL OR d.updatedAt < :cutoff))
        ORDER BY d.createdAt ASC
        """)
    List<SavingDeposit> findStuckSagas(@Param("cutoff") Instant cutoff);
}
