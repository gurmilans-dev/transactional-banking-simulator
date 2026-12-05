package io.github.gurmilansdev.bankingsim.platform.web;

import java.net.URI;
import java.util.Locale;

/**
 * The stable application error codes (API specification §7.1): the only field of an error
 * response on which a client bases its logic. Each code has one HTTP status and one title.
 *
 * <p>Adding a code is a compatible change; renaming or removing one is not.
 */
public enum ErrorCode {

    VALIDATION_FAILED(400, "Request validation failed"),
    MALFORMED_REQUEST(400, "Malformed request"),
    INVALID_CURSOR(400, "Invalid cursor"),
    IDEMPOTENCY_KEY_MISSING(400, "Idempotency key missing or malformed"),
    UNAUTHENTICATED(401, "Authentication required"),
    INVALID_CREDENTIALS(401, "Invalid credentials"),
    REFRESH_TOKEN_INVALID(401, "Invalid refresh token"),
    REFRESH_TOKEN_ROTATED(401, "Refresh token just rotated"),
    ACCESS_TOKEN_OUTDATED(401, "Access token outdated"),
    ACCESS_DENIED(403, "Access denied"),
    ORIGIN_NOT_ALLOWED(403, "Origin not allowed"),
    RESOURCE_NOT_FOUND(404, "Resource not found"),
    IDEMPOTENCY_KEY_NOT_FOUND(404, "Idempotency key not found"),
    METHOD_NOT_ALLOWED(405, "Method not allowed"),
    EMAIL_ALREADY_REGISTERED(409, "Email already registered"),
    BUDGET_ALREADY_EXISTS(409, "Budget already exists"),
    CONCURRENT_MODIFICATION(409, "Concurrent modification"),
    IDEMPOTENCY_IN_PROGRESS(409, "Request with the same idempotency key in progress"),
    TRANSFER_ALREADY_REVERSED(409, "Transfer already reversed"),
    PAYLOAD_TOO_LARGE(413, "Request body too large"),
    IDEMPOTENCY_KEY_REUSED(422, "Idempotency key reused with different content"),
    SOURCE_ACCOUNT_NOT_FOUND(422, "Source account not found"),
    DESTINATION_ACCOUNT_NOT_FOUND(422, "Destination account not found"),
    DESTINATION_ACCOUNT_UNAVAILABLE(422, "Destination account unavailable"),
    ACCOUNT_NOT_ACTIVE(422, "Account not active"),
    SAME_ACCOUNT_TRANSFER(422, "Same source and destination account"),
    CURRENCY_MISMATCH(422, "Currency mismatch"),
    UNSUPPORTED_CURRENCY(422, "Unsupported currency"),
    INSUFFICIENT_FUNDS(422, "Insufficient funds"),
    AMOUNT_LIMIT_EXCEEDED(422, "Amount limit exceeded"),
    ACCOUNT_LIMIT_REACHED(422, "Account limit reached"),
    TRANSFER_NOT_REVERSIBLE(422, "Transfer not reversible"),
    CURRENT_PASSWORD_INCORRECT(422, "Current password incorrect"),
    RATE_LIMITED(429, "Too many requests"),
    LOGIN_TEMPORARILY_LOCKED(429, "Login temporarily locked"),
    INTERNAL_ERROR(500, "Internal error"),
    ACCOUNT_BUSY(503, "Account busy"),
    SERVICE_UNAVAILABLE(503, "Service unavailable");

    private final int status;

    private final String title;

    ErrorCode(int status, String title) {
        this.status = status;
        this.title = title;
    }

    public int status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** The problem type: {@code urn:bankingsim:problem:insufficient-funds} for INSUFFICIENT_FUNDS. */
    public URI type() {
        return URI.create("urn:bankingsim:problem:" + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /**
     * The generic code for an HTTP status that no specific code describes, such as an error raised
     * by the framework: the response then takes the status of the code.
     */
    public static ErrorCode forStatus(int status) {
        return switch (status) {
            case 401 -> UNAUTHENTICATED;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 429 -> RATE_LIMITED;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> (status >= 400 && status < 500) ? MALFORMED_REQUEST : INTERNAL_ERROR;
        };
    }
}
