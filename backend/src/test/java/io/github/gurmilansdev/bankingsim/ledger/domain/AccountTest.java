package io.github.gurmilansdev.bankingsim.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.EntryDirection;
import io.github.gurmilansdev.bankingsim.ledger.TransferType;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.shared.Money;
import org.junit.jupiter.api.Test;

/** Unit test of the invariants the account entity enforces itself (INV-03, INV-04, INV-05). */
class AccountTest {

    private static final Instant NOW = Instant.parse("2026-11-15T10:00:00Z");

    @Test
    void creditAndDebitProduceConsecutiveEntriesWithTheRunningBalance() {
        Account account = customerAccount();
        Account world = Account.openSystem(UUID.randomUUID(), AccountNumber.ofSerial("000000000009"), "WORLD", "World",
                "EUR", false, NOW);

        LedgerEntry credit = account.credit(transfer(world, account, 10_000), Money.of(10_000, "EUR"), NOW);
        LedgerEntry debit = account.debit(transfer(account, world, 3_000), Money.of(3_000, "EUR"), NOW);

        assertThat(credit.direction()).isEqualTo(EntryDirection.CREDIT);
        assertThat(credit.accountSeq()).isEqualTo(1);
        assertThat(credit.balanceAfter()).isEqualTo(Money.of(10_000, "EUR"));
        assertThat(debit.direction()).isEqualTo(EntryDirection.DEBIT);
        assertThat(debit.accountSeq()).isEqualTo(2);
        assertThat(debit.balanceAfter()).isEqualTo(Money.of(7_000, "EUR"));
        assertThat(account.balance()).isEqualTo(Money.of(7_000, "EUR"));
        assertThat(account.entrySeq()).isEqualTo(2);
    }

    @Test
    void aCustomerAccountNeverGoesBelowItsMinimumAndAFailedDebitChangesNothing() {
        Account account = customerAccount();

        assertThatThrownBy(() -> account.debit(transfer(account, account, 1), Money.of(1, "EUR"), NOW))
                .isInstanceOfSatisfying(ApplicationException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
        assertThat(account.balance()).isEqualTo(Money.of(0, "EUR"));
        assertThat(account.entrySeq()).isZero();
    }

    @Test
    void aSystemAccountHasNoMinimum() {
        Account world = Account.openSystem(UUID.randomUUID(), AccountNumber.ofSerial("000000000009"), "WORLD", "World",
                "EUR", false, NOW);

        world.debit(transfer(world, customerAccount(), 50_000), Money.of(50_000, "EUR"), NOW);

        assertThat(world.balance()).isEqualTo(Money.of(-50_000, "EUR"));
    }

    @Test
    void anAmountInAnotherCurrencyIsRejected() {
        Account account = customerAccount();

        assertThatThrownBy(() -> account.credit(transfer(account, account, 100), Money.of(100, "USD"), NOW))
                .isInstanceOfSatisfying(ApplicationException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CURRENCY_MISMATCH));
    }

    private static Account customerAccount() {
        return Account.openCustomer(UUID.randomUUID(), AccountNumber.ofSerial("000000000123"), UUID.randomUUID(),
                AccountProduct.CHECKING, "Checking", "EUR", NOW);
    }

    private static Transfer transfer(Account source, Account destination, long amountMinor) {
        return new Transfer(UUID.randomUUID(), TransferType.TRANSFER, source.getId(), destination.getId(),
                Money.of(amountMinor, "EUR"), null, null, Channel.WEB, null, NOW);
    }
}
