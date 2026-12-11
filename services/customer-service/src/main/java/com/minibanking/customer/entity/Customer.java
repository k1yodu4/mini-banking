package com.minibanking.customer.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "customers", schema = "customer", indexes = {
        @Index(name = "idx_cust_user_id", columnList = "user_id", unique = true),
        @Index(name = "idx_cust_national_id", columnList = "national_id", unique = true),
        @Index(name = "idx_cust_code", columnList = "customer_code", unique = true)
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Customer {
    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    @Column(name = "customer_code", nullable = false, unique = true, length = 30)
    private String customerCode;

    @Column(name = "national_id", nullable = false, unique = true, length = 20)
    private String nationalId;

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(length = 20)
    private String phone;

    @Column(length = 120)
    private String email;

    @Column(length = 300)
    private String address;

    @Column(name = "kyc_status", nullable = false, length = 20)
    private String kycStatus; // VERIFIED, PENDING

    @Column(name = "face_match_score")
    private Double faceMatchScore;

    @Column(name = "liveness_actions", length = 150)
    private String livenessActions;

    @Column(name = "kyc_verified_at")
    private Instant kycVerifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (kycStatus == null) {
            kycStatus = "VERIFIED";
        }
        if (customerCode == null) {
            customerCode = "CIF" + (System.currentTimeMillis() % 1_000_000_000L);
        }
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
