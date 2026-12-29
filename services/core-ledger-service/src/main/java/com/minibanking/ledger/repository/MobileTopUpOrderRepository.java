package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.MobileTopUpOrder;
import com.minibanking.ledger.entity.MobileTopUpStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MobileTopUpOrderRepository extends JpaRepository<MobileTopUpOrder, UUID> {

    Optional<MobileTopUpOrder> findByIdempotencyKey(String idempotencyKey);

    Optional<MobileTopUpOrder> findByOrderCode(String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM MobileTopUpOrder o WHERE o.orderCode = :orderCode")
    Optional<MobileTopUpOrder> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    List<MobileTopUpOrder> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<MobileTopUpOrder> findAllByOrderByCreatedAtDesc();

    List<MobileTopUpOrder> findByStatusOrderByCreatedAtDesc(MobileTopUpStatus status);
}
