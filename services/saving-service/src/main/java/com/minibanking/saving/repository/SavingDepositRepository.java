package com.minibanking.saving.repository;

import com.minibanking.saving.entity.SavingDeposit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavingDepositRepository extends JpaRepository<SavingDeposit, UUID> {
    List<SavingDeposit> findByUserIdOrderByCreatedAtDesc(UUID userId);
    List<SavingDeposit> findAllByOrderByCreatedAtDesc();
    Optional<SavingDeposit> findByOpenIdempotencyKey(String openIdempotencyKey);
}
