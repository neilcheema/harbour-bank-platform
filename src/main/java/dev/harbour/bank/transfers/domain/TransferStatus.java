package dev.harbour.bank.transfers.domain;

/**
 * Only COMPLETED exists today: a transfer either happens completely or leaves no trace (its row is
 * written in the same transaction as the money movement). Week 7's fraud rules add states such as
 * HELD, which is why the column and the enum exist now.
 */
public enum TransferStatus {
    COMPLETED
}
