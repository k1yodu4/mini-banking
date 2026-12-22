package com.minibanking.customer.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "kyc_media_assets", schema = "customer", uniqueConstraints = {
        @UniqueConstraint(name = "uk_kyc_media_cust_type", columnNames = {"customer_id", "media_type"})
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KycMediaAsset {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "media_type", nullable = false, length = 40)
    private String mediaType; // CCCD_FRONT, LIVE_SELFIE, LIVENESS_VIDEO

    @Column(name = "content_type", nullable = false, length = 80)
    private String contentType;

    @Column(name = "encrypted_file_path", nullable = true, length = 400)
    private String encryptedFilePath;

    @Column(name = "encrypted_data", columnDefinition = "bytea")
    private byte[] encryptedData;

    @Column(name = "encryption_algorithm", nullable = false, length = 30)
    private String encryptionAlgorithm; // AES-256-GCM

    @Column(name = "sha256_checksum", nullable = false, length = 64)
    private String sha256Checksum;

    @Column(name = "original_size_bytes", nullable = false)
    private long originalSizeBytes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (encryptionAlgorithm == null) {
            encryptionAlgorithm = "AES-256-GCM";
        }
    }
}
