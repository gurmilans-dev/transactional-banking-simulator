package io.github.gurmilansdev.bankingsim.platform.outbox;

/**
 * A consumer of one type of event. A bean of this type is registered by being a bean: the outbox
 * collects them all and creates one delivery per handler for each event of their type.
 *
 * <p>The contract a handler must honour:
 * <ul>
 *   <li><strong>Idempotent.</strong> Delivery is at least once: the same event can arrive again (a
 *       second instance, a rebuild). Applying it twice must change nothing, typically thanks to a
 *       unique constraint on the event or on the row it produces.</li>
 *   <li><strong>No order.</strong> Events may arrive in any order.</li>
 *   <li><strong>Inside the delivery's transaction.</strong> {@link #handle} runs in the transaction that
 *       marks the delivery done: its writes and that mark are committed together, or not at all. It
 *       must not open transactions of its own, nor call anything outside the database.</li>
 *   <li><strong>Tolerant.</strong> It ignores payload fields it does not know (DI-22).</li>
 * </ul>
 */
public interface OutboxHandler {

    /**
     * The stable name of this consumer, at most 64 characters, such as {@code analytics.movements}.
     * It is stored in every delivery: renaming a handler orphans the deliveries of its old name.
     */
    String name();

    /** The type of event this handler receives. */
    String eventType();

    /** Applies the event. An exception rolls the delivery back and schedules a new attempt. */
    void handle(OutboxEvent event);
}
