package com.flowbank.support.modularity.ledger;

import com.flowbank.support.modularity.audit.AuditTrail;
import com.flowbank.support.modularity.platform.web.RequestId;

/**
 * Fixture, ALLOWED: uses the API of {@code audit} and the named interface {@code platform :: web},
 * both declared in the module's allowed dependencies.
 */
public class TransferService {

    private final AuditTrail auditTrail;

    public TransferService(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    public Transfer post(RequestId requestId) {
        auditTrail.record("transfer-posted", requestId);
        return new Transfer(requestId);
    }
}
