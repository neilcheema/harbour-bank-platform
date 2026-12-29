package dev.harbour.bank.notifications.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.customers.api.CustomerIdentity;
import dev.harbour.bank.notifications.application.NotificationService;
import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationType;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.paging.PageResult;
import dev.harbour.bank.support.ControllerTest;
import dev.harbour.bank.support.ControllerTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@ControllerTest(NotificationController.class)
class NotificationControllerTest extends ControllerTestSupport {

    private final UUID customerId = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @MockitoBean
    NotificationService service;

    @MockitoBean
    CustomerIdentity identity;

    private Notification notification() {
        return new Notification(
                UUID.randomUUID(),
                customerId,
                NotificationType.TRANSFER_SENT,
                "Transfer sent",
                "You sent 25.00 CAD from account ****0018 to account ****0019.",
                UUID.randomUUID(),
                Instant.parse("2026-03-01T12:00:00Z"));
    }

    @Test
    void returnsTheCallersOwnNotificationsWithoutInternalIds() throws Exception {
        given(identity.findCustomerId(SUBJECT)).willReturn(Optional.of(customerId));
        given(service.list(customerId, 0, 20)).willReturn(PageResult.of(List.of(notification()), 0, 20, 1));

        mvc.perform(get("/api/v1/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("TRANSFER_SENT"))
                .andExpect(jsonPath("$.items[0].title").value("Transfer sent"))
                .andExpect(jsonPath("$.items[0].message").value("You sent 25.00 CAD from account ****0018 to account ****0019."))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T12:00:00Z"))
                .andExpect(jsonPath("$.items[0].customerId").doesNotExist())
                .andExpect(jsonPath("$.items[0].sourceEventId").doesNotExist())
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void passesPageAndSizeThrough() throws Exception {
        given(identity.findCustomerId(SUBJECT)).willReturn(Optional.of(customerId));
        given(service.list(customerId, 2, 5)).willReturn(PageResult.of(List.of(), 2, 5, 0));

        mvc.perform(get("/api/v1/notifications").param("page", "2").param("size", "5"))
                .andExpect(status().isOk());

        verify(service).list(customerId, 2, 5);
    }

    @Test
    void aLoginWithoutACustomerProfileHasNoNotifications() throws Exception {
        given(identity.findCustomerId(SUBJECT)).willReturn(Optional.empty());

        mvc.perform(get("/api/v1/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalItems").value(0));

        verifyNoInteractions(service);
    }

    @Test
    void aBadPageSizeIsABadRequest() throws Exception {
        given(identity.findCustomerId(SUBJECT)).willReturn(Optional.of(customerId));
        given(service.list(any(), anyInt(), anyInt())).willThrow(new InvalidRequestException("size must be between 1 and 100"));

        mvc.perform(get("/api/v1/notifications").param("size", "0")).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "AUDITOR")
    void anAuditorCannotReadCustomerNotifications() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminCannotReadCustomerNotifications() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isForbidden());
    }

    @Test
    @WithAnonymousUser
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
    }
}
