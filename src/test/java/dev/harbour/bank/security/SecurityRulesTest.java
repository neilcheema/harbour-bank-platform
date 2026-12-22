package dev.harbour.bank.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.accounts.application.AccountService;
import dev.harbour.bank.accounts.web.AccountController;
import dev.harbour.bank.audit.application.AuditService;
import dev.harbour.bank.audit.web.AuditController;
import dev.harbour.bank.customers.application.CustomerService;
import dev.harbour.bank.customers.web.CustomerController;
import dev.harbour.bank.shared.paging.PageResult;
import dev.harbour.bank.support.ControllerTest;
import dev.harbour.bank.support.ControllerTestSupport;
import dev.harbour.bank.transfers.application.TransferService;
import dev.harbour.bank.transfers.web.TransferController;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The role rules, endpoint by endpoint, with the real security filter chain and {@code @PreAuthorize},
 * and the services mocked. A 403 here is returned BEFORE any service is reached, which is the point:
 * a caller of the wrong kind must not get as far as the business code.
 *
 * <p>Who may touch WHICH record is the ownership guard's job, tested in {@code OwnershipGuardTest} and
 * {@code BolaEndToEndTest}.
 */
@ControllerTest({CustomerController.class, AccountController.class, TransferController.class, AuditController.class})
class SecurityRulesTest extends ControllerTestSupport {

    private static final String ID = "11111111-1111-1111-1111-111111111111";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CustomerService customers;

    @MockitoBean
    AccountService accounts;

    @MockitoBean
    TransferService transfers;

    @MockitoBean
    AuditService audit;

    private void callerHasRoles(String... roles) {
        given(callers.current()).willReturn(new Caller("some-sub", "someone", Set.of(roles)));
    }

    // ---- no token

    @Test
    @WithAnonymousUser
    void everyApiEndpointRefusesACallerWithoutAToken() throws Exception {
        mvc.perform(get("/api/v1/accounts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/accounts/{id}", ID)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/customers")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/customers/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/transfers").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/accounts/{id}/deposits", ID).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithAnonymousUser
    void theRefusalIsAProblemJsonWithABearerChallengeAndGivesNothingAway() throws Exception {
        mvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", startsWith("Bearer")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Authentication is required"));
    }

    @Test
    @WithAnonymousUser
    void unknownPathsAreClosedToo() throws Exception {
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mvc.perform(get("/anything-else")).andExpect(status().isUnauthorized());
    }

    // ---- customers

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void aCustomerCannotListAllCustomers() throws Exception {
        callerHasRoles("CUSTOMER");

        mvc.perform(get("/api/v1/customers"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("You do not have permission to do this"));
    }

    @Test
    @WithMockUser(roles = "AUDITOR")
    void anAuditorCanListCustomersButCannotCreateOne() throws Exception {
        callerHasRoles("AUDITOR");

        mvc.perform(get("/api/v1/customers")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\": \"X\", \"email\": \"x@example.com\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminCannotRegisterAsACustomerEither() throws Exception {
        callerHasRoles("ADMIN");

        mvc.perform(post("/api/v1/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\": \"X\", \"email\": \"x@example.com\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/customers/me")).andExpect(status().isForbidden());
    }

    // ---- accounts

    @Test
    @WithMockUser(roles = "AUDITOR")
    void anAuditorReadsEverythingButChangesNothing() throws Exception {
        callerHasRoles("AUDITOR");
        String json = "{\"amount\": 5}";

        mvc.perform(get("/api/v1/accounts")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/accounts/{id}/deposits", ID).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts/{id}/withdrawals", ID).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/accounts/{id}/status", ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": \"%s\", \"type\": \"CHEQUING\", \"currency\": \"CAD\"}".formatted(ID)))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AUDITOR")
    void anAuditorCannotMoveMoney() throws Exception {
        callerHasRoles("AUDITOR");

        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminCannotSpendACustomersMoney() throws Exception {
        callerHasRoles("ADMIN");

        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void aCustomerMayCloseAnAccountButNotFreezeOrReactivateIt() throws Exception {
        callerHasRoles("CUSTOMER");

        mvc.perform(patch("/api/v1/accounts/{id}/status", ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/accounts/{id}/status", ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"ACTIVE\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminMayChangeAnyStatus() throws Exception {
        callerHasRoles("ADMIN");
        given(accounts.changeStatus(any(), any())).willThrow(new dev.harbour.bank.shared.error.NotFoundException("Account", ID));

        // Reaching the (mocked) service proves the role check passed; the 404 is the mock's answer.
        mvc.perform(patch("/api/v1/accounts/{id}/status", ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "UNKNOWN_ROLE")
    void aTokenWithNoneOfOurRolesGetsNowhere() throws Exception {
        mvc.perform(get("/api/v1/accounts")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isForbidden());
    }

    // ---- audit trail

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void aCustomerCannotReadTheAuditTrail() throws Exception {
        callerHasRoles("CUSTOMER");

        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AUDITOR")
    void anAuditorCanReadTheAuditTrail() throws Exception {
        callerHasRoles("AUDITOR");
        given(audit.list(0, 50)).willReturn(PageResult.of(List.of(), 0, 50, 0));

        mvc.perform(get("/api/v1/audit-events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdminCanReadTheAuditTrail() throws Exception {
        callerHasRoles("ADMIN");
        given(audit.list(0, 50)).willReturn(PageResult.of(List.of(), 0, 50, 0));

        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isOk());
    }

    // ---- browser protections

    @Test
    void responsesCarrySecurityHeaders() throws Exception {
        callerHasRoles("AUDITOR");
        given(audit.list(0, 50)).willReturn(PageResult.of(List.of(), 0, 50, 0));

        mvc.perform(get("/api/v1/audit-events"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    @WithAnonymousUser
    void everyResponseCarriesACorrelationId() throws Exception {
        // Even a 401, which never reaches a controller.
        mvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Correlation-Id"));
        mvc.perform(get("/api/v1/accounts").header("X-Correlation-Id", "client-supplied-1"))
                .andExpect(header().string("X-Correlation-Id", "client-supplied-1"));
        mvc.perform(get("/api/v1/accounts").header("X-Correlation-Id", "bad id\nwith newline"))
                .andExpect(header().string("X-Correlation-Id", org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")));
    }

    @Test
    @WithAnonymousUser
    void thePortalOriginMayCallTheApiFromTheBrowser() throws Exception {
        mvc.perform(options("/api/v1/accounts")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization,idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));
    }

    @Test
    @WithAnonymousUser
    void anyOtherOriginIsRefused() throws Exception {
        mvc.perform(options("/api/v1/accounts")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
