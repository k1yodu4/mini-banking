package com.minibanking.ledger.repository;

import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.entity.AccountStatus;
import com.minibanking.ledger.entity.AccountType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    Optional<Account> findByAccountNumber(String accountNumber);

    @Query("SELECT a.id FROM Account a WHERE a.accountNumber = :accountNumber")
    Optional<Long> findIdByAccountNumber(@Param("accountNumber") String accountNumber);

    List<Account> findByUserIdOrderByIdAsc(UUID userId);

    List<Account> findByUserIdAndStatusNotOrderByIdAsc(UUID userId, AccountStatus excludedStatus);

    List<Account> findByStatusNotOrderByIdAsc(AccountStatus excludedStatus);

    List<Account> findByAccountTypeNotAndStatusNotOrderByIdDesc(AccountType excludedType, AccountStatus excludedStatus);

    List<Account> findAllByOrderByIdAsc();

    boolean existsByAccountNumber(String accountNumber);

    boolean existsByCustomerIdAndAccountTypeAndStatusIn(
            UUID customerId, AccountType accountType, Collection<AccountStatus> statuses);
}
