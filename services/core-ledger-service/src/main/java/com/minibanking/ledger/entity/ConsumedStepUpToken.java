package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "consumed_step_up_tokens", schema = "ledger", uniqueConstraints = {
        @UniqueConstraint(name = "uk_consumed_step_up_jti", columnNames = {"jti"})
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsumedStepUpToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 80)
    private String jti;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 40)
    private String scope;

    @Column(name = "consumed_at", nullable = false, updatable = false)
    private Instant consumedAt;

    @PrePersist
    public void prePersist() {
        if (consumedAt == null) {
            consumedAt = Instant.now();
        }
    }
}
