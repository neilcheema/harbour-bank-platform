package dev.harbour.bank.shared.events;

/** Topic names. Constants (not an enum) so they can be used inside annotations such as {@code @KafkaListener}. */
public final class Topics {

    public static final String TRANSFERS = "harbour.transfers.events";
    public static final String ACCOUNTS = "harbour.accounts.events";

    /** Where a consumer sends a message it cannot process: the original topic name plus ".DLT". */
    public static final String TRANSFERS_DLT = TRANSFERS + ".DLT";
    public static final String ACCOUNTS_DLT = ACCOUNTS + ".DLT";

    private Topics() {}
}
