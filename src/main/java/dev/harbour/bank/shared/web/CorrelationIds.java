package dev.harbour.bank.shared.web;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Decides which correlation id a request gets. A client may send its own (so a call can be traced across
 * systems), but only if it is short and made of safe characters. Otherwise an attacker could put newlines
 * or markup in it and forge log lines ("log injection"). Separate from the servlet filter so it can be
 * tested without a web server.
 */
public final class CorrelationIds {

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private CorrelationIds() {}

    /** The incoming header if it is acceptable, otherwise a fresh id. */
    public static String resolve(String incoming) {
        if (incoming != null && SAFE.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString();
    }
}
