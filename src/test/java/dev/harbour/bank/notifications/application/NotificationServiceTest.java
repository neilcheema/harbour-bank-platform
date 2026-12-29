package dev.harbour.bank.notifications.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationType;
import dev.harbour.bank.notifications.infra.InMemoryNotificationRepository;
import dev.harbour.bank.notifications.infra.InMemoryProcessedEvents;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.events.DomainEvent;
import dev.harbour.bank.shared.events.LowBalanceDetected;
import dev.harbour.bank.shared.events.TransferCompleted;
import dev.harbour.bank.shared.paging.PageResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationServiceTest {

    private final ObjectMapper json = JsonMapper.builder()
            .findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    private final Clock clock = Clock.fixed(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC);
    private final InMemoryNotificationRepository store = new InMemoryNotificationRepository();
    private final NotificationService service =
            new NotificationService(store, new InMemoryProcessedEvents(), json, clock);

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private IncomingEvent incoming(UUID eventId, DomainEvent event) throws Exception {
        return new IncomingEvent(eventId, event.eventType(), json.writeValueAsString(event));
    }

    private TransferCompleted aliceToBob() {
        return new TransferCompleted(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                alice,
                bob,
                "HB-1000000018",
                "HB-1000000019",
                new BigDecimal("25.00"),
                "CAD",
                clock.instant());
    }

    @Test
    void aTransferNotifiesTheSenderAndTheReceiver() throws Exception {
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));

        assertThat(store.all()).hasSize(2);
        Notification sent = only(alice);
        Notification received = only(bob);
        assertThat(sent.type()).isEqualTo(NotificationType.TRANSFER_SENT);
        assertThat(sent.message()).contains("25.00 CAD").contains("****0018").contains("****0019");
        assertThat(received.type()).isEqualTo(NotificationType.TRANSFER_RECEIVED);
        assertThat(received.message()).contains("25.00 CAD").contains("****0019");
    }

    @Test
    void theReceiverIsNeverToldTheSendersAccountNumber() throws Exception {
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));

        assertThat(only(bob).message()).doesNotContain("0018").doesNotContain("HB-");
    }

    @Test
    void fullAccountNumbersAreNeverShownToAnyone() throws Exception {
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));

        assertThat(store.all()).allSatisfy(n -> assertThat(n.message()).doesNotContain("HB-1000000018"));
    }

    @Test
    void theSameEventDeliveredTwiceNotifiesOnlyOnce() throws Exception {
        IncomingEvent event = incoming(UUID.randomUUID(), aliceToBob());

        service.handle(event);
        service.handle(event);
        service.handle(event);

        assertThat(store.all()).hasSize(2);
        assertThat(service.duplicatesIgnored()).isEqualTo(2);
    }

    @Test
    void twoDifferentEventsAreBothHandled() throws Exception {
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));

        assertThat(store.all()).hasSize(4);
        assertThat(service.duplicatesIgnored()).isZero();
    }

    @Test
    void aLowBalanceEventNotifiesTheAccountOwner() throws Exception {
        LowBalanceDetected event = new LowBalanceDetected(
                UUID.randomUUID(), alice, "HB-1000000018", new BigDecimal("90.00"), "CAD", new BigDecimal("100.00"), clock.instant());

        service.handle(incoming(UUID.randomUUID(), event));

        assertThat(store.all()).hasSize(1);
        Notification n = only(alice);
        assertThat(n.type()).isEqualTo(NotificationType.LOW_BALANCE);
        assertThat(n.message()).contains("****0018").contains("90.00 CAD").contains("100.00 CAD");
    }

    @Test
    void anEventTypeThisConsumerDoesNotKnowIsIgnored() {
        service.handle(new IncomingEvent(UUID.randomUUID(), "SomethingNew", "{}"));

        assertThat(store.all()).isEmpty();
    }

    @Test
    void anUnreadablePayloadIsPoisonAndIsNotRecordedAsHandled() throws Exception {
        UUID eventId = UUID.randomUUID();

        assertThatThrownBy(() -> service.handle(new IncomingEvent(eventId, "TransferCompleted", "not json")))
                .isInstanceOf(PoisonMessageException.class);
        assertThatThrownBy(() -> service.handle(new IncomingEvent(eventId, "TransferCompleted", "{\"amount\": \"lots\"}")))
                .isInstanceOf(PoisonMessageException.class);

        // The same id, now with a good payload, is still processed: the bad attempts did not use it up.
        service.handle(new IncomingEvent(eventId, "TransferCompleted", json.writeValueAsString(aliceToBob())));
        assertThat(store.all()).hasSize(2);
    }

    @Test
    void aMessageMissingARequiredFieldIsPoisonToo() {
        assertThatThrownBy(() -> service.handle(new IncomingEvent(UUID.randomUUID(), "TransferCompleted", "{}")))
                .isInstanceOf(PoisonMessageException.class)
                .hasMessageContaining("missing a required field");
        assertThatThrownBy(() -> service.handle(new IncomingEvent(UUID.randomUUID(), "LowBalanceDetected", "{}")))
                .isInstanceOf(PoisonMessageException.class);
        assertThat(store.all()).isEmpty();
    }

    @Test
    void listingIsNewestFirstAndPaged() {
        for (int i = 0; i < 5; i++) {
            store.insertIfAbsent(new Notification(
                    UUID.randomUUID(), alice, NotificationType.LOW_BALANCE, "t", "m" + i, UUID.randomUUID(),
                    Instant.parse("2026-03-01T12:00:00Z").plusSeconds(i)));
        }

        PageResult<Notification> first = service.list(alice, 0, 2);
        PageResult<Notification> last = service.list(alice, 2, 2);

        assertThat(first.items()).extracting(Notification::message).containsExactly("m4", "m3");
        assertThat(last.items()).extracting(Notification::message).containsExactly("m0");
        assertThat(first.totalItems()).isEqualTo(5);
        assertThat(first.totalPages()).isEqualTo(3);
    }

    @Test
    void aCustomerOnlyEverSeesTheirOwn() throws Exception {
        service.handle(incoming(UUID.randomUUID(), aliceToBob()));

        assertThat(service.list(alice, 0, 10).items()).hasSize(1);
        assertThat(service.list(UUID.randomUUID(), 0, 10).items()).isEmpty();
    }

    @Test
    void pageAndSizeAreValidated() {
        assertThatThrownBy(() -> service.list(alice, -1, 10)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.list(alice, 0, 0)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.list(alice, 0, NotificationService.MAX_PAGE_SIZE + 1))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void accountNumbersAreMaskedToTheirLastFourCharacters() {
        assertThat(NotificationService.masked("HB-1000000018")).isEqualTo("****0018");
        assertThat(NotificationService.masked("12")).isEqualTo("****12");
    }

    private Notification only(UUID customer) {
        List<Notification> mine = store.all().stream().filter(n -> n.customerId().equals(customer)).toList();
        assertThat(mine).hasSize(1);
        return mine.get(0);
    }
}
