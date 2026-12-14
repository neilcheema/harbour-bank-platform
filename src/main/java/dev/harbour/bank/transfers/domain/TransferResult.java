package dev.harbour.bank.transfers.domain;

/**
 * The outcome of asking for a transfer: the transfer, and whether this call created it
 * ({@code replayed == false}, HTTP 201) or found it already done ({@code replayed == true}, HTTP 200).
 */
public record TransferResult(Transfer transfer, boolean replayed) {}
