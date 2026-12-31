package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.CardPurchaseOrder;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardPurchaseOrderRepository extends JpaRepository<CardPurchaseOrder, UUID> {

    Optional<CardPurchaseOrder> findByIdempotencyKey(String idempotencyKey);

    Optional<CardPurchaseOrder> findByRequestId(String requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM CardPurchaseOrder o WHERE o.requestId = :requestId")
    Optional<CardPurchaseOrder> findByRequestIdForUpdate(@Param("requestId") String requestId);

    List<CardPurchaseOrder> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
