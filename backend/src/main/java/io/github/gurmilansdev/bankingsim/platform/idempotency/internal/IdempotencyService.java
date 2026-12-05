package io.github.gurmilansdev.bankingsim.platform.idempotency.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import io.github.gurmilansdev.bankingsim.platform.idempotency.Idempotency;
import io.github.gurmilansdev.bankingsim.platform.web.ApiFormat;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The idempotency mechanism (domain model §10.2): explicit, inside the transaction of the use case.
 * An HTTP filter could not do it, because it runs outside that transaction.
 */
@Service
class IdempotencyService implements Idempotency {

    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

    private static final Duration RETENTION = Duration.ofHours(24);

    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final JdbcClient jdbc;

    private final JsonMapper json;

    // Canonical form of a request: properties in alphabetical order, map entries sorted. Spaces and
    // the order of the fields in the original JSON body do not count (specification §8.2, rule 5).
    private final JsonMapper canonical = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final Clock clock;

    private final TransactionTemplate transaction;

    // The operation label is one of the names the callers define in code ("transfers.create"), never a key.
    private final MeterRegistry meters;

    IdempotencyService(JdbcClient jdbc, JsonMapper json, Clock clock, MeterRegistry meters,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.meters = meters;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public Response execute(UUID userId, String key, String operation, Object request, Supplier<Response> execution) {
        String requestHash = sha256(operation + "\n" + canonical.writeValueAsString(request));
        // Registered at the first use of the operation, at zero: increase() then sees the first replay too.
        Counter replays = Counter.builder("bankingsim.idempotency.replays")
                .description("Requests answered with the saved response of an earlier success")
                .tag("operation", operation)
                .register(meters);
        return Objects.requireNonNull(transaction.execute(status -> {
                // 1. Identical requests queue up here, on the key, before touching any account.
                lockKeyOrFail(userId, key);

                // 2. An earlier success with this key: its response, or a refusal if the request differs.
                Optional<Saved> saved = find(userId, key);
                if (saved.isPresent()) {
                    if (!saved.get().operation().equals(operation) || !saved.get().requestHash().equals(requestHash)) {
                        throw new ApplicationException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                                "The key was already used for a different request.");
                    }
                    // A client that retried: many of them mean a network or a client in trouble.
                    replays.increment();
                    return saved.get().response(true);
                }

                // 3. First execution: the effect and the saved response, committed together.
                Response response = execution.get();
                Instant now = clock.instant();
                jdbc.sql("""
                        INSERT INTO platform.idempotency_record (user_id, idempotency_key, operation, request_hash,
                            resource_type, resource_id, response_status, response_headers, response_body,
                            created_at, expires_at)
                        VALUES (:user, :key, :operation, :hash, :resourceType, :resourceId, :status,
                            CAST(:headers AS jsonb), :body, :now, :expires)""")
                        .param("user", userId).param("key", key).param("operation", operation)
                        .param("hash", requestHash).param("resourceType", response.resourceType())
                        .param("resourceId", response.resourceId()).param("status", response.status())
                        .param("headers", json.writeValueAsString(headers(response)))
                        .param("body", response.body())
                        .param("now", Timestamp.from(now)).param("expires", Timestamp.from(now.plus(RETENTION)))
                        .update();
                return response;
            }));
    }

    /** The transaction-level advisory lock of the key, waiting at most {@link #LOCK_TIMEOUT}. */
    private void lockKeyOrFail(UUID userId, String key) {
        jdbc.sql("SELECT set_config('lock_timeout', :timeout, true)")
                .param("timeout", LOCK_TIMEOUT.toMillis() + "ms").query().singleValue();
        try {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:lockKey, 0))")
                    .param("lockKey", lockKey(userId, key)).query().singleValue();
        }
        catch (DataAccessException ex) {
            if (LOCK_NOT_AVAILABLE.equals(sqlState(ex))) {
                throw new ApplicationException(ErrorCode.IDEMPOTENCY_IN_PROGRESS,
                        "A request with the same key is still in progress.");
            }
            throw ex;
        }
    }

    @Override
    public Response response(int status, @Nullable String location, Object body, String resourceType, UUID resourceId) {
        return new Response(status, location, json.writeValueAsString(body), false, resourceType, resourceId);
    }

    /**
     * Specification §8.3. "In progress" is decided by the lock, never by a stored state: if the key is
     * locked, the original request is still running (RC-25).
     */
    @Override
    public Outcome outcome(UUID userId, String key) {
        return Objects.requireNonNull(transaction.execute(status -> {
            boolean acquired = Boolean.TRUE.equals(jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtextextended(:lockKey, 0))")
                    .param("lockKey", lockKey(userId, key)).query(Boolean.class).single());
            if (!acquired) {
                return new Outcome.InProgress();
            }
            return find(userId, key)
                    .<Outcome>map(saved -> new Outcome.Completed(saved.operation(), ApiFormat.instant(saved.createdAt()),
                            saved.response(false)))
                    .orElseGet(Outcome.NotFound::new);
        }));
    }

    private Optional<Saved> find(UUID userId, String key) {
        return jdbc.sql("""
                SELECT operation, request_hash, resource_type, resource_id, response_status,
                       response_headers ->> 'Location' AS location, response_body, created_at
                FROM platform.idempotency_record WHERE user_id = :user AND idempotency_key = :key""")
                .param("user", userId).param("key", key)
                .query((row, number) -> new Saved(row.getString("operation"), row.getString("request_hash"),
                        row.getString("resource_type"), row.getObject("resource_id", UUID.class),
                        row.getInt("response_status"), row.getString("location"), row.getString("response_body"),
                        row.getTimestamp("created_at").toInstant()))
                .optional();
    }

    private static Map<String, String> headers(Response response) {
        return response.location() == null ? Map.of() : Map.of("Location", response.location());
    }

    private static String lockKey(UUID userId, String key) {
        return "platform.idempotency:" + userId + ":" + key;
    }

    private static @Nullable String sqlState(Throwable throwable) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record Saved(String operation, String requestHash, @Nullable String resourceType, @Nullable UUID resourceId,
            int status, @Nullable String location, String body, Instant createdAt) {

        Response response(boolean replayed) {
            return new Response(status, location, body, replayed, resourceType, resourceId);
        }
    }
}
