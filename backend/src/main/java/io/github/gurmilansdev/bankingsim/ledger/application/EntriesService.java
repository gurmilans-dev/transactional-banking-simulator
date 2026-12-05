package io.github.gurmilansdev.bankingsim.ledger.application;

import java.util.List;

import io.github.gurmilansdev.bankingsim.ledger.LedgerEntriesApi;
import io.github.gurmilansdev.bankingsim.ledger.PostedEntry;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries;
import org.springframework.stereotype.Service;

/** The ledger's entries for the modules that derive something from them (DI-27). */
@Service
class EntriesService implements LedgerEntriesApi {

    private static final int MAX_BLOCK = 5_000;

    private final LedgerReadQueries reads;

    EntriesService(LedgerReadQueries reads) {
        this.reads = reads;
    }

    @Override
    public List<PostedEntry> entriesAfter(long afterEntryId, int limit) {
        if (limit < 1 || limit > MAX_BLOCK) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_BLOCK);
        }
        return reads.entriesAfter(afterEntryId, limit);
    }
}
