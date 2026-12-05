package io.github.gurmilansdev.bankingsim.ledger.domain;

import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;

/** The rejections of the ledger, with the codes of the API specification §7.1. */
public final class LedgerErrors {

    private LedgerErrors() {
    }

    public static ApplicationException insufficientFunds() {
        return new ApplicationException(ErrorCode.INSUFFICIENT_FUNDS,
                "The source account balance does not cover the requested amount.");
    }

    public static ApplicationException sourceAccountNotFound() {
        return new ApplicationException(ErrorCode.SOURCE_ACCOUNT_NOT_FOUND,
                "The source account does not exist or does not belong to the user.");
    }

    public static ApplicationException destinationAccountNotFound() {
        return new ApplicationException(ErrorCode.DESTINATION_ACCOUNT_NOT_FOUND, "No account has that number.");
    }

    public static ApplicationException destinationAccountUnavailable() {
        return new ApplicationException(ErrorCode.DESTINATION_ACCOUNT_UNAVAILABLE,
                "The destination account cannot receive this transfer.");
    }

    public static ApplicationException accountNotActive() {
        return new ApplicationException(ErrorCode.ACCOUNT_NOT_ACTIVE, "The account is frozen or closed.");
    }

    public static ApplicationException sameAccount() {
        return new ApplicationException(ErrorCode.SAME_ACCOUNT_TRANSFER,
                "Source and destination are the same account.");
    }

    public static ApplicationException currencyMismatch() {
        return new ApplicationException(ErrorCode.CURRENCY_MISMATCH,
                "The accounts and the amount are not all in the same currency.");
    }

    public static ApplicationException unsupportedCurrency(String currency) {
        return new ApplicationException(ErrorCode.UNSUPPORTED_CURRENCY, "Currency not enabled: " + currency + ".");
    }

    public static ApplicationException amountLimitExceeded() {
        return new ApplicationException(ErrorCode.AMOUNT_LIMIT_EXCEEDED,
                "The amount exceeds the maximum allowed for one operation.");
    }

    public static ApplicationException accountLimitReached() {
        return new ApplicationException(ErrorCode.ACCOUNT_LIMIT_REACHED, "The user already has five accounts.");
    }

    public static ApplicationException accountBusy() {
        return new ApplicationException(ErrorCode.ACCOUNT_BUSY,
                "The account is busy with other operations. Retry with the same idempotency key.");
    }

    public static ApplicationException entrySequenceChanged() {
        return new ApplicationException(ErrorCode.CONCURRENT_MODIFICATION,
                "The account has changed since the operation was prepared.");
    }
}
