package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.AdjustmentRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AdjustmentRequestRepository extends JpaRepository<AdjustmentRequest, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM AdjustmentRequest a WHERE a.id = :id")
    Optional<AdjustmentRequest> findByIdForUpdate(@Param("id") Long id);

    List<AdjustmentRequest> findAllByOrderByCreatedAtDesc();

    List<AdjustmentRequest> findByStatusOrderByCreatedAtDesc(String status);
}
