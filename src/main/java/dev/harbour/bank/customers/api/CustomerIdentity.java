package dev.harbour.bank.customers.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Answers "which customer is this login?" for other modules (the security package's ownership checks).
 * Kept apart from {@link CustomerDirectory} so each interface has one job.
 */
public interface CustomerIdentity {

    /** The customer profile linked to the given JWT subject, if the person has created one. */
    Optional<UUID> findCustomerId(String authSubject);
}
