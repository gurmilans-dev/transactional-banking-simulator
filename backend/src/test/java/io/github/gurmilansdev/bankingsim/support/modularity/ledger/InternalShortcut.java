package io.github.gurmilansdev.bankingsim.support.modularity.ledger;

import io.github.gurmilansdev.bankingsim.support.modularity.platform.internal.RequestIdGenerator;

/**
 * Fixture, FORBIDDEN: uses an internal class of {@code platform} instead of its named interface.
 * It compiles, because the class is {@code public}: only the architecture check can reject it.
 */
public class InternalShortcut {

    public Transfer post() {
        return new Transfer(RequestIdGenerator.next());
    }
}
