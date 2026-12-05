package io.github.gurmilansdev.bankingsim.ledger.web;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.EntryDirection;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.MovementFilter;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.MovementRow;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.AccountList;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.AccountResponse;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.MovementPage;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.MovementResponse;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.OpenAccountRequest;
import io.github.gurmilansdev.bankingsim.platform.idempotency.Idempotency;
import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.platform.time.BusinessCalendar;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The accounts of the current user (API specification §11.3). Another user's account answers 404,
 * exactly like one that does not exist (specification §2.2, NFR-S3).
 */
@RestController
class AccountsController {

    private static final String CURSOR_VERSION = "v2";

    private static final Set<String> MOVEMENT_PARAMETERS = Set.of("limit", "cursor", "direction", "from", "to");

    private final LedgerAccountsApi accounts;

    private final LedgerReadQueries reads;

    private final Idempotency idempotency;

    private final PartyNames names;

    private final AuditLog audit;

    AccountsController(LedgerAccountsApi accounts, LedgerReadQueries reads, Idempotency idempotency, PartyNames names,
            AuditLog audit) {
        this.accounts = accounts;
        this.reads = reads;
        this.idempotency = idempotency;
        this.names = names;
        this.audit = audit;
    }

    @GetMapping("/api/v1/accounts")
    AccountList list(CurrentUser user) {
        return new AccountList(accounts.accountsOf(user.id()).stream().map(AccountResponse::of).toList());
    }

    @PostMapping("/api/v1/accounts")
    @RequiresCurrentAuthorization
    ResponseEntity<String> open(@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key,
            @Valid @RequestBody OpenAccountRequest request, CurrentUser user) {
        String idempotencyKey = Idempotency.requireKey(key);
        return idempotency.execute(user.id(), idempotencyKey, "accounts.open", request, () -> {
            AccountSummary opened = accounts.openCustomerAccount(user.id(), request.product(),
                    request.displayName() != null ? request.displayName() : productName(request),
                    request.currency() != null ? request.currency() : "EUR");
            return idempotency.response(201, "/api/v1/accounts/" + opened.id(), AccountResponse.of(opened), "account",
                    opened.id());
        }).toEntity();
    }

    @GetMapping("/api/v1/accounts/{accountId}")
    AccountResponse get(@PathVariable UUID accountId, CurrentUser user) {
        return AccountResponse.of(owned(accountId, user));
    }

    /**
     * The statement, newest first (specification §5). Filters: {@code direction}, and {@code from} and
     * {@code to} as days of the Italian calendar, both included. An unknown parameter is refused rather
     * than ignored: a mistyped filter must not look like "no results".
     */
    @GetMapping("/api/v1/accounts/{accountId}/movements")
    MovementPage movements(@PathVariable UUID accountId, @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable String direction,
            @RequestParam(required = false) @Nullable String from,
            @RequestParam(required = false) @Nullable String to,
            @RequestParam Map<String, String> parameters, CurrentUser user) {
        if (!MOVEMENT_PARAMETERS.containsAll(parameters.keySet())) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED,
                    "Unknown query parameter. Allowed: limit, cursor, direction, from, to.");
        }
        if (limit < 1 || limit > 100) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "limit must be between 1 and 100.");
        }
        LocalDate fromDay = day(from, "from");
        LocalDate toDay = day(to, "to");
        if (fromDay != null && toDay != null && fromDay.isAfter(toDay)) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "from must not be after to.");
        }
        MovementFilter filter = new MovementFilter(direction(direction),
                fromDay == null ? null : BusinessCalendar.startOfDay(fromDay),
                toDay == null ? null : BusinessCalendar.endOfDay(toDay));
        // What the cursor is bound to, besides the account: a cursor of other filters is not valid here.
        String filterKey = String.join("|", String.valueOf(filter.direction()), String.valueOf(fromDay),
                String.valueOf(toDay));

        AccountSummary account = owned(accountId, user);
        long before = cursor == null ? Long.MAX_VALUE : decodeCursor(cursor, accountId, filterKey);
        // One more than requested tells whether a next page exists, without counting rows.
        List<MovementRow> rows = reads.movements(account.id(), before, limit + 1, filter);
        List<MovementRow> page = rows.stream().limit(limit).toList();
        // The counterparties' names for the whole page in one call: no query per movement.
        PartyNames.Resolved resolved = names.of(page.stream().map(MovementRow::counterparty).toList(), user.id());
        List<MovementResponse> items = page.stream().map(row -> MovementResponse.of(row, user.id(), resolved)).toList();
        String next = rows.size() > limit ? encodeCursor(accountId, items.getLast().sequence(), filterKey) : null;
        return new MovementPage(items, next);
    }

    private static @Nullable String direction(@Nullable String value) {
        if (value == null) {
            return null;
        }
        if (!value.equals(EntryDirection.DEBIT.name()) && !value.equals(EntryDirection.CREDIT.name())) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "direction must be DEBIT or CREDIT.");
        }
        return value;
    }

    private static @Nullable LocalDate day(@Nullable String value, String name) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        }
        catch (DateTimeParseException ex) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, name + " must be a day, as in 2026-11-30.");
        }
    }

    /**
     * The account, if it is the caller's. Someone else's account and a missing one get the same 404, after
     * the same work: one read, and one audit entry that names what was asked for and nothing about its
     * owner (DI-20). The response time does not tell the two cases apart, and the attempt leaves a trace.
     */
    private AccountSummary owned(UUID accountId, CurrentUser user) {
        Optional<AccountSummary> account = accounts.account(accountId)
                .filter(found -> user.id().equals(found.ownerUserId()));
        if (account.isEmpty()) {
            audit.recordOnItsOwn(AuditEvent.failure(user.id(), "RESOURCE_NOT_FOUND_OR_DENIED", "ACCOUNT", accountId));
            throw new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "No such account.");
        }
        return account.get();
    }

    private static String productName(OpenAccountRequest request) {
        return switch (request.product()) {
            case CHECKING -> "Conto corrente";
            case SAVINGS -> "Conto deposito";
        };
    }

    /**
     * Opaque to the client (specification §5): bound to the account and to the filters, so it cannot
     * be reused on another list.
     */
    private static String encodeCursor(UUID accountId, long lastSequence, String filterKey) {
        String plain = CURSOR_VERSION + ":" + accountId + ":" + lastSequence + ":" + filterKey;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static long decodeCursor(String cursor, UUID accountId, String filterKey) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":", 4);
            if (parts.length == 4 && parts[0].equals(CURSOR_VERSION) && parts[1].equals(accountId.toString())
                    && parts[3].equals(filterKey)) {
                return Long.parseLong(parts[2]);
            }
        }
        catch (IllegalArgumentException ex) {
            // falls through to the error below
        }
        throw new ApplicationException(ErrorCode.INVALID_CURSOR, "The cursor is not valid for this list.");
    }
}
