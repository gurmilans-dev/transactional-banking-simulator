package io.github.gurmilansdev.bankingsim.platform.directory;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The names of account holders as a given caller may see them (API specification §10.2, §11.4).
 *
 * <p>Deliberately narrow: from user identifiers to display names, and nothing else. No email, no
 * lookup by name, no listing; and a full name leaves the implementation only for the caller's own
 * identifier. Who the caller is comes from the authenticated principal, never from the request.
 */
public interface AccountHolders {

    /** Shown when a name cannot be given safely: unknown holder, or a name without visible characters. */
    String UNKNOWN_HOLDER = "***";

    /**
     * The display names of {@code holderIds}, in one query: the full name for {@code callerId}, the
     * masked name ("Mario R.") for everyone else. An unknown identifier has no entry in the result.
     */
    Map<UUID, String> displayNames(Set<UUID> holderIds, UUID callerId);
}
