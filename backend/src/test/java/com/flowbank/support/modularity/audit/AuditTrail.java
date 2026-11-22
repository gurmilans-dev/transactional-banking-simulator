package com.flowbank.support.modularity.audit;

import com.flowbank.support.modularity.platform.web.RequestId;

/** Fixture: public API of the module (its root package). Uses {@code platform :: web}: allowed. */
public interface AuditTrail {

    void record(String action, RequestId requestId);
}
