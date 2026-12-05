package io.github.gurmilansdev.bankingsim.platform.idempotency.internal;

import java.util.LinkedHashMap;
import java.util.Map;

import io.github.gurmilansdev.bankingsim.platform.idempotency.Idempotency;
import io.github.gurmilansdev.bankingsim.platform.idempotency.Idempotency.Outcome;
import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * What happened to an operation, without repeating it (API specification §8.3). A user sees only
 * their own keys: another user's key is simply not found.
 */
@RestController
class IdempotencyKeysController {

    private final Idempotency idempotency;

    private final JsonMapper json;

    IdempotencyKeysController(Idempotency idempotency, JsonMapper json) {
        this.idempotency = idempotency;
        this.json = json;
    }

    @GetMapping("/api/v1/idempotency-keys/{key}")
    ResponseEntity<Map<String, Object>> outcome(@PathVariable String key, CurrentUser user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("idempotencyKey", key);
        return switch (idempotency.outcome(user.id(), key)) {
            case Outcome.Completed completed -> {
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("status", completed.response().status());
                response.put("location", completed.response().location());
                response.put("body", json.readTree(completed.response().body()));
                body.put("status", "COMPLETED");
                body.put("operation", completed.operation());
                body.put("completedAt", completed.completedAt());
                body.put("response", response);
                yield ResponseEntity.ok(body);
            }
            case Outcome.InProgress inProgress -> {
                body.put("status", "IN_PROGRESS");
                yield ResponseEntity.ok().header(HttpHeaders.RETRY_AFTER, "1").body(body);
            }
            case Outcome.NotFound notFound -> throw new ApplicationException(ErrorCode.IDEMPOTENCY_KEY_NOT_FOUND,
                    "No successful or running operation with this key.");
        };
    }
}
