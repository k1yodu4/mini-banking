package com.minibanking.auth.repository;

import com.minibanking.auth.entity.BackupCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BackupCodeRepository extends JpaRepository<BackupCode, UUID> {
    Optional<BackupCode> findByUserIdAndCodeHashAndUsedFalse(UUID userId, String codeHash);
    long countByUserIdAndUsedFalse(UUID userId);
    List<BackupCode> findByUserId(UUID userId);

    @Modifying
    @Query("DELETE FROM BackupCode b WHERE b.userId = :userId")
    void deleteAllByUserId(@Param("userId") UUID userId);
}
