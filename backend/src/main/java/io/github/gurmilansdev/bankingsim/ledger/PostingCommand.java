package io.github.gurmilansdev.bankingsim.ledger;

import java.util.Objects;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.shared.Money;
import org.jspecify.annotations.Nullable;

/**
 * A request to post a transfer to the ledger (domain model §6.1). Each kind has its own source and
 * destination rules; the amount is always strictly positive.
 */
public sealed interface PostingCommand {

    Money amount();

    Channel channel();

    /**
     * A transfer ordered by a customer, from one of their accounts to another account that accepts
     * transfers from customers, identified by its account number.
     */
    record CustomerTransfer(UUID userId, UUID sourceAccountId, String destinationAccountNumber, Money amount,
            @Nullable String description, @Nullable String category, Channel channel) implements PostingCommand {

        public CustomerTransfer {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(sourceAccountId, "sourceAccountId");
            Objects.requireNonNull(destinationAccountNumber, "destinationAccountNumber");
            requirePositive(amount);
            Objects.requireNonNull(channel, "channel");
        }
    }

    /**
     * Money entering the bank: from the WORLD system account to a customer account. The optional
     * precondition makes the deposit happen only if the account has exactly that many entries,
     * checked under the account lock: an idempotent step for the demo seed (RC-26).
     */
    record Deposit(UUID destinationAccountId, Money amount, Channel channel, @Nullable UUID initiatedByUserId,
            @Nullable String description, @Nullable Long expectedEntrySeq) implements PostingCommand {

        public Deposit {
            Objects.requireNonNull(destinationAccountId, "destinationAccountId");
            requirePositive(amount);
            Objects.requireNonNull(channel, "channel");
        }
    }

    /** Money leaving the bank: from a customer account to the WORLD system account. */
    record Withdrawal(UUID sourceAccountId, Money amount, Channel channel, @Nullable UUID initiatedByUserId,
            @Nullable String description) implements PostingCommand {

        public Withdrawal {
            Objects.requireNonNull(sourceAccountId, "sourceAccountId");
            requirePositive(amount);
            Objects.requireNonNull(channel, "channel");
        }
    }

    private static void requirePositive(Money amount) {
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("The amount of a transfer must be positive: " + amount);
        }
    }
}
