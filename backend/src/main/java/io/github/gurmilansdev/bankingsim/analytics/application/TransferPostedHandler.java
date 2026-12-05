package io.github.gurmilansdev.bankingsim.analytics.application;

import io.github.gurmilansdev.bankingsim.analytics.application.MovementProjector.EntryFact;
import io.github.gurmilansdev.bankingsim.ledger.TransferPosted;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxEvent;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxHandler;
import org.springframework.stereotype.Component;

/**
 * The consumer that keeps the projection up to date: for each posted transfer, one row per entry on a
 * customer account. It runs in the transaction of its delivery; applying the same event twice inserts
 * nothing, because the entry identifier is the key of the row.
 */
@Component
class TransferPostedHandler implements OutboxHandler {

    static final String NAME = "analytics.movements";

    private final MovementProjector projector;

    TransferPostedHandler(MovementProjector projector) {
        this.projector = projector;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String eventType() {
        return TransferPosted.EVENT_TYPE;
    }

    @Override
    public void handle(OutboxEvent event) {
        TransferPosted transfer = event.payload(TransferPosted.class);
        for (TransferPosted.Entry entry : transfer.entries()) {
            boolean onSource = entry.accountId().equals(transfer.source().accountId());
            TransferPosted.Party own = onSource ? transfer.source() : transfer.destination();
            TransferPosted.Party other = onSource ? transfer.destination() : transfer.source();
            projector.project(new EntryFact(entry.entryId(), entry.accountId(), own.ownerUserId(), other.ownerUserId(),
                    transfer.transferId(), transfer.type(), entry.direction(), transfer.amountMinor(), transfer.currency(),
                    transfer.category(), transfer.reversesTransferId(), transfer.postedAt()));
        }
    }
}
