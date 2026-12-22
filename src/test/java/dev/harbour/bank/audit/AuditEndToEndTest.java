package dev.harbour.bank.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.support.Auth;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Every state-changing request leaves a row in the audit trail, whatever happened to it. */
@FullStackTest
class AuditEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    BankFixture bank;
    UUID account;
    String owner;

    @BeforeEach
    void setUp() throws Exception {
        bank = new BankFixture(mvc);
        account = bank.accountWith("100.00");
        owner = bank.ownerSubject(account);
    }

    private List<Map<String, Object>> eventsFor(String actor) {
        return jdbc.queryForList("select * from audit_events where actor = ? order by id", actor);
    }

    private int totalEvents() {
        return jdbc.queryForObject("select count(*) from audit_events", Integer.class);
    }

    @Test
    void aSuccessfulDepositRecordsWhoWhatWhichRecordAndTheCorrelationId() throws Exception {
        String correlationId = "audit-test-" + UUID.randomUUID();
        int before = eventsFor(owner).size(); // the setup deposit is already there

        MvcResult result = mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                        .with(Auth.customer(owner))
                        .header("X-Correlation-Id", correlationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 7.50}"))
                .andExpect(status().isCreated())
                .andReturn();

        List<Map<String, Object>> events = eventsFor(owner);
        assertThat(events).hasSize(before + 1);
        Map<String, Object> event = events.get(events.size() - 1);
        assertThat(event.get("actor")).isEqualTo(owner);
        assertThat(event.get("roles")).isEqualTo("CUSTOMER");
        assertThat(event.get("action")).isEqualTo("POST /api/v1/accounts/{id}/deposits");
        assertThat(event.get("resource_type")).isEqualTo("accounts");
        assertThat(event.get("resource_id")).isEqualTo(account.toString());
        assertThat(event.get("http_method")).isEqualTo("POST");
        assertThat(event.get("status")).isEqualTo(201);
        assertThat(event.get("outcome")).isEqualTo("SUCCESS");
        assertThat(event.get("correlation_id")).isEqualTo(correlationId);
        assertThat(result.getResponse().getHeader("X-Correlation-Id")).isEqualTo(correlationId);
    }

    @Test
    void aCreationRecordsTheIdOfWhatWasCreatedFromTheLocationHeader() throws Exception {
        String subject = "creator-" + UUID.randomUUID();

        MvcResult result = mvc.perform(post("/api/v1/customers")
                        .with(Auth.customer(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\": \"Audit Creator\", \"email\": \"audit-%s@example.com\"}"
                                .formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn();

        String customerId = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        List<Map<String, Object>> events = eventsFor(subject);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("action")).isEqualTo("POST /api/v1/customers");
        assertThat(events.get(0).get("resource_type")).isEqualTo("customers");
        assertThat(events.get(0).get("resource_id")).isEqualTo(customerId);
    }

    @Test
    void aRefusedRoleIsRecordedAsDenied() throws Exception {
        String auditor = "auditor-sub";
        int before = eventsFor(auditor).size();

        mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                        .with(Auth.auditor())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 1}"))
                .andExpect(status().isForbidden());

        List<Map<String, Object>> events = eventsFor(auditor);
        assertThat(events).hasSize(before + 1);
        Map<String, Object> event = events.get(events.size() - 1);
        assertThat(event.get("outcome")).isEqualTo("DENIED");
        assertThat(event.get("status")).isEqualTo(403);
        assertThat(event.get("roles")).isEqualTo("AUDITOR");
    }

    @Test
    void anAttemptOnSomeoneElsesAccountIsRecordedAgainstTheAttacker() throws Exception {
        UUID bobsAccount = bank.accountWith("0");
        String attacker = bank.ownerSubject(bobsAccount);
        int before = eventsFor(attacker).size();

        mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                        .with(Auth.customer(attacker))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 1}"))
                .andExpect(status().isNotFound());

        List<Map<String, Object>> events = eventsFor(attacker);
        assertThat(events).hasSize(before + 1);
        Map<String, Object> event = events.get(events.size() - 1);
        assertThat(event.get("outcome")).isEqualTo("FAILED");
        assertThat(event.get("status")).isEqualTo(404);
        assertThat(event.get("resource_id")).isEqualTo(account.toString()); // which record they went after
    }

    @Test
    void aBusinessRuleFailureIsRecordedToo() throws Exception {
        int before = eventsFor(owner).size();

        mvc.perform(post("/api/v1/accounts/{id}/withdrawals", account)
                        .with(Auth.customer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 9999}"))
                .andExpect(status().isUnprocessableEntity());

        List<Map<String, Object>> events = eventsFor(owner);
        assertThat(events).hasSize(before + 1);
        assertThat(events.get(events.size() - 1).get("status")).isEqualTo(422);
        assertThat(events.get(events.size() - 1).get("outcome")).isEqualTo("FAILED");
    }

    @Test
    void anAdminsChangeIsRecordedWithTheirRole() throws Exception {
        mvc.perform(patch("/api/v1/accounts/{id}/status", account)
                        .with(Auth.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isOk());

        List<Map<String, Object>> events = eventsFor("admin-sub");
        Map<String, Object> event = events.get(events.size() - 1);
        assertThat(event.get("action")).isEqualTo("PATCH /api/v1/accounts/{id}/status");
        assertThat(event.get("roles")).isEqualTo("ADMIN");
        assertThat(event.get("resource_id")).isEqualTo(account.toString());
    }

    @Test
    void readsAreNotRecorded() throws Exception {
        int before = totalEvents();

        mvc.perform(get("/api/v1/accounts/{id}", account).with(Auth.customer(owner))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/{id}/balance", account).with(Auth.customer(owner)))
                .andExpect(status().isOk());

        assertThat(totalEvents()).isEqualTo(before);
    }

    @Test
    void theAuditRowDoesNotContainPersonalDataOrTheRequestBody() throws Exception {
        mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                        .with(Auth.customer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 1, \"description\": \"secret-memo-12345\"}"))
                .andExpect(status().isCreated());

        Integer leaked = jdbc.queryForObject(
                "select count(*) from audit_events where path like '%secret-memo%' or action like '%secret-memo%'",
                Integer.class);
        assertThat(leaked).isZero();
        assertThat(jdbc.queryForList("select * from audit_events where actor = ?", owner).toString())
                .doesNotContain("@example.com");
    }

    // ---- who may read the trail

    @Test
    void auditorsAndAdminsCanReadTheTrailNewestFirst() throws Exception {
        mvc.perform(get("/api/v1/audit-events").param("size", "5").with(Auth.auditor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").exists())
                .andExpect(jsonPath("$.items[0].actor").exists())
                .andExpect(jsonPath("$.size").value(5));
        mvc.perform(get("/api/v1/audit-events").with(Auth.admin())).andExpect(status().isOk());
    }

    @Test
    void theTrailShowsTheRequestJustMade() throws Exception {
        mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                        .with(Auth.customer(owner))
                        .header("X-Correlation-Id", "findable-" + account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 2}"))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/v1/audit-events").param("size", "5").with(Auth.auditor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].correlationId").value(hasItem("findable-" + account)));
    }

    @Test
    void customersCannotReadTheTrail() throws Exception {
        mvc.perform(get("/api/v1/audit-events").with(Auth.customer(owner))).andExpect(status().isForbidden());
    }

    @Test
    void pageSizeIsBounded() throws Exception {
        mvc.perform(get("/api/v1/audit-events").param("size", "100000").with(Auth.auditor()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/audit-events").param("page", "-1").with(Auth.auditor()))
                .andExpect(status().isBadRequest());
    }

    // ---- the table itself

    @Test
    void theDatabaseRefusesToEditOrDeleteAuditRows() {
        assertThat(totalEvents()).isPositive();

        assertThatThrownBy(() -> jdbc.update("update audit_events set actor = 'someone-else'"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from audit_events"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }
}
