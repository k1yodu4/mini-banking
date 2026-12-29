package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.TopUpUnmatchedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TopUpUnmatchedEventRepository extends JpaRepository<TopUpUnmatchedEvent, UUID> {

    boolean existsByWebhookEventId(String webhookEventId);

    List<TopUpUnmatchedEvent> findAllByOrderByReceivedAtDesc();

    List<TopUpUnmatchedEvent> findByStatusOrderByReceivedAtDesc(String status);
}
