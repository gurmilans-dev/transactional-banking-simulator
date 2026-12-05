package io.github.gurmilansdev.bankingsim.ledger.web;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.Party;
import io.github.gurmilansdev.bankingsim.platform.directory.AccountHolders;
import org.springframework.stereotype.Component;

/**
 * The names of the parties of one response (DI-33), resolved with a single call to the directory,
 * however many parties there are: a page of movements costs one query, not one per row.
 *
 * <p>The caller is always the authenticated user: whether a name is shown in full is decided by the
 * directory from that identity, never from anything in the request.
 */
@Component
class PartyNames {

    private final AccountHolders holders;

    PartyNames(AccountHolders holders) {
        this.holders = holders;
    }

    Resolved of(Collection<Party> parties, UUID caller) {
        Set<UUID> owners = parties.stream().map(Party::ownerUserId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return new Resolved(owners.isEmpty() ? Map.of() : holders.displayNames(owners, caller));
    }

    record Resolved(Map<UUID, String> holderNames) {

        /** A customer account shows its holder; a system account has none and shows its own name. */
        String nameOf(Party party) {
            UUID owner = party.ownerUserId();
            return owner == null ? party.displayName() : holderNames.getOrDefault(owner, AccountHolders.UNKNOWN_HOLDER);
        }
    }
}
