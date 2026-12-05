package io.github.gurmilansdev.bankingsim.analytics.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.analytics.persistence.ReportQueries;
import io.github.gurmilansdev.bankingsim.analytics.persistence.ReportQueries.CategoryTotal;
import io.github.gurmilansdev.bankingsim.analytics.persistence.ReportQueries.MonthTotal;
import io.github.gurmilansdev.bankingsim.platform.time.BusinessCalendar;
import io.github.gurmilansdev.bankingsim.shared.Money;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reports of API §11.7, read from the projection. They are as fresh as the projection: a
 * movement just posted appears after its event is delivered, normally within a second or two.
 */
@Service
public class AnalyticsReports {

    /** The only currency enabled today; the reports are per currency. */
    public static final String CURRENCY = "EUR";

    private final ReportQueries queries;

    private final Clock clock;

    private final TransactionTemplate readOnly;

    AnalyticsReports(ReportQueries queries, Clock clock, PlatformTransactionManager transactionManager) {
        this.queries = queries;
        this.clock = clock;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    public YearMonth currentMonth() {
        return BusinessCalendar.monthOf(clock.instant());
    }

    /** Money out in a month by category, with each category's share of the total (FR-AN-01). */
    public SpendingReport spending(UUID userId, @Nullable UUID accountId, YearMonth month) {
        List<CategoryTotal> rows = readOnly.execute(status -> queries.spendingByCategory(userId, accountId, CURRENCY,
                month.atDay(1), month.plusMonths(1).atDay(1)));
        long total = rows.stream().mapToLong(CategoryTotal::amountMinor).sum();
        List<CategorySpending> categories = rows.stream()
                .map(row -> new CategorySpending(row.category(), Money.of(row.amountMinor(), CURRENCY),
                        share(row.amountMinor(), total), row.movementCount()))
                .toList();
        return new SpendingReport(month, Money.of(total, CURRENCY), categories);
    }

    /** Money in, out and net for each of the last {@code months} calendar months, this one included (FR-AN-02). */
    public List<MonthFlow> cashflow(UUID userId, int months) {
        YearMonth last = currentMonth();
        YearMonth first = last.minusMonths(months - 1L);
        List<MonthTotal> rows = readOnly.execute(status -> queries.cashflowByMonth(userId, CURRENCY, first.atDay(1),
                last.plusMonths(1).atDay(1)));
        Map<YearMonth, MonthTotal> byMonth = new HashMap<>();
        rows.forEach(row -> byMonth.put(YearMonth.from(row.month()), row));
        // Every month of the window, the empty ones too: a gap in a chart must be a zero, not a missing bar.
        List<MonthFlow> flows = new ArrayList<>();
        for (YearMonth month = first; !month.isAfter(last); month = month.plusMonths(1)) {
            MonthTotal row = byMonth.get(month);
            long in = row == null ? 0 : row.inflowMinor();
            long out = row == null ? 0 : row.outflowMinor();
            flows.add(new MonthFlow(month, Money.of(in, CURRENCY), Money.of(out, CURRENCY), in - out));
        }
        return flows;
    }

    /** A fraction between 0 and 1 with four decimals, as the API writes it ("0.5645"). */
    private static String share(long part, long total) {
        if (total == 0) {
            return "0.0000";
        }
        return BigDecimal.valueOf(part).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_EVEN).toPlainString();
    }

    public record SpendingReport(YearMonth month, Money total, List<CategorySpending> categories) {
    }

    public record CategorySpending(String category, Money amount, String share, long movementCount) {
    }

    /**
     * Money in and out of one month.
     *
     * @param netMinor money in minus money out: negative in a month that spent more than it received
     */
    public record MonthFlow(YearMonth month, Money inflow, Money outflow, long netMinor) {
    }
}
