package io.github.gurmilansdev.bankingsim.audit.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.stream.Collectors;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inserts audit entries. The table accepts nothing else from the application: no update, no delete
 * (INV-16, enforced by the privileges of migration V5).
 *
 * <p>What the caller does not pass is read from where it already is: the request identifier from the
 * logging context, the address and the user agent from the current request, the roles from the
 * authentication of the request, and only if that authentication is the actor's.
 */
@Service
class AuditLogService implements AuditLog {

    // The key under which the platform's request filter publishes the request identifier.
    private static final String REQUEST_ID_KEY = "requestId";

    private static final String ROLE_PREFIX = "ROLE_";

    private static final int USER_AGENT_LIMIT = 256;

    private final JdbcClient jdbc;

    private final JsonMapper json;

    private final Clock clock;

    private final TransactionTemplate mandatory;

    private final TransactionTemplate ownTransaction;

    AuditLogService(JdbcClient jdbc, JsonMapper json, Clock clock, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.mandatory = new TransactionTemplate(transactionManager);
        this.mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
        this.ownTransaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void record(AuditEvent event) {
        mandatory.executeWithoutResult(status -> insert(event));
    }

    @Override
    public void recordOnItsOwn(AuditEvent event) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // REQUIRES_NEW would hide the mistake, at the price of a second connection while the first
            // one holds its locks (ADR-0012). Refusing makes the wrong call site visible in a test.
            throw new IllegalStateException("recordOnItsOwn called inside a transaction: use record, or call it after the rollback");
        }
        ownTransaction.executeWithoutResult(status -> insert(event));
    }

    private void insert(AuditEvent event) {
        HttpServletRequest request = currentRequest();
        jdbc.sql("""
                INSERT INTO audit.audit_event (occurred_at, actor_user_id, actor_roles, action, target_type, target_id,
                                               outcome, request_id, ip, user_agent, details)
                VALUES (:occurredAt, :actor, :roles, :action, :targetType, :targetId,
                        :outcome, :requestId, :ip, :userAgent, CAST(:details AS jsonb))""")
                .param("occurredAt", Timestamp.from(clock.instant()))
                .param("actor", event.actorUserId())
                .param("roles", rolesOf(event))
                .param("action", event.action())
                .param("targetType", event.targetType())
                .param("targetId", event.targetId())
                .param("outcome", event.outcome().name())
                .param("requestId", MDC.get(REQUEST_ID_KEY))
                .param("ip", request == null ? null : request.getRemoteAddr())
                .param("userAgent", request == null ? null : truncated(request.getHeader("User-Agent")))
                .param("details", json.writeValueAsString(event.details()))
                .update();
    }

    /** The roles of the request's authentication, when it is the actor who is authenticated. */
    private static @Nullable String rolesOf(AuditEvent event) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (event.actorUserId() == null || authentication == null
                || !event.actorUserId().toString().equals(authentication.getName())) {
            return null;
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith(ROLE_PREFIX))
                .map(authority -> authority.substring(ROLE_PREFIX.length()))
                .sorted()
                .collect(Collectors.joining(","));
    }

    private static @Nullable HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private static @Nullable String truncated(@Nullable String value) {
        return (value == null || value.length() <= USER_AGENT_LIMIT) ? value : value.substring(0, USER_AGENT_LIMIT);
    }
}
