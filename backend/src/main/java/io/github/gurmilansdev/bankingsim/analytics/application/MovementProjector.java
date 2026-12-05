package io.github.gurmilansdev.bankingsim.analytics.application;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.analytics.persistence.MovementStore;
import io.github.gurmilansdev.bankingsim.analytics.persistence.MovementStore.Movement;
import io.github.gurmilansdev.bankingsim.platform.time.BusinessCalendar;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Turns a ledger entry into a row of the projection. One function for both sources, the events and
 * the rebuild from the ledger: that is what makes a rebuilt projection equal to the one built
 * incrementally (DI-27).
 *
 * <ul>
 *   <li>An entry on a system account is nobody's movement: skipped.</li>
 *   <li>A transfer between two accounts of the same user is {@code internal}: reports leave it out
 *       (FR-AN-03).</li>
 *   <li>A reversal is the movement it reverses, with the opposite sign, booked in the month of the
 *       reversal and in the category of the original (DI-28): a refunded payment lowers the spending
 *       of its category instead of showing up as income.</li>
 * </ul>
 */
@Component
class MovementProjector {

    private static final String REVERSAL = "REVERSAL";

    private final MovementStore movements;

    MovementProjector(MovementStore movements) {
        this.movements = movements;
    }

    /**
     * A ledger entry with what the projection needs, whichever way it arrived.
     *
     * @param ownerUserId the owner of the entry's account; null for a system account
     * @param counterpartyOwnerUserId the owner of the account on the other side
     */
    record EntryFact(long entryId, UUID accountId, @Nullable UUID ownerUserId, @Nullable UUID counterpartyOwnerUserId,
            UUID transferId, String transferType, String direction, long amountMinor, String currency,
            @Nullable String category, @Nullable UUID reversesTransferId, Instant postedAt) {
    }

    /** Projects the entry; returns whether a row was written (false: not a customer's, or already there). */
    boolean project(EntryFact entry) {
        if (entry.ownerUserId() == null) {
            return false;
        }
        boolean internal = entry.ownerUserId().equals(entry.counterpartyOwnerUserId());
        String direction = entry.direction();
        long amount = entry.amountMinor();
        String category = entry.category();

        if (REVERSAL.equals(entry.transferType()) && entry.reversesTransferId() != null) {
            // Events carry no order: the reversal may arrive before the movement it reverses. Failing
            // makes the outbox try again later, when the original will be there.
            Movement original = movements.find(entry.reversesTransferId(), entry.accountId())
                    .orElseThrow(() -> new OriginalNotProjectedYet(entry.reversesTransferId()));
            direction = original.direction();
            amount = -entry.amountMinor();
            category = original.category();
            internal = original.internal();
        }
        return movements.insertIfAbsent(new Movement(entry.entryId(), entry.ownerUserId(), entry.accountId(),
                entry.transferId(), direction, amount, entry.currency(), category, internal, entry.postedAt(),
                BusinessCalendar.dayOf(entry.postedAt())));
    }

    /** The movement a reversal refers to is not in the projection yet: a reason to retry, not a defect. */
    static final class OriginalNotProjectedYet extends RuntimeException {

        private static final long serialVersionUID = 1L;

        OriginalNotProjectedYet(UUID transferId) {
            super("The movement of transfer " + transferId + " is not projected yet");
        }
    }
}
