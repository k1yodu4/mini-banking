package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.TopUpOrder;
import com.minibanking.ledger.entity.TopUpStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TopUpOrderRepository extends JpaRepository<TopUpOrder, UUID> {

    Optional<TopUpOrder> findByOrderCode(String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM TopUpOrder o WHERE o.orderCode = :orderCode")
    Optional<TopUpOrder> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    boolean existsByWebhookEventId(String webhookEventId);

    List<TopUpOrder> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<TopUpOrder> findAllByOrderByCreatedAtDesc();

    List<TopUpOrder> findByStatusOrderByCreatedAtDesc(TopUpStatus status);

    List<TopUpOrder> findByStatusAndExpiresAtBefore(TopUpStatus status, Instant cutoff);

    @Query("SELECT COALESCE(SUM(o.amount), 0) FROM TopUpOrder o " +
           "WHERE o.userId = :userId AND o.createdAt >= :startOfDay AND o.status IN :statuses")
    BigDecimal sumAmountByUserSinceAndStatuses(
            @Param("userId") UUID userId,
            @Param("startOfDay") Instant startOfDay,
            @Param("statuses") Collection<TopUpStatus> statuses
    );
}
