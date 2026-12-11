package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.ConsumedStepUpToken;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsumedStepUpTokenRepository extends JpaRepository<ConsumedStepUpToken, Long> {
    boolean existsByJti(String jti);
}
