package io.github.gurmilansdev.bankingsim.analytics.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Completes the projection at startup with the entries it is missing (DI-27, backfill): those posted
 * before the projection existed, which have no event. Without it, the reports of a database that
 * predates migration V7 would leave out every earlier movement, and show totals that look right but
 * are not.
 *
 * <p>It reads the whole ledger at every start: right for the demo and the tests, to replace with a
 * watermark at volume (M10). Last among the runners, after the demo seed. A failure is logged and
 * does not stop the application: the next start tries again.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@ConditionalOnProperty(name = "bankingsim.analytics.backfill-on-startup", havingValue = "true", matchIfMissing = true)
class BackfillOnStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BackfillOnStartup.class);

    private final ProjectionRebuild projection;

    BackfillOnStartup(ProjectionRebuild projection) {
        this.projection = projection;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            projection.backfill();
        }
        catch (RuntimeException ex) {
            log.warn("Analytics backfill failed at startup; the reports may miss older movements until the next start", ex);
        }
    }
}
