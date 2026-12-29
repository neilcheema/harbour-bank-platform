package dev.harbour.bank.notifications.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationRepository;
import dev.harbour.bank.notifications.domain.NotificationType;
import dev.harbour.bank.notifications.domain.ProcessedEvents;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.events.LowBalanceDetected;
import dev.harbour.bank.shared.events.TransferCompleted;
import dev.harbour.bank.shared.paging.PageResult;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns events into notifications, exactly once per event.
 *
 * <p><b>Idempotent consumer.</b> Kafka guarantees at-least-once delivery, so the same event can arrive
 * twice (a relay retry, a consumer restart before its offset was saved). {@link #handle} first records the
 * event id in {@code processed_events}; if that insert says "already there", it stops. The record and the
 * notifications are written in ONE transaction: if anything fails, the record is rolled back too, so the
 * retry starts clean.
 */
@Service
public class NotificationService {

    static final String CONSUMER = "notifications";
    static final int MAX_PAGE_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final ProcessedEvents processed;
    private final ObjectMapper json;
    private final Clock clock;
    private final AtomicLong duplicatesIgnored = new AtomicLong();

    public NotificationService(
            NotificationRepository notifications, ProcessedEvents processed, ObjectMapper json, Clock clock) {
        this.notifications = notifications;
        this.processed = processed;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public void handle(IncomingEvent event) {
        // Parse BEFORE recording the event: a message we cannot read must not be marked as handled.
        List<Notification> toStore = switch (event.eventType()) {
            case TransferCompleted.TYPE -> forTransfer(event, read(event, TransferCompleted.class));
            case LowBalanceDetected.TYPE -> forLowBalance(event, read(event, LowBalanceDetected.class));
            default -> {
                log.debug("Ignoring event {} of type {}: nothing to notify", event.eventId(), event.eventType());
                yield List.of();
            }
        };
        if (toStore.isEmpty()) {
            return;
        }
        if (!processed.markProcessed(CONSUMER, event.eventId(), clock.instant())) {
            duplicatesIgnored.incrementAndGet();
            log.info("Event {} was already handled; ignoring the duplicate", event.eventId());
            return;
        }
        toStore.forEach(notifications::insertIfAbsent);
    }

    @Transactional(readOnly = true)
    public PageResult<Notification> list(UUID customerId, int page, int size) {
        if (page < 0) {
            throw new InvalidRequestException("page must be 0 or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return PageResult.of(notifications.findPage(customerId, page, size), page, size, notifications.count(customerId));
    }

    /** How many already-handled events arrived again since startup. Handy in tests and, later, as a metric. */
    public long duplicatesIgnored() {
        return duplicatesIgnored.get();
    }

    private <T> T read(IncomingEvent event, Class<T> type) {
        try {
            return json.readValue(event.payload(), type);
        } catch (JsonProcessingException e) {
            throw new PoisonMessageException("Event %s is not a valid %s".formatted(event.eventId(), event.eventType()), e);
        }
    }

    /** A message that parses but lacks a field we need can never succeed: treat it as poison, not as a bug to retry. */
    private static void requireAll(IncomingEvent event, Object... required) {
        for (Object value : required) {
            if (value == null) {
                throw new PoisonMessageException("Event %s (%s) is missing a required field".formatted(event.eventId(), event.eventType()));
            }
        }
    }

    private List<Notification> forTransfer(IncomingEvent event, TransferCompleted t) {
        requireAll(event, t.fromCustomerId(), t.toCustomerId(), t.fromAccountNumber(), t.toAccountNumber(), t.amount(), t.currency());
        UUID eventId = event.eventId();
        String amount = "%s %s".formatted(t.amount().toPlainString(), t.currency());
        Notification sent = new Notification(
                UUID.randomUUID(),
                t.fromCustomerId(),
                NotificationType.TRANSFER_SENT,
                "Transfer sent",
                "You sent %s from account %s to account %s.".formatted(amount, masked(t.fromAccountNumber()), masked(t.toAccountNumber())),
                eventId,
                clock.instant());
        Notification received = new Notification(
                UUID.randomUUID(),
                t.toCustomerId(),
                NotificationType.TRANSFER_RECEIVED,
                "Transfer received",
                "You received %s in account %s.".formatted(amount, masked(t.toAccountNumber())),
                eventId,
                clock.instant());
        return List.of(sent, received);
    }

    private List<Notification> forLowBalance(IncomingEvent event, LowBalanceDetected e) {
        requireAll(event, e.customerId(), e.accountNumber(), e.balance(), e.currency(), e.threshold());
        UUID eventId = event.eventId();
        return List.of(new Notification(
                UUID.randomUUID(),
                e.customerId(),
                NotificationType.LOW_BALANCE,
                "Low balance",
                "The balance of account %s is %s %s, below your alert level of %s %s."
                        .formatted(masked(e.accountNumber()), e.balance().toPlainString(), e.currency(), e.threshold().toPlainString(), e.currency()),
                eventId,
                clock.instant()));
    }

    /** "HB-1000000018" becomes "****0018": notifications are shown on screens and in logs, so show only the tail. */
    static String masked(String accountNumber) {
        int tail = Math.min(4, accountNumber.length());
        return "****" + accountNumber.substring(accountNumber.length() - tail);
    }
}
