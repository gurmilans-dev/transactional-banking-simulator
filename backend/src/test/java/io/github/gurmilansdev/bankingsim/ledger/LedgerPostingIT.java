package io.github.gurmilansdev.bankingsim.ledger;

import static io.github.gurmilansdev.bankingsim.ledger.LedgerFixtures.euros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The posting engine on a real PostgreSQL (domain model §6): what it writes, and what it refuses. */
@IntegrationTest
class LedgerPostingIT {

    private static final String WORLD_NUMBER = "FB97000000000001";

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private TestDatabase database;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private LedgerFixtures ledger;

    @BeforeEach
    void fixtures() {
        ledger = new LedgerFixtures(accounts, posting, database);
    }

    @Test
    void aTransferMovesTheMoneyAndRecordsADebitAndACredit() {
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(5_000);

        PostedTransfer transfer = ledger.transfer(alice, bob, 3_000);

        assertThat(transfer.type()).isEqualTo(TransferType.TRANSFER);
        assertThat(transfer.id().version()).isEqualTo(7);
        assertThat(ledger.balance(alice)).isEqualTo(7_000);
        assertThat(ledger.balance(bob)).isEqualTo(8_000);
        // Domain model §6.1: each entry has the next sequence of its account and the resulting balance.
        assertThat(ledger.count("""
                SELECT count(*) FROM ledger.ledger_entry
                WHERE transfer_id = ? AND direction = 'DEBIT' AND account_id = ? AND amount_minor = 3000
                  AND account_seq = 2 AND balance_after_minor = 7000""", transfer.id(), alice.id())).isEqualTo(1);
        assertThat(ledger.count("""
                SELECT count(*) FROM ledger.ledger_entry
                WHERE transfer_id = ? AND direction = 'CREDIT' AND account_id = ? AND amount_minor = 3000
                  AND account_seq = 2 AND balance_after_minor = 8000""", transfer.id(), bob.id())).isEqualTo(1);
        assertThat(ledger.entrySeq(alice)).isEqualTo(2);
    }

    @Test
    void insufficientFundsChangeNothing() {
        AccountSummary alice = ledger.fundedAccount(1_000);
        AccountSummary bob = ledger.fundedAccount(0);

        assertRejected(() -> ledger.transfer(alice, bob, 1_001), ErrorCode.INSUFFICIENT_FUNDS);

        assertUnchanged(alice, 1_000, 1);
        assertUnchanged(bob, 0, 0);
        assertThat(ledger.count("SELECT count(*) FROM ledger.transfer WHERE destination_account_id = ?", bob.id()))
                .isZero();
    }

    @Test
    void aFailureLaterInTheSameTransactionUndoesTheWholePosting() {
        // NFR-C1: the posting joins the caller's transaction; when that fails, nothing remains.
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(0);
        AtomicReference<UUID> transferId = new AtomicReference<>();

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            transferId.set(ledger.transfer(alice, bob, 2_500).id());
            throw new IllegalStateException("failure after the posting, in the same transaction");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(transferId.get()).isNotNull();
        assertUnchanged(alice, 10_000, 1);
        assertUnchanged(bob, 0, 0);
        assertThat(ledger.count("SELECT count(*) FROM ledger.transfer WHERE id = ?", transferId.get())).isZero();
        assertThat(ledger.count("SELECT count(*) FROM ledger.ledger_entry WHERE transfer_id = ?", transferId.get()))
                .isZero();
    }

    @Test
    void theWorldAccountReceivesNoTransferFromACustomer() {
        // INV-18: money leaves the bank only through a withdrawal registered by an operator.
        AccountSummary alice = ledger.fundedAccount(10_000);

        assertRejected(() -> posting.post(new PostingCommand.CustomerTransfer(alice.ownerUserId(), alice.id(),
                WORLD_NUMBER, euros(100), null, null, Channel.WEB)), ErrorCode.DESTINATION_ACCOUNT_UNAVAILABLE);

        assertUnchanged(alice, 10_000, 1);
    }

    @Test
    void aCounterpartyThatAcceptsTransfersCanReceiveThem() {
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary landlord = accounts.openSystemAccount("CP:landlord-" + UUID.randomUUID(), "Landlord", "EUR", true);

        ledger.transfer(alice, landlord, 4_000);

        assertThat(ledger.balance(alice)).isEqualTo(6_000);
        assertThat(ledger.balance(landlord)).isEqualTo(4_000);
    }

    @Test
    void invalidTransfersAreRejectedBeforeAnyChange() {
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(0);

        assertRejected(() -> ledger.transfer(alice, alice, 100), ErrorCode.SAME_ACCOUNT_TRANSFER);
        assertRejected(() -> transferTo(alice, "FB00000000000000"), ErrorCode.DESTINATION_ACCOUNT_NOT_FOUND);
        assertRejected(() -> transferTo(alice, mistyped(bob.accountNumber())), ErrorCode.DESTINATION_ACCOUNT_NOT_FOUND);
        assertRejected(() -> transferTo(alice, AccountNumber.ofSerial("999999999999").value()),
                ErrorCode.DESTINATION_ACCOUNT_NOT_FOUND);
        // Someone else's account is reported exactly like one that does not exist.
        assertRejected(() -> posting.post(new PostingCommand.CustomerTransfer(UUID.randomUUID(), alice.id(),
                bob.accountNumber(), euros(100), null, null, Channel.WEB)), ErrorCode.SOURCE_ACCOUNT_NOT_FOUND);
        assertRejected(() -> posting.post(new PostingCommand.CustomerTransfer(alice.ownerUserId(), alice.id(),
                bob.accountNumber(), Money.of(100, "USD"), null, null, Channel.WEB)), ErrorCode.UNSUPPORTED_CURRENCY);
        assertRejected(() -> ledger.transfer(alice, bob, 100_000_001), ErrorCode.AMOUNT_LIMIT_EXCEEDED);
        assertThatThrownBy(() -> ledger.transfer(alice, bob, 0)).isInstanceOf(IllegalArgumentException.class);

        assertUnchanged(alice, 10_000, 1);
        assertUnchanged(bob, 0, 0);
    }

    @Test
    void aFrozenAccountTakesNoPartInCustomerTransfers() {
        // INV-09, checked under the lock.
        AccountSummary alice = ledger.fundedAccount(10_000);
        AccountSummary bob = ledger.fundedAccount(10_000);
        ledger.setStatus(bob, AccountStatus.FROZEN);

        assertRejected(() -> ledger.transfer(alice, bob, 100), ErrorCode.DESTINATION_ACCOUNT_UNAVAILABLE);
        assertRejected(() -> ledger.transfer(bob, alice, 100), ErrorCode.ACCOUNT_NOT_ACTIVE);

        assertUnchanged(alice, 10_000, 1);
        assertUnchanged(bob, 10_000, 1);
    }

    @Test
    void aWithdrawalGoesToTheWorldAndCannotExceedTheBalance() {
        AccountSummary alice = ledger.fundedAccount(10_000);

        PostedTransfer withdrawal = posting.post(
                new PostingCommand.Withdrawal(alice.id(), euros(4_000), Channel.OPERATOR, null, "cash"));
        assertRejected(() -> posting.post(new PostingCommand.Withdrawal(alice.id(), euros(6_001), Channel.OPERATOR,
                null, "cash")), ErrorCode.INSUFFICIENT_FUNDS);

        assertThat(withdrawal.type()).isEqualTo(TransferType.WITHDRAWAL);
        assertUnchanged(alice, 6_000, 2);
    }

    @Test
    void aDepositWithAnExpectedSequenceHappensOnlyOnce() {
        // RC-26, sequentially: the seed's initial deposit is a no-op the second time.
        AccountSummary alice = ledger.fundedAccount(0);
        PostingCommand initialDeposit = new PostingCommand.Deposit(alice.id(), euros(50_000), Channel.SIMULATOR, null,
                "initial deposit", 0L);

        posting.post(initialDeposit);
        assertRejected(() -> posting.post(initialDeposit), ErrorCode.CONCURRENT_MODIFICATION);

        assertUnchanged(alice, 50_000, 1);
    }

    @Test
    void aUserHasAtMostFiveAccounts() {
        UUID owner = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            accounts.openCustomerAccount(owner, AccountProduct.CHECKING, "Account " + i, "EUR");
        }

        assertRejected(() -> accounts.openCustomerAccount(owner, AccountProduct.SAVINGS, "Sixth", "EUR"),
                ErrorCode.ACCOUNT_LIMIT_REACHED);
        assertThat(accounts.accountsOf(owner)).hasSize(5);
    }

    /** The same number with its last digit changed: the check digits no longer match. */
    private static String mistyped(String accountNumber) {
        char last = accountNumber.charAt(accountNumber.length() - 1);
        return accountNumber.substring(0, accountNumber.length() - 1) + (char) ('0' + (last - '0' + 1) % 10);
    }

    private void transferTo(AccountSummary from, String accountNumber) {
        posting.post(new PostingCommand.CustomerTransfer(from.ownerUserId(), from.id(), accountNumber, euros(100), null,
                null, Channel.WEB));
    }

    private void assertUnchanged(AccountSummary account, long balance, long entrySeq) {
        assertThat(ledger.balance(account)).as("balance").isEqualTo(balance);
        assertThat(ledger.entrySeq(account)).as("entry sequence").isEqualTo(entrySeq);
    }

    static void assertRejected(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApplicationException.class,
                ex -> assertThat(ex.code()).as(ex.getMessage()).isEqualTo(code));
    }
}
