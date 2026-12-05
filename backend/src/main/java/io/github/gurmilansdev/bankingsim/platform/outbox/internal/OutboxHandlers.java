package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxHandler;
import org.springframework.stereotype.Component;

/**
 * The registry of consumers: every {@link OutboxHandler} bean of the application. Spring injects them
 * as a list; a handler is registered by existing.
 */
@Component
class OutboxHandlers {

    private static final int NAME_LIMIT = 64;

    private final List<OutboxHandler> handlers;

    OutboxHandlers(List<OutboxHandler> handlers) {
        Set<String> names = new HashSet<>();
        for (OutboxHandler handler : handlers) {
            String name = handler.name();
            if (name.isBlank() || name.length() > NAME_LIMIT) {
                throw new IllegalStateException("Outbox handler name must have 1 to 64 characters: " + name);
            }
            if (!names.add(name)) {
                // Two handlers with one name would share their deliveries: each event applied by only one.
                throw new IllegalStateException("Two outbox handlers are named " + name);
            }
        }
        this.handlers = List.copyOf(handlers);
    }

    List<OutboxHandler> all() {
        return handlers;
    }

    List<OutboxHandler> forEventType(String eventType) {
        return handlers.stream().filter(handler -> handler.eventType().equals(eventType)).toList();
    }

    /** The key of the advisory lock that pauses a handler while what it maintains is rebuilt (DI-27). */
    static String lockKey(String handlerName) {
        return "platform.outbox.handler:" + handlerName;
    }
}
