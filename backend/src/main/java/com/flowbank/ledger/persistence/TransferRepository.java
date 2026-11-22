package com.flowbank.ledger.persistence;

import java.util.UUID;

import com.flowbank.ledger.domain.Transfer;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {
}
