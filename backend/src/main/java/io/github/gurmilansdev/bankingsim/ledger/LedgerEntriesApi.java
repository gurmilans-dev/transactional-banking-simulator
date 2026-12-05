package io.github.gurmilansdev.bankingsim.ledger;

import java.util.List;

/**
 * Reading the ledger's entries from another module (DI-27, option a). A module never reads the
 * ledger's tables: it asks here, block by block, and gets facts with no names.
 */
public interface LedgerEntriesApi {

    /**
     * The entries with an identifier greater than {@code afterEntryId}, in ascending order of
     * identifier, at most {@code limit}. Entries are never changed nor deleted, so walking them from
     * zero in blocks reads each one once; one committed out of order behind the walk is not lost to a
     * projection, which also receives its event.
     */
    List<PostedEntry> entriesAfter(long afterEntryId, int limit);
}
