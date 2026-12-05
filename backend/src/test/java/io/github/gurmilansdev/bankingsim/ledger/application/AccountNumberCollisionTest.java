package io.github.gurmilansdev.bankingsim.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.domain.Account;
import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRepository;
import io.github.gurmilansdev.bankingsim.ledger.persistence.TransactionLimits;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/**
 * RC-10 with a generator forced to collide: a number already in use is never given to a second
 * account; the service draws again. (The unique constraint on account_number stays the last defence,
 * see LedgerConstraintsIT.)
 */
class AccountNumberCollisionTest {

    private static final AccountNumber TAKEN_1 = AccountNumber.ofSerial("000000000111");

    private static final AccountNumber TAKEN_2 = AccountNumber.ofSerial("000000000222");

    private static final AccountNumber FREE = AccountNumber.ofSerial("000000000333");

    private final AccountRepository repository = mock(AccountRepository.class);

    @Test
    void aNumberAlreadyInUseIsDrawnAgain() {
        when(repository.existsByAccountNumber(TAKEN_1.value())).thenReturn(true);
        when(repository.existsByAccountNumber(TAKEN_2.value())).thenReturn(true);
        when(repository.existsByAccountNumber(FREE.value())).thenReturn(false);

        AccountSummary opened = service(TAKEN_1, TAKEN_2, FREE)
                .openCustomerAccount(UUID.randomUUID(), AccountProduct.CHECKING, "Checking", "EUR");

        assertThat(opened.accountNumber()).isEqualTo(FREE.value());
    }

    @Test
    void afterFiveCollisionsItGivesUpInsteadOfLoopingForever() {
        when(repository.existsByAccountNumber(any())).thenReturn(true);
        AccountNumber[] alwaysTaken = new AccountNumber[AccountService.NUMBER_ATTEMPTS];
        java.util.Arrays.fill(alwaysTaken, TAKEN_1);

        assertThatThrownBy(() -> service(alwaysTaken)
                .openCustomerAccount(UUID.randomUUID(), AccountProduct.CHECKING, "Checking", "EUR"))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    private AccountService service(AccountNumber... drawn) {
        Deque<AccountNumber> numbers = new ArrayDeque<>(List.of(drawn));
        when(repository.findByOwnerUserIdAndTypeOrderByOpenedAtAsc(any(), any())).thenReturn(List.of());
        when(repository.save(any(Account.class))).thenAnswer(invocation -> invocation.getArgument(0));
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new AccountService(repository, new AccountNumbers() {
            @Override
            AccountNumber next() {
                return numbers.removeFirst();
            }
        }, mock(TransactionLimits.class),
                new LedgerProperties(100_000_000, Set.of("EUR"), Duration.ofSeconds(3), Duration.ofSeconds(5)),
                Clock.fixed(Instant.parse("2026-11-16T10:00:00Z"), ZoneOffset.UTC), mock(AuditLog.class), transactions);
    }
}
