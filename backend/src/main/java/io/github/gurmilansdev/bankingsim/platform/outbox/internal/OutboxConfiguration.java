package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs the worker on a schedule: after each run it waits the polling interval, then runs again. The
 * latency of a delivery, when the queue is idle, is at most that interval (ADR-0007).
 *
 * <p>With virtual threads enabled the scheduled task runs on a virtual thread. On shutdown the
 * scheduler stops; a delivery interrupted halfway is rolled back by the database and taken again at
 * the next start: at least once, never lost (NFR-R1).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
class OutboxConfiguration {

    @Bean
    @ConditionalOnProperty(name = "bankingsim.outbox.polling-enabled", havingValue = "true", matchIfMissing = true)
    OutboxPoller outboxPoller(OutboxWorker worker) {
        return new OutboxPoller(worker);
    }

    static class OutboxPoller {

        private static final Logger log = LoggerFactory.getLogger(OutboxPoller.class);

        private final OutboxWorker worker;

        OutboxPoller(OutboxWorker worker) {
            this.worker = worker;
        }

        @Scheduled(fixedDelayString = "${bankingsim.outbox.polling-interval:1s}")
        void poll() {
            try {
                worker.drain();
            }
            catch (RuntimeException ex) {
                // The database may be unreachable: the next run tries again. Never let the schedule die.
                log.warn("Outbox polling failed, will retry at the next run", ex);
            }
        }
    }
}
