package io.github.gurmilansdev.bankingsim.identity.application;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore;
import io.github.gurmilansdev.bankingsim.platform.directory.AccountHolders;
import org.springframework.stereotype.Service;

/**
 * The directory port for the ledger (DI-33). The masking happens here, in the module that owns the
 * personal data: someone else's full name never leaves identity.
 */
@Service
class AccountHoldersService implements AccountHolders {

    private final UserStore users;

    AccountHoldersService(UserStore users) {
        this.users = users;
    }

    @Override
    public Map<UUID, String> displayNames(Set<UUID> holderIds, UUID callerId) {
        if (holderIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> names = new HashMap<>();
        users.fullNamesOf(holderIds).forEach((id, fullName) -> names.put(id,
                id.equals(callerId) ? HolderNameMasking.full(fullName) : HolderNameMasking.masked(fullName)));
        return names;
    }
}
