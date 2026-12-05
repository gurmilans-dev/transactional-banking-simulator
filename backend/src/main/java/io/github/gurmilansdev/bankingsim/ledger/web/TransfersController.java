package io.github.gurmilansdev.bankingsim.ledger.web;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostedTransfer;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.ledger.domain.AccountNumber;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.PayeeRow;
import io.github.gurmilansdev.bankingsim.ledger.persistence.LedgerReadQueries.TransferRow;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.CreateTransferRequest;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.PayeeResponse;
import io.github.gurmilansdev.bankingsim.ledger.web.LedgerDtos.TransferResponse;
import io.github.gurmilansdev.bankingsim.platform.idempotency.Idempotency;
import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Transfers and payee check (API specification §11.4, §11.5). */
@RestController
class TransfersController {

    private final LedgerPostingApi posting;

    private final LedgerReadQueries reads;

    private final Idempotency idempotency;

    private final PartyNames names;

    private final AuditLog audit;

    TransfersController(LedgerPostingApi posting, LedgerReadQueries reads, Idempotency idempotency, PartyNames names,
            AuditLog audit) {
        this.posting = posting;
        this.reads = reads;
        this.idempotency = idempotency;
        this.names = names;
        this.audit = audit;
    }

    /**
     * Synchronous: a 201 means the money has moved. Idempotency key, posting and saved response are
     * one transaction, so a failure leaves neither a transfer nor a consumed key.
     */
    @PostMapping("/api/v1/transfers")
    @RequiresCurrentAuthorization
    ResponseEntity<String> create(@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key,
            @Valid @RequestBody CreateTransferRequest request, CurrentUser user) {
        String idempotencyKey = Idempotency.requireKey(key);
        if (AccountNumber.parse(request.destinationAccountNumber()).isEmpty()) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED,
                    "destinationAccountNumber: not a valid account number (format or check digits).");
        }
        try {
            return post(idempotencyKey, request, user);
        }
        catch (ApplicationException ex) {
            if (ex.code().status() == 422) {
                // A refused transfer is recorded here, after its transaction has been rolled back, in a
                // transaction of its own (ADR-0012): never from inside the one that is failing.
                audit.recordOnItsOwn(AuditEvent.failure(user.id(), "TRANSFER_REJECTED", "ACCOUNT", request.sourceAccountId())
                        .with(Map.of("code", ex.code().name())));
            }
            throw ex;
        }
    }

    private ResponseEntity<String> post(String idempotencyKey, CreateTransferRequest request, CurrentUser user) {
        return idempotency.execute(user.id(), idempotencyKey, "transfers.create", request, () -> {
            PostedTransfer posted = posting.post(new PostingCommand.CustomerTransfer(user.id(), request.sourceAccountId(),
                    request.destinationAccountNumber(), request.amount().toMoney(), request.description(),
                    request.category(), Channel.WEB));
            // Read inside the same transaction: the saved body has the names as they are now (§11.5). A
            // replay sends these saved bytes; it never asks the directory again (ADR-0006).
            TransferRow transfer = reads.transfer(posted.id()).orElseThrow();
            TransferResponse body = TransferResponse.of(transfer, user.id(), partiesOf(transfer, user));
            return idempotency.response(201, "/api/v1/transfers/" + posted.id(), body, "transfer", posted.id());
        }).toEntity();
    }

    /** Visible to the owners of the source or of the destination account; to anyone else, 404. */
    @GetMapping("/api/v1/transfers/{transferId}")
    TransferResponse get(@PathVariable UUID transferId, CurrentUser user) {
        Optional<TransferRow> transfer = reads.transfer(transferId)
                .filter(row -> user.id().equals(row.source().ownerUserId())
                        || user.id().equals(row.destination().ownerUserId()));
        if (transfer.isEmpty()) {
            // DI-20: the same 404 and the same audit entry for a missing transfer and for someone else's.
            audit.recordOnItsOwn(AuditEvent.failure(user.id(), "RESOURCE_NOT_FOUND_OR_DENIED", "TRANSFER", transferId));
            throw new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "No such transfer.");
        }
        return TransferResponse.of(transfer.get(), user.id(), partiesOf(transfer.get(), user));
    }

    /**
     * {@code canReceive: false} for WORLD and for frozen or closed accounts (specification §11.4). The
     * holder's name is masked unless the account is the caller's own.
     */
    @GetMapping("/api/v1/payees/{accountNumber}")
    PayeeResponse payee(@PathVariable String accountNumber, CurrentUser user) {
        AccountNumber number = AccountNumber.parse(accountNumber).orElseThrow(() -> new ApplicationException(
                ErrorCode.VALIDATION_FAILED, "Not a valid account number (format or check digits)."));
        PayeeRow payee = reads.payee(number.value())
                .orElseThrow(() -> new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "No account has that number."));
        String holderName = names.of(List.of(payee.account()), user.id()).nameOf(payee.account());
        return new PayeeResponse(payee.account().accountNumber(), holderName, payee.currency(), payee.canReceive());
    }

    private PartyNames.Resolved partiesOf(TransferRow transfer, CurrentUser user) {
        return names.of(List.of(transfer.source(), transfer.destination()), user.id());
    }
}
