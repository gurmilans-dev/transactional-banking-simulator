package com.flowbank.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.flowbank.platform.outbox.OutboxEvent;
import com.flowbank.platform.outbox.OutboxHandler;

/**
 * A consumer of the outbox for the tests: it records what it receives and does what a test tells it
 * to (fail, wait). It is part of the single test context, registered like any real handler, and
 * consumes only the events of type {@link #EVENT_TYPE}, which only tests publish.
 *
 * <p>A test that changes its behaviour calls {@link #reset()} afterwards.
 */
public final class RecordingOutboxHandler implements OutboxHandler {

    public static final String NAME = "test.recording";

    public static final String EVENT_TYPE = "TestHappened";

    private static final Consumer<OutboxEvent> NOTHING = event -> {
    };

    private final List<OutboxEvent> received = new CopyOnWriteArrayList<>();

    // volatile: the test thread sets it, a worker thread reads it.
    private volatile Consumer<OutboxEvent> behaviour = NOTHING;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public void handle(OutboxEvent event) {
        behaviour.accept(event);
        received.add(event);
    }

    /** What to do with each event before recording it: throwing makes the delivery fail. */
    public void behave(Consumer<OutboxEvent> behaviour) {
        this.behaviour = behaviour;
    }

    public void reset() {
        behaviour = NOTHING;
        received.clear();
    }

    /** Every event handled without failing, in order; an event delivered twice appears twice. */
    public List<OutboxEvent> received() {
        return List.copyOf(received);
    }
}
