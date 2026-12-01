package dev.harbour.bank.shared.error;

/** The request itself is malformed (for example a page size of 0). Reported as HTTP 400. */
public final class InvalidRequestException extends ApiException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
