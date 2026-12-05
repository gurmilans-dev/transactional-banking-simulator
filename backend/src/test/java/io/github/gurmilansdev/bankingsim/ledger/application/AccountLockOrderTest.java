package io.github.gurmilansdev.bankingsim.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class AccountLockOrderTest {

    private final AccountLockOrder order = new AccountLockOrder();

    @Test
    void bothDirectionsOfATransferLockTheAccountsInTheSameOrder() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        // A→B and B→A must lock the same account first, or they could wait for each other (RC-02).
        assertThat(order.of(a, b)).isEqualTo(order.of(b, a));
    }

    @Test
    void theOrderIsTheJavaOrderOfUuidsNotTheTextualOne() {
        UUID high = UUID.fromString("80000000-0000-7000-8000-000000000000"); // negative as a signed long
        UUID low = UUID.fromString("10000000-0000-7000-8000-000000000000");

        // UUID.compareTo compares signed longs: "8…" sorts before "1…", unlike PostgreSQL and strings.
        assertThat(order.of(low, high)).containsExactly(high, low);
    }
}
