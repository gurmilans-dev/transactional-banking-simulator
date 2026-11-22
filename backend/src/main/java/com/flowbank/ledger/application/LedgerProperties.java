package com.flowbank.ledger.application;

import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ledger settings, {@code flowbank.ledger.*}.
 *
 * @param maxAmountMinor largest amount of one operation, in minor units (domain model §5, rule 4)
 * @param enabledCurrencies currencies accounts and transfers may use (v1: EUR only)
 * @param lockTimeout longest wait for an account lock (architecture §10.3)
 * @param statementTimeout longest single statement of a posting transaction (architecture §10.3)
 */
@ConfigurationProperties("flowbank.ledger")
record LedgerProperties(
        @DefaultValue("100000000") long maxAmountMinor,
        @DefaultValue("EUR") Set<String> enabledCurrencies,
        @DefaultValue("3s") Duration lockTimeout,
        @DefaultValue("5s") Duration statementTimeout) {
}
