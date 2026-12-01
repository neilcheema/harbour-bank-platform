package dev.harbour.bank.ledger.domain;

/**
 * Which side of the books a posting is on. Convention used everywhere in this project (the bank's
 * point of view): a CREDIT to a customer account <em>increases</em> the customer's balance, a DEBIT
 * decreases it. A customer's money is a liability of the bank, and liabilities grow with credits.
 */
public enum Direction {
    DEBIT,
    CREDIT;

    public Direction opposite() {
        return this == DEBIT ? CREDIT : DEBIT;
    }
}
