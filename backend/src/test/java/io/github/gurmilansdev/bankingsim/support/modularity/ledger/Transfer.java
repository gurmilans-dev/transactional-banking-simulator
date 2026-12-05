package io.github.gurmilansdev.bankingsim.support.modularity.ledger;

import io.github.gurmilansdev.bankingsim.support.modularity.platform.web.RequestId;

/** Fixture: public API of the module. Uses {@code platform :: web}: allowed. */
public record Transfer(RequestId requestId) {
}
