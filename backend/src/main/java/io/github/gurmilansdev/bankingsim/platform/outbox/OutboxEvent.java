package io.github.gurmilansdev.bankingsim.platform.outbox;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * An event as a handler receives it.
 *
 * @param id the identifier of the event: the same on every delivery of it, so a handler can use it
 *        to recognise an event it has already applied
 * @param payloadJson the content, as it was published
 */
public record OutboxEvent(UUID id, String eventType, int schemaVersion, String aggregateType, UUID aggregateId,
        String payloadJson, Instant occurredAt, @Nullable String requestId) {

    // Not the application's mapper, which refuses unknown properties in requests: a consumer must
    // keep working when a newer producer adds a field to the same schema version (DI-22).
    private static final JsonMapper TOLERANT = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** The payload read as {@code type}, ignoring the fields that type does not declare. */
    public <T> T payload(Class<T> type) {
        return TOLERANT.readValue(payloadJson, type);
    }
}
