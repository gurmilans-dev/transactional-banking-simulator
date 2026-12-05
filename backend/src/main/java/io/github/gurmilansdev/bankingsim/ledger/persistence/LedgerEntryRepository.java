package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.domain.LedgerEntry;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /** The date of the latest entry of an account; null if it has none. Read under the account lock. */
    @Query("select max(e.postedAt) from LedgerEntry e where e.accountId = :accountId")
    @Nullable Instant findLastPostedAt(@Param("accountId") UUID accountId);
}
