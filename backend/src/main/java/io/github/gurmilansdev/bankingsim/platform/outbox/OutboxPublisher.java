package io.github.gurmilansdev.bankingsim.platform.outbox;

import java.util.UUID;

/**
 * Publishes events through the transactional outbox (ADR-0007).
 */
public interface OutboxPublisher {

    /**
     * Stores the event, and one delivery for each handler registered for its type, <strong>in the
     * caller's transaction</strong>, which must be active: the event is committed with the fact it
     * describes, or rolled back with it (INV-17). Nothing is sent now; the worker delivers later.
     *
     * @param eventType the stable name of the kind of event, such as {@code TransferPosted}
     * @param schemaVersion the version of the payload's schema, from 1
     * @param aggregateType the kind of thing the event is about, such as {@code TRANSFER}
     * @param aggregateId its identifier
     * @param payload the content, serialized to JSON; its shape is a contract with the consumers (DI-22)
     * @return the identifier of the stored event
     * @throws org.springframework.transaction.IllegalTransactionStateException without an active transaction
     */
    UUID publish(String eventType, int schemaVersion, String aggregateType, UUID aggregateId, Object payload);
}
