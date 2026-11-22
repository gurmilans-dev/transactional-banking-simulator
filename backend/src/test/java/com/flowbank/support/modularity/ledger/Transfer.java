package com.flowbank.support.modularity.ledger;

import com.flowbank.support.modularity.platform.web.RequestId;

/** Fixture: public API of the module. Uses {@code platform :: web}: allowed. */
public record Transfer(RequestId requestId) {
}
