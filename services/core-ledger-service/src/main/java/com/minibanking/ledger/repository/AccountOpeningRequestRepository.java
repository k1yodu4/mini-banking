package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.AccountOpeningRequest;
import com.minibanking.ledger.entity.AccountType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountOpeningRequestRepository extends JpaRepository<AccountOpeningRequest, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AccountOpeningRequest r WHERE r.id = :id")
    Optional<AccountOpeningRequest> findByIdForUpdate(@Param("id") Long id);

    List<AccountOpeningRequest> findByStatusOrderByRequestedAtAsc(String status);

    List<AccountOpeningRequest> findAllByOrderByRequestedAtDesc();

    List<AccountOpeningRequest> findByUserIdOrderByRequestedAtDesc(UUID userId);

    boolean existsByCustomerIdAndRequestedAccountTypeAndStatus(
            UUID customerId, AccountType requestedAccountType, String status);
}
