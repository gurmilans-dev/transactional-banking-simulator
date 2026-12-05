package io.github.gurmilansdev.bankingsim.ledger.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.ledger.AccountStatus;
import io.github.gurmilansdev.bankingsim.ledger.AccountType;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostedTransfer;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand.CustomerTransfer;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand.Deposit;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand.Withdrawal;
import io.github.gurmilansdev.bankingsim.ledger.TransferPosted;
import io.github.gurmilansdev.bankingsim.ledger.TransferType;
import io.github.gurmilansdev.bankingsim.ledger.domain.Account;
import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import io.github.gurmilansdev.bankingsim.ledger.domain.LedgerEntry;
import io.github.gurmilansdev.bankingsim.ledger.domain.LedgerErrors;
import io.github.gurmilansdev.bankingsim.ledger.domain.Transfer;
import io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRef;
import io.github.gurmilansdev.bankingsim.ledger.persistence.AccountRepository;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerEntryRepository;
import io.github.gurmilansdev.bankingsim.ledger.persistence.SqlStates;
import io.github.gurmilansdev.bankingsim.ledger.persistence.TransactionLimits;
import io.github.gurmilansdev.bankingsim.ledger.persistence.TransferRepository;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxPublisher;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.shared.Uuids;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Posts transfers, following domain model §6.3 step by step, in one {@code READ COMMITTED}
 * transaction:
 * <ol>
 *   <li>validation of the command;</li>
 *   <li>(idempotency key: added in M3, by the caller's transaction);</li>
 *   <li>resolution of the accounts with projections of immutable columns, never entities;</li>
 *   <li>lock of the two account rows, in the order of {@link AccountLockOrder}, one statement each;</li>
 *   <li>checks of the mutable state, under lock: status, funds, expected sequence;</li>
 *   <li>writes: the transfer, then each account's entry with its sequence and resulting balance;</li>
 *   <li>the audit entry and the {@code TransferPosted} event, in this same transaction (ADR-0012, ADR-0007);</li>
 *   <li>commit, where the deferred trigger {@code transfer_balanced} verifies the pair of entries.</li>
 * </ol>
 * The transaction is explicit ({@link TransactionTemplate}) rather than {@code @Transactional}: its
 * boundaries, the retry after a deadlock and the translation of lock timeouts are visible here.
 */
@Service
class PostingService implements LedgerPostingApi {

    private static final Logger log = LoggerFactory.getLogger(PostingService.class);

    private static final String WORLD = "WORLD";

    private final AccountRepository accounts;

    private final TransferRepository transfers;

    private final LedgerEntryRepository entries;

    private final AccountLockOrder lockOrder;

    private final TransactionLimits limits;

    private final LedgerProperties properties;

    private final Clock clock;

    private final AuditLog audit;

    private final OutboxPublisher outbox;

    private final LedgerMetrics metrics;

    private final TransactionTemplate transaction;

    PostingService(AccountRepository accounts, TransferRepository transfers, LedgerEntryRepository entries,
            AccountLockOrder lockOrder, TransactionLimits limits, LedgerProperties properties, Clock clock,
            AuditLog audit, OutboxPublisher outbox, LedgerMetrics metrics,
            PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.entries = entries;
        this.lockOrder = lockOrder;
        this.limits = limits;
        this.properties = properties;
        this.clock = clock;
        this.audit = audit;
        this.outbox = outbox;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public PostedTransfer post(PostingCommand command) {
        return post(command, null);
    }

    @Override
    public PostedTransfer postHistorical(PostingCommand command, Instant postedAt, long expectedEntrySeq) {
        return post(command, new Historical(Objects.requireNonNull(postedAt, "postedAt"), expectedEntrySeq));
    }

    private PostedTransfer post(PostingCommand command, @Nullable Historical historical) {
        long started = System.nanoTime();
        String outcome = "failed";
        try {
            PostedTransfer posted = postWithRetry(command, historical);
            outcome = "posted";
            return posted;
        }
        catch (ApplicationException ex) {
            if (ex.code() == ErrorCode.CONCURRENT_MODIFICATION && hasPrecondition(command, historical)) {
                // A step of the seed or of the history generator found the account further on: it was
                // already applied, which is how those steps stay idempotent. Not a refusal of anyone's order.
                outcome = "already_applied";
            }
            else {
                outcome = "rejected";
                metrics.rejected(ex.code());
            }
            throw ex;
        }
        finally {
            metrics.duration(System.nanoTime() - started, outcome);
        }
    }

    /** A posting that states the entry sequence it expects: an idempotent step of a seed or a generator. */
    private static boolean hasPrecondition(PostingCommand command, @Nullable Historical historical) {
        return historical != null || (command instanceof Deposit deposit && deposit.expectedEntrySeq() != null);
    }

    private PostedTransfer postWithRetry(PostingCommand command, @Nullable Historical historical) {
        // Joined to a caller's transaction, a failure aborts that transaction: only the caller can retry.
        boolean ownTransaction = !TransactionSynchronizationManager.isActualTransactionActive();
        for (int attempt = 1;; attempt++) {
            try {
                return Objects.requireNonNull(transaction.execute(status -> postInTransaction(command, historical)));
            }
            catch (DataAccessException ex) {
                String sqlState = SqlStates.of(ex);
                if (SqlStates.DEADLOCK_DETECTED.equals(sqlState) && ownTransaction && attempt == 1) {
                    // ADR-0005: with ordered locks this means a code path violates the protocol.
                    log.error("Deadlock while posting a transfer: retrying once. A lock order was violated.", ex);
                    continue;
                }
                throw translate(ex, sqlState);
            }
        }
    }

    private RuntimeException translate(DataAccessException ex, @Nullable String sqlState) {
        if (SqlStates.LOCK_NOT_AVAILABLE.equals(sqlState)) {
            return LedgerErrors.accountBusy();
        }
        if (SqlStates.QUERY_CANCELED.equals(sqlState)) {
            return new ApplicationException(ErrorCode.SERVICE_UNAVAILABLE,
                    "The operation took longer than allowed and was cancelled.");
        }
        return ex;
    }

    private PostedTransfer postInTransaction(PostingCommand command, @Nullable Historical historical) {
        // 1. Validation.
        validate(command.amount());
        // Bounds every wait of this transaction, before the first lock.
        limits.apply(properties.lockTimeout(), properties.statementTimeout());

        return switch (command) {
            case CustomerTransfer transfer -> postCustomerTransfer(transfer, historical);
            case Deposit deposit -> postDeposit(deposit, historical);
            case Withdrawal withdrawal -> postWithdrawal(withdrawal, historical);
        };
    }

    private PostedTransfer postCustomerTransfer(CustomerTransfer command, @Nullable Historical historical) {
        // 3. Resolution, with projections of immutable columns only.
        AccountRef source = accounts.findRefById(command.sourceAccountId())
                .filter(ref -> ref.type() == AccountType.CUSTOMER && command.userId().equals(ref.ownerUserId()))
                .orElseThrow(LedgerErrors::sourceAccountNotFound);
        AccountRef destination = AccountNumber.parse(command.destinationAccountNumber())
                .flatMap(number -> accounts.findRefByAccountNumber(number.value()))
                .orElseThrow(LedgerErrors::destinationAccountNotFound);
        if (source.id().equals(destination.id())) {
            throw LedgerErrors.sameAccount();
        }
        // INV-18: WORLD, and any system account that does not accept them, receives no customer transfers.
        if (!destination.acceptsCustomerTransfers()) {
            throw LedgerErrors.destinationAccountUnavailable();
        }
        requireCurrency(command.amount(), source, destination);
        if (historical != null && destination.type() == AccountType.CUSTOMER) {
            // It would put an entry dated in the past on an account the generator is not walking in order.
            throw new IllegalArgumentException("A historical transfer can only go to a system account");
        }

        // 4. Locks; 5. checks under lock.
        Locked locked = lock(source.id(), destination.id());
        if (locked.source().status() != AccountStatus.ACTIVE) {
            throw LedgerErrors.accountNotActive();
        }
        if (locked.destination().status() != AccountStatus.ACTIVE) {
            throw LedgerErrors.destinationAccountUnavailable();
        }
        requireHistoricalOrder(locked.source(), historical);
        return write(TransferType.TRANSFER, locked, command.amount(), command.description(), command.category(),
                command, command.userId(), historical);
    }

    private PostedTransfer postDeposit(Deposit command, @Nullable Historical historical) {
        AccountRef world = world();
        AccountRef destination = customerAccount(command.destinationAccountId(), LedgerErrors::destinationAccountNotFound);
        requireCurrency(command.amount(), world, destination);

        Locked locked = lock(world.id(), destination.id());
        if (locked.destination().status() == AccountStatus.CLOSED) {
            throw LedgerErrors.accountNotActive();
        }
        // The seed's precondition (RC-26): decided under the lock, so two seeds cannot both pass it.
        if (command.expectedEntrySeq() != null && locked.destination().entrySeq() != command.expectedEntrySeq()) {
            throw LedgerErrors.entrySequenceChanged();
        }
        requireHistoricalOrder(locked.destination(), historical);
        return write(TransferType.DEPOSIT, locked, command.amount(), command.description(), null, command,
                command.initiatedByUserId(), historical);
    }

    private PostedTransfer postWithdrawal(Withdrawal command, @Nullable Historical historical) {
        AccountRef source = customerAccount(command.sourceAccountId(), LedgerErrors::sourceAccountNotFound);
        AccountRef world = world();
        requireCurrency(command.amount(), source, world);

        Locked locked = lock(source.id(), world.id());
        if (locked.source().status() == AccountStatus.CLOSED) {
            throw LedgerErrors.accountNotActive();
        }
        requireHistoricalOrder(locked.source(), historical);
        return write(TransferType.WITHDRAWAL, locked, command.amount(), command.description(), null, command,
                command.initiatedByUserId(), historical);
    }

    /**
     * The rules of a posting dated in the past (domain model §12, DI-29), checked under the lock of the
     * customer account. The expected sequence makes each step of a generator idempotent: a second run,
     * or a concurrent one, finds the account further on and stops. Chronological order keeps the entry
     * number and the date of the account aligned.
     */
    private void requireHistoricalOrder(Account customerAccount, @Nullable Historical historical) {
        if (historical == null) {
            return;
        }
        if (customerAccount.entrySeq() != historical.expectedEntrySeq()) {
            throw LedgerErrors.entrySequenceChanged();
        }
        if (historical.postedAt().isAfter(clock.instant())) {
            throw new IllegalArgumentException("A historical posting cannot be dated in the future");
        }
        Instant last = entries.findLastPostedAt(customerAccount.getId());
        if (last != null && historical.postedAt().isBefore(last)) {
            throw new IllegalArgumentException("Historical postings must be in chronological order on the account");
        }
    }

    /** 6. Writes: the transfer first (the entries reference it), then one entry per account. */
    private PostedTransfer write(TransferType type, Locked locked, Money amount, @Nullable String description,
            @Nullable String category, PostingCommand command, @Nullable UUID initiatedBy,
            @Nullable Historical historical) {
        if (!locked.source().canDebit(amount)) {
            throw LedgerErrors.insufficientFunds();
        }
        Instant postedAt = historical != null ? historical.postedAt() : clock.instant();
        Transfer transfer = transfers.save(new Transfer(Uuids.v7(postedAt), type, locked.source().getId(),
                locked.destination().getId(), amount, description, category, command.channel(), initiatedBy,
                postedAt));
        LedgerEntry debit = entries.save(locked.source().debit(transfer, amount, postedAt));
        LedgerEntry credit = entries.save(locked.destination().credit(transfer, amount, postedAt));
        // Sends the INSERTs and UPDATEs now rather than at commit: a violated constraint surfaces here,
        // inside the posting, and plain SQL reads later in the same transaction see the new rows.
        entries.flush();
        PostedTransfer posted = transfer.toPosted();
        // 7. The trace of the transfer, in this same transaction: committed with it, or not at all.
        audit.record(AuditEvent.success(initiatedBy, "TRANSFER_POSTED", "TRANSFER", posted.id())
                .with(Map.of("type", type.name(), "amountMinor", amount.amountMinor(), "currency", amount.currencyCode(),
                        "channel", command.channel().name())));
        // And the event for whoever reacts to it (analytics, later notifications): stored now, delivered later.
        // If this transaction is rolled back, the event never existed (INV-17).
        outbox.publish(TransferPosted.EVENT_TYPE, TransferPosted.SCHEMA_VERSION, TransferPosted.AGGREGATE_TYPE, posted.id(),
                new TransferPosted(posted.id(), type.name(), party(locked.source()), party(locked.destination()),
                        amount.amountMinor(), amount.currencyCode(), category, description, null, postedAt,
                        command.channel().name(), initiatedBy, List.of(entry(debit), entry(credit))));
        // Counted when the transaction commits: here, or the caller's one this posting has joined.
        metrics.posted(type, command.channel(), amount);
        return posted;
    }

    private static TransferPosted.Party party(Account account) {
        return new TransferPosted.Party(account.getId(), account.ownerUserId());
    }

    private static TransferPosted.Entry entry(LedgerEntry entry) {
        return new TransferPosted.Entry(entry.id(), entry.accountId(), entry.direction().name(), entry.accountSeq());
    }

    /** One locking statement per account, in the order decided by {@link AccountLockOrder}. */
    private Locked lock(UUID sourceId, UUID destinationId) {
        Map<UUID, Account> locked = new HashMap<>();
        long started = System.nanoTime();
        try {
            for (UUID id : lockOrder.of(sourceId, destinationId)) {
                locked.put(id, accounts.findByIdForUpdate(id).orElseThrow());
            }
        }
        finally {
            // Also when the wait ends in a lock timeout: that is the contention the metric is for.
            metrics.lockWait(System.nanoTime() - started);
        }
        return new Locked(locked.get(sourceId), locked.get(destinationId));
    }

    private void validate(Money amount) {
        if (!properties.enabledCurrencies().contains(amount.currencyCode())) {
            throw LedgerErrors.unsupportedCurrency(amount.currencyCode());
        }
        if (amount.amountMinor() > properties.maxAmountMinor()) {
            throw LedgerErrors.amountLimitExceeded();
        }
    }

    private static void requireCurrency(Money amount, AccountRef source, AccountRef destination) {
        if (!source.currency().equals(amount.currencyCode()) || !destination.currency().equals(amount.currencyCode())) {
            throw LedgerErrors.currencyMismatch();
        }
    }

    private AccountRef world() {
        return accounts.findRefBySystemCode(WORLD).orElseThrow();
    }

    private AccountRef customerAccount(UUID accountId, Supplier<ApplicationException> notFound) {
        return accounts.findRefById(accountId).filter(ref -> ref.type() == AccountType.CUSTOMER).orElseThrow(notFound);
    }

    /** A posting dated in the past, with the number of entries the customer account must have before it. */
    private record Historical(Instant postedAt, long expectedEntrySeq) {
    }

    private record Locked(Account source, Account destination) {
    }
}
