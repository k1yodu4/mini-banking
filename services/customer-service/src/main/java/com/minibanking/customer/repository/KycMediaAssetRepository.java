package com.minibanking.customer.repository;

import com.minibanking.customer.entity.KycMediaAsset;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface KycMediaAssetRepository extends JpaRepository<KycMediaAsset, UUID> {
    List<KycMediaAsset> findByCustomerId(UUID customerId);
    Optional<KycMediaAsset> findByCustomerIdAndMediaType(UUID customerId, String mediaType);
    boolean existsByCustomerId(UUID customerId);
}
