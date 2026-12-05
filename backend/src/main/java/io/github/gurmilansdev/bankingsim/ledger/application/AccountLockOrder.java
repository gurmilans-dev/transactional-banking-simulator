package io.github.gurmilansdev.bankingsim.ledger.application;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/**
 * The single place that decides in which order accounts are locked (ADR-0005, domain model §8.2,
 * rule 3): every code path that locks more than one account asks this component. Two transactions
 * that lock in the same order cannot wait for each other, so crossed transfers A→B and B→A cannot
 * deadlock (RC-02).
 *
 * <p>The order is {@link UUID#compareTo}, which compares the bits as signed longs and differs from
 * PostgreSQL's ordering of uuid values. That is harmless as long as the order is always decided
 * here, in Java, and never with an {@code ORDER BY} in SQL.
 */
@Component
class AccountLockOrder {

    private static final Comparator<UUID> ORDER = Comparator.naturalOrder();

    List<UUID> of(UUID first, UUID second) {
        return Stream.of(first, second).sorted(ORDER).toList();
    }
}
