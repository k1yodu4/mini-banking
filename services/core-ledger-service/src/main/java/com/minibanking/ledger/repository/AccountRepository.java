package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.entity.AccountType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    Optional<Account> findByAccountNumber(String accountNumber);

    List<Account> findByUserIdOrderByIdAsc(UUID userId);

    List<Account> findByAccountTypeNotOrderByIdDesc(AccountType excludedType);

    List<Account> findAllByOrderByIdAsc();

    boolean existsByAccountNumber(String accountNumber);
}
