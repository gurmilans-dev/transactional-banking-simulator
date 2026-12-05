package io.github.gurmilansdev.bankingsim.ledger.persistence;

import java.util.UUID;

import io.github.gurmilansdev.bankingsim.ledger.domain.Transfer;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {
}
