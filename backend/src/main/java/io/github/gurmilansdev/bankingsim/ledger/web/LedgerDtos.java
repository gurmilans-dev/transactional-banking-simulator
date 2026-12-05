package io.github.gurmilansdev.bankingsim.ledger.web;

import java.util.List;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.MovementRow;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.Party;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.TransferRow;
import io.github.gurmilansdev.bankingsim.platform.web.ApiFormat;
import io.github.gurmilansdev.bankingsim.platform.web.MoneyJson;
import io.github.gurmilansdev.bankingsim.shared.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/** Request and response bodies of the accounts and transfers API (specification §10, §11.3–11.5). */
final class LedgerDtos {

    private LedgerDtos() {
    }

    record OpenAccountRequest(@NotNull AccountProduct product, @Nullable @Size(min = 1, max = 120) String displayName,
            @Nullable @Pattern(regexp = "[A-Z]{3}") String currency) {
    }

    record AccountResponse(String id, String accountNumber, String displayName, @Nullable String product,
            String currency, MoneyJson balance, String status, String openedAt) {

        static AccountResponse of(AccountSummary account) {
            return new AccountResponse(account.id().toString(), account.accountNumber(), account.displayName(),
                    account.product() == null ? null : account.product().name(), account.balance().currencyCode(),
                    MoneyJson.of(account.balance()), account.status().name(), ApiFormat.instant(account.openedAt()));
        }
    }

    record AccountList(List<AccountResponse> items) {
    }

    record CreateTransferRequest(@NotNull UUID sourceAccountId, @NotBlank String destinationAccountNumber,
            @NotNull @Valid MoneyJson amount, @Nullable @Size(max = 140) String description,
            @Nullable @Pattern(regexp = "SALARY|HOUSING|UTILITIES|GROCERIES|DINING|TRANSPORT|HEALTH|LEISURE|SHOPPING|TRANSFER|OTHER")
            String category) {
    }

    /**
     * One side of a transfer (specification §10.2). {@code displayName} is the holder's name, from the
     * directory (DI-33): in full for the caller's own accounts, masked otherwise; a system account shows
     * its own name. {@code ownedByCaller} compares the owner with the authenticated user.
     */
    record PartyRef(String accountNumber, String displayName, boolean ownedByCaller) {

        static PartyRef of(Party party, UUID caller, PartyNames.Resolved names) {
            return new PartyRef(party.accountNumber(), names.nameOf(party), caller.equals(party.ownerUserId()));
        }
    }

    record TransferResponse(String id, String type, PartyRef source, PartyRef destination, MoneyJson amount,
            @Nullable String description, @Nullable String category, String postedAt,
            @Nullable String reversesTransferId) {

        static TransferResponse of(TransferRow transfer, UUID caller, PartyNames.Resolved names) {
            return new TransferResponse(transfer.id().toString(), transfer.type(),
                    PartyRef.of(transfer.source(), caller, names), PartyRef.of(transfer.destination(), caller, names),
                    MoneyJson.of(Money.of(transfer.amountMinor(), transfer.currency())), transfer.description(),
                    transfer.category(), ApiFormat.instant(transfer.postedAt()),
                    transfer.reversesTransferId() == null ? null : transfer.reversesTransferId().toString());
        }
    }

    record MovementResponse(long sequence, String transferId, String type, String direction, MoneyJson amount,
            MoneyJson balanceAfter, PartyRef counterparty, @Nullable String description, @Nullable String category,
            String postedAt) {

        static MovementResponse of(MovementRow movement, UUID caller, PartyNames.Resolved names) {
            return new MovementResponse(movement.sequence(), movement.transferId().toString(), movement.type(),
                    movement.direction(), MoneyJson.of(Money.of(movement.amountMinor(), movement.currency())),
                    MoneyJson.of(Money.of(movement.balanceAfterMinor(), movement.currency())),
                    PartyRef.of(movement.counterparty(), caller, names), movement.description(), movement.category(),
                    ApiFormat.instant(movement.postedAt()));
        }
    }

    record MovementPage(List<MovementResponse> items, @Nullable String nextCursor) {
    }

    record PayeeResponse(String accountNumber, String holderName, String currency, boolean canReceive) {
    }
}
