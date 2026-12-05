package io.github.gurmilansdev.bankingsim.analytics.web;

import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.analytics.application.AnalyticsReports;
import io.github.gurmilansdev.bankingsim.analytics.application.AnalyticsReports.MonthFlow;
import io.github.gurmilansdev.bankingsim.analytics.application.AnalyticsReports.SpendingReport;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.platform.web.MoneyJson;
import io.github.gurmilansdev.bankingsim.shared.Money;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spending and cash flow of the signed-in user (API specification §11.7). Every figure is a sum of
 * the user's own movements: never another user's, never a transfer between their own accounts.
 */
@RestController
class AnalyticsController {

    private static final Set<String> SPENDING_PARAMETERS = Set.of("month", "accountId");

    private static final Set<String> CASHFLOW_PARAMETERS = Set.of("months");

    private final AnalyticsReports reports;

    private final LedgerAccountsApi accounts;

    AnalyticsController(AnalyticsReports reports, LedgerAccountsApi accounts) {
        this.reports = reports;
        this.accounts = accounts;
    }

    @GetMapping("/api/v1/analytics/spending")
    SpendingResponse spending(@RequestParam(required = false) @Nullable String month,
            @RequestParam(required = false) @Nullable UUID accountId, @RequestParam Map<String, String> parameters,
            CurrentUser user) {
        requireKnown(parameters, SPENDING_PARAMETERS);
        if (accountId != null) {
            // Someone else's account answers like a missing one (specification §2.2).
            if (accounts.account(accountId).filter(account -> user.id().equals(account.ownerUserId())).isEmpty()) {
                throw new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "No such account.");
            }
        }
        SpendingReport report = reports.spending(user.id(), accountId, month == null ? reports.currentMonth() : month(month));
        return new SpendingResponse(report.month().toString(), AnalyticsReports.CURRENCY, MoneyJson.of(report.total()),
                report.categories().stream()
                        .map(category -> new CategoryResponse(category.category(), MoneyJson.of(category.amount()),
                                category.share(), category.movementCount()))
                        .toList());
    }

    @GetMapping("/api/v1/analytics/cashflow")
    CashflowResponse cashflow(@RequestParam(defaultValue = "6") int months, @RequestParam Map<String, String> parameters,
            CurrentUser user) {
        requireKnown(parameters, CASHFLOW_PARAMETERS);
        if (months < 1 || months > 24) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "months must be between 1 and 24.");
        }
        List<MonthResponse> items = reports.cashflow(user.id(), months).stream().map(AnalyticsController::monthOf).toList();
        return new CashflowResponse(AnalyticsReports.CURRENCY, items);
    }

    private static MonthResponse monthOf(MonthFlow flow) {
        return new MonthResponse(flow.month().toString(), MoneyJson.of(flow.inflow()), MoneyJson.of(flow.outflow()),
                MoneyJson.of(Money.of(flow.netMinor(), AnalyticsReports.CURRENCY)));
    }

    private static YearMonth month(String value) {
        try {
            return YearMonth.parse(value);
        }
        catch (DateTimeParseException ex) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "month must be a month, as in 2026-11.");
        }
    }

    /** A mistyped parameter must not look like an unfiltered report. */
    private static void requireKnown(Map<String, String> parameters, Set<String> allowed) {
        if (!allowed.containsAll(parameters.keySet())) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "Unknown query parameter. Allowed: " + allowed + ".");
        }
    }

    record SpendingResponse(String month, String currency, MoneyJson total, List<CategoryResponse> categories) {
    }

    record CategoryResponse(String category, MoneyJson amount, String share, long movementCount) {
    }

    record CashflowResponse(String currency, List<MonthResponse> months) {
    }

    record MonthResponse(String month, MoneyJson inflow, MoneyJson outflow, MoneyJson net) {
    }
}
