package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxHandler;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxPublisher;
import io.github.gurmilansdev.bankingsim.shared.Uuids;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores an event and its deliveries in the caller's transaction (ADR-0007, INV-17). The propagation
 * is {@code MANDATORY}: publishing outside a transaction would create an event for a fact that is not
 * committed with it, which is exactly what the outbox exists to prevent.
 */
@Service
class OutboxPublisherService implements OutboxPublisher {

    private static final String REQUEST_ID_KEY = "requestId";

    private final JdbcClient jdbc;

    private final JsonMapper json;

    private final Clock clock;

    private final OutboxHandlers handlers;

    private final TransactionTemplate mandatory;

    OutboxPublisherService(JdbcClient jdbc, JsonMapper json, Clock clock, OutboxHandlers handlers,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.handlers = handlers;
        this.mandatory = new TransactionTemplate(transactionManager);
        this.mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    @Override
    public UUID publish(String eventType, int schemaVersion, String aggregateType, UUID aggregateId, Object payload) {
        Instant now = clock.instant();
        UUID eventId = Uuids.v7(now);
        String body = json.writeValueAsString(payload);
        mandatory.executeWithoutResult(status -> {
            jdbc.sql("""
                    INSERT INTO platform.outbox_event (id, event_type, schema_version, aggregate_type, aggregate_id,
                                                       payload, occurred_at, request_id)
                    VALUES (:id, :type, :version, :aggregateType, :aggregateId, CAST(:payload AS jsonb), :now, :requestId)""")
                    .param("id", eventId).param("type", eventType).param("version", schemaVersion)
                    .param("aggregateType", aggregateType).param("aggregateId", aggregateId)
                    .param("payload", body).param("now", Timestamp.from(now))
                    .param("requestId", MDC.get(REQUEST_ID_KEY))
                    .update();
            // One delivery per consumer registered for this type: a slow or failing consumer does not
            // hold the others back on the same event.
            for (OutboxHandler handler : handlers.forEventType(eventType)) {
                jdbc.sql("""
                        INSERT INTO platform.outbox_delivery (event_id, handler, next_attempt_at)
                        VALUES (:event, :handler, :now)""")
                        .param("event", eventId).param("handler", handler.name()).param("now", Timestamp.from(now))
                        .update();
            }
        });
        return eventId;
    }
}
