package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.notifications.application.IncomingEvent;
import dev.harbour.bank.notifications.application.NotificationService;
import dev.harbour.bank.shared.events.TransferCompleted;
import dev.harbour.bank.support.Auth;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The consumer half of Week 6 without Kafka: events are handed to the service directly (exactly what the
 * Kafka listener does), and the notifications are read through the real HTTP API and security rules.
 */
@FullStackTest
class NotificationApiEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    NotificationService service;

    @Autowired
    ObjectMapper json;

    BankFixture bank;
    UUID aliceAccount;
    UUID bobAccount;
    UUID carolAccount;
    UUID aliceCustomer;
    UUID bobCustomer;

    @BeforeEach
    void setUp() throws Exception {
        bank = new BankFixture(mvc);
        aliceAccount = bank.accountWith("100.00");
        bobAccount = bank.accountWith("0");
        carolAccount = bank.accountWith("0");
        aliceCustomer = customerOf(aliceAccount);
        bobCustomer = customerOf(bobAccount);
    }

    private UUID customerOf(UUID account) throws Exception {
        String body = mvc.perform(get("/api/v1/accounts/{id}", account).with(bank.asOwnerOf(account)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.customerId"));
    }

    private IncomingEvent transferEvent(UUID eventId) throws Exception {
        TransferCompleted event = new TransferCompleted(
                UUID.randomUUID(),
                aliceAccount,
                bobAccount,
                aliceCustomer,
                bobCustomer,
                "HB-1000000018",
                "HB-1000000019",
                new BigDecimal("25.00"),
                "CAD",
                Instant.now());
        return new IncomingEvent(eventId, event.eventType(), json.writeValueAsString(event));
    }

    @Test
    void eachSideSeesOnlyTheirOwnNotificationWithMaskedAccountNumbers() throws Exception {
        service.handle(transferEvent(UUID.randomUUID()));

        mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(aliceAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("TRANSFER_SENT"))
                .andExpect(jsonPath("$.items[0].message").value("You sent 25.00 CAD from account ****0018 to account ****0019."))
                .andExpect(jsonPath("$.items[0].customerId").doesNotExist())
                .andExpect(content().string(not(containsString("HB-1000000018"))));

        mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(bobAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("TRANSFER_RECEIVED"));
    }

    @Test
    void aStrangerSeesNothing() throws Exception {
        service.handle(transferEvent(UUID.randomUUID()));

        mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(carolAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void theSameEventHandledTwiceStillShowsOneNotification() throws Exception {
        UUID eventId = UUID.randomUUID();
        long duplicatesBefore = service.duplicatesIgnored();

        service.handle(transferEvent(eventId));
        service.handle(transferEvent(eventId));

        assertThat(service.duplicatesIgnored()).isEqualTo(duplicatesBefore + 1);
        mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(aliceAccount)))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(bobAccount)))
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void staffCannotReadCustomerNotifications() throws Exception {
        mvc.perform(get("/api/v1/notifications").with(Auth.auditor())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/notifications").with(Auth.admin())).andExpect(status().isForbidden());
    }

    @Test
    void anonymousCallersAreRefused() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
    }

    @Test
    void aLoginWithoutAProfileGetsAnEmptyPage() throws Exception {
        mvc.perform(get("/api/v1/notifications").with(Auth.customer("sub-no-profile-" + UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void anInvalidPageSizeIsABadRequest() throws Exception {
        mvc.perform(get("/api/v1/notifications").param("size", "0").with(bank.asOwnerOf(aliceAccount)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/notifications").param("size", "101").with(bank.asOwnerOf(aliceAccount)))
                .andExpect(status().isBadRequest());
    }
}
