package io.github.gurmilansdev.bankingsim.ledger;

/** The life cycle of an account (domain model §11). FROZEN accounts take no part in transfers ordered by customers; CLOSED accounts hold no money and receive no entries. */
public enum AccountStatus {

    ACTIVE, FROZEN, CLOSED
}
