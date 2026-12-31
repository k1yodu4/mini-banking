package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.CardExchangeOrder;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardExchangeOrderRepository extends JpaRepository<CardExchangeOrder, UUID> {

    Optional<CardExchangeOrder> findByRequestId(String requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM CardExchangeOrder o WHERE o.requestId = :requestId")
    Optional<CardExchangeOrder> findByRequestIdForUpdate(@Param("requestId") String requestId);

    List<CardExchangeOrder> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
