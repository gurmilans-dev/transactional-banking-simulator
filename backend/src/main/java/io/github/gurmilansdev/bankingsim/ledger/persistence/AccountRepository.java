package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.AccountType;
import io.github.gurmilansdev.bankingsim.ledger.domain.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /** Loads the account and locks its row: {@code SELECT … FOR UPDATE} (domain model §8.2, rule 5). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(UUID id);

    @Query("""
            select new io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRef(a.id, a.accountNumber, a.type, a.ownerUserId,
                a.currency, a.acceptsCustomerTransfers)
            from Account a where a.id = :id""")
    Optional<AccountRef> findRefById(UUID id);

    @Query("""
            select new io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRef(a.id, a.accountNumber, a.type, a.ownerUserId,
                a.currency, a.acceptsCustomerTransfers)
            from Account a where a.accountNumber = :accountNumber""")
    Optional<AccountRef> findRefByAccountNumber(String accountNumber);

    @Query("""
            select new io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRef(a.id, a.accountNumber, a.type, a.ownerUserId,
                a.currency, a.acceptsCustomerTransfers)
            from Account a where a.systemCode = :systemCode""")
    Optional<AccountRef> findRefBySystemCode(String systemCode);

    boolean existsByAccountNumber(String accountNumber);

    Optional<Account> findBySystemCode(String systemCode);

    long countByOwnerUserIdAndType(UUID ownerUserId, AccountType type);

    List<Account> findByOwnerUserIdAndTypeOrderByOpenedAtAsc(UUID ownerUserId, AccountType type);
}
