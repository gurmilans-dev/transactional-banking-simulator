package io.github.gurmilansdev.bankingsim.ledger.domain;

import java.time.Instant;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.PostedTransfer;
import io.github.gurmilansdev.bankingsim.ledger.TransferType;
import io.github.gurmilansdev.bankingsim.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * A transfer (domain model §2.2): who moved how much, from where to where, why and when. It has no
 * state: if it exists, it happened. Never updated nor deleted (INV-06), hence {@link Immutable}.
 */
@Entity
@Immutable
@Table(name = "transfer", schema = "ledger")
public class Transfer implements Persistable<UUID> {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TransferType type;

    @Column(name = "source_account_id", nullable = false)
    private UUID sourceAccountId;

    @Column(name = "destination_account_id", nullable = false)
    private UUID destinationAccountId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 140)
    private @Nullable String description;

    @Column(length = 24)
    private @Nullable String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Channel channel;

    @Column(name = "initiated_by_user_id")
    private @Nullable UUID initiatedByUserId;

    @Column(name = "reverses_transfer_id")
    private @Nullable UUID reversesTransferId;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Transient
    private boolean isNew;

    protected Transfer() {
        // for JPA
    }

    public Transfer(UUID id, TransferType type, UUID sourceAccountId, UUID destinationAccountId, Money amount,
            @Nullable String description, @Nullable String category, Channel channel,
            @Nullable UUID initiatedByUserId, Instant postedAt) {
        this.id = id;
        this.type = type;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.amountMinor = amount.amountMinor();
        this.currency = amount.currencyCode();
        this.description = description;
        this.category = category;
        this.channel = channel;
        this.initiatedByUserId = initiatedByUserId;
        this.postedAt = postedAt;
        this.isNew = true;
    }

    public PostedTransfer toPosted() {
        return new PostedTransfer(id, type, sourceAccountId, destinationAccountId, Money.of(amountMinor, currency),
                description, category, postedAt);
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Transfer transfer && id.equals(transfer.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
