package io.github.gurmilansdev.bankingsim.ledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.Party;
import io.github.gurmilansdev.bankingsim.platform.directory.AccountHolders;
import org.junit.jupiter.api.Test;

/** One call to the directory per response, whatever the number of parties (no N+1). */
class PartyNamesTest {

    private final List<Set<UUID>> calls = new ArrayList<>();

    private final AccountHolders directory = (holderIds, callerId) -> {
        calls.add(Set.copyOf(holderIds));
        Map<UUID, String> names = new HashMap<>();
        holderIds.forEach(id -> names.put(id, id.equals(callerId) ? "Caller Full" : "Other O."));
        return names;
    };

    private final PartyNames names = new PartyNames(directory);

    @Test
    void aWholePageOfPartiesCostsOneCallWithEachHolderOnce() {
        UUID caller = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        List<Party> page = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            page.add(new Party("FB" + i, "account name", i % 2 == 0 ? caller : other));
        }
        page.add(new Party("FB97000000000001", "World", null));

        PartyNames.Resolved resolved = names.of(page, caller);

        assertThat(calls).containsExactly(Set.of(caller, other));
        assertThat(resolved.nameOf(page.get(0))).isEqualTo("Caller Full");
        assertThat(resolved.nameOf(page.get(1))).isEqualTo("Other O.");
        assertThat(resolved.nameOf(page.getLast())).as("a system account shows its own name").isEqualTo("World");
    }

    @Test
    void onlySystemAccountsNeedNoCallAndAnUnknownHolderIsNeverShownByAccountName() {
        Party world = new Party("FB97000000000001", "World", null);
        assertThat(names.of(List.of(world), UUID.randomUUID()).nameOf(world)).isEqualTo("World");
        assertThat(calls).isEmpty();

        Party orphan = new Party("FB00", "Conto corrente", UUID.randomUUID());
        PartyNames.Resolved none = new PartyNames.Resolved(Map.of());
        assertThat(none.nameOf(orphan)).isEqualTo(AccountHolders.UNKNOWN_HOLDER);
    }
}
