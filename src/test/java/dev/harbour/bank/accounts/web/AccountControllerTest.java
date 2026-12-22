package dev.harbour.bank.accounts.web;

import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.accounts.application.AccountService;
import dev.harbour.bank.accounts.application.Movement;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.accounts.domain.AccountStatus;
import dev.harbour.bank.accounts.domain.AccountType;
import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import dev.harbour.bank.support.ControllerTest;
import dev.harbour.bank.support.ControllerTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@ControllerTest(AccountController.class)
class AccountControllerTest extends ControllerTestSupport {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    AccountService service;

    private Account newAccount(UUID customerId) {
        return Account.open(customerId, "HB-1000000000", AccountType.CHEQUING, Currency.getInstance("CAD"), CLOCK);
    }

    @Test
    void openReturns201WithLocationHeader() throws Exception {
        UUID customerId = UUID.randomUUID();
        Account account = newAccount(customerId);
        given(service.open(customerId, AccountType.CHEQUING, "CAD")).willReturn(account);

        mvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "CHEQUING", "currency": "CAD"}"""
                                .formatted(customerId)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/v1/accounts/" + account.id())))
                .andExpect(jsonPath("$.accountNumber").value("HB-1000000000"))
                .andExpect(jsonPath("$.currency").value("CAD"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void invalidBodyReturns400ProblemWithFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "CHEQUING", "currency": "cad"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors", hasSize(2))); // missing customerId, lowercase currency

        verifyNoInteractions(service);
    }

    @Test
    void unknownAccountTypeReturns400() throws Exception {
        mvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "PIGGYBANK", "currency": "CAD"}"""
                                .formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void businessRuleViolationReturns422() throws Exception {
        UUID customerId = UUID.randomUUID();
        given(service.open(customerId, AccountType.CHEQUING, "CAD"))
                .willThrow(new BusinessRuleException("Customer already has the maximum of 3 open accounts"));

        mvc.perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "CHEQUING", "currency": "CAD"}"""
                                .formatted(customerId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value("Customer already has the maximum of 3 open accounts"));
    }

    @Test
    void getUnknownAccountReturns404() throws Exception {
        UUID id = UUID.randomUUID();
        given(service.get(id)).willThrow(new NotFoundException("Account", id));

        mvc.perform(get("/api/v1/accounts/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Account not found: " + id));
    }

    @Test
    void listCanFilterByCustomer() throws Exception {
        UUID customerId = UUID.randomUUID();
        given(service.list(customerId)).willReturn(List.of(newAccount(customerId)));

        mvc.perform(get("/api/v1/accounts").param("customerId", customerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].customerId").value(customerId.toString()));
    }

    @Test
    void patchStatusFreezesAccount() throws Exception {
        Account account = newAccount(UUID.randomUUID());
        account.changeStatus(AccountStatus.FROZEN);
        given(service.changeStatus(account.id(), AccountStatus.FROZEN)).willReturn(account);

        mvc.perform(patch("/api/v1/accounts/{id}/status", account.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "FROZEN"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"));
    }

    @Test
    void patchStatusWithoutBodyFieldReturns400() throws Exception {
        mvc.perform(patch("/api/v1/accounts/{id}/status", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(1)));
    }

    // ---- Week 3: money endpoints ---------------------------------------------------------------

    @Test
    void balanceReturnsTheAmountAndCurrency() throws Exception {
        UUID id = UUID.randomUUID();
        given(service.balance(id)).willReturn(Money.cad("70.00"));

        mvc.perform(get("/api/v1/accounts/{id}/balance", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(id.toString()))
                .andExpect(jsonPath("$.currency").value("CAD"))
                .andExpect(jsonPath("$.balance").value(70.0));
    }

    @Test
    void depositReturns201WithTheNewBalance() throws Exception {
        UUID id = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        given(service.deposit(id, new BigDecimal("25.50"), "Gift"))
                .willReturn(new Movement(entryId, Instant.parse("2026-01-01T00:00:00Z"), Money.cad("25.50"), Money.cad("125.50")));

        mvc.perform(post("/api/v1/accounts/{id}/deposits", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 25.50, "description": "Gift"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryId").value(entryId.toString()))
                .andExpect(jsonPath("$.amount").value(25.5))
                .andExpect(jsonPath("$.balanceAfter").value(125.5))
                .andExpect(jsonPath("$.currency").value("CAD"));
    }

    @Test
    void depositWithZeroOrMissingAmountReturns400() throws Exception {
        mvc.perform(post("/api/v1/accounts/{id}/deposits", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 0.00}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(1)));
        mvc.perform(post("/api/v1/accounts/{id}/withdrawals", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void withdrawalRejectedByABusinessRuleReturns422() throws Exception {
        UUID id = UUID.randomUUID();
        given(service.withdraw(id, new BigDecimal("500.00"), null))
                .willThrow(new BusinessRuleException("Insufficient funds"));

        mvc.perform(post("/api/v1/accounts/{id}/withdrawals", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 500.00}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Insufficient funds"));
    }

    @Test
    void transactionsReturnAPageOfHistory() throws Exception {
        UUID id = UUID.randomUUID();
        HistoryItem item = new HistoryItem(
                UUID.randomUUID(),
                Instant.parse("2026-01-01T09:00:00Z"),
                "Paycheque",
                Direction.CREDIT,
                Money.cad("100.00"),
                Money.cad("100.00"));
        given(service.history(eq(id), any(HistoryQuery.class))).willReturn(PageResult.of(List.of(item), 0, 20, 1));

        mvc.perform(get("/api/v1/accounts/{id}/transactions", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.items[0].description").value("Paycheque"))
                .andExpect(jsonPath("$.items[0].balanceAfter").value(100.0))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void transactionFiltersArePassedToTheService() throws Exception {
        UUID id = UUID.randomUUID();
        HistoryQuery expected = new HistoryQuery(
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"), Direction.CREDIT, 1, 5);
        given(service.history(id, expected)).willReturn(PageResult.of(List.of(), 1, 5, 0));

        mvc.perform(get("/api/v1/accounts/{id}/transactions", id)
                        .param("from", "2026-01-01T00:00:00Z")
                        .param("to", "2026-02-01T00:00:00Z")
                        .param("direction", "CREDIT")
                        .param("page", "1")
                        .param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(5));
    }

    @Test
    void invalidPagingReturns400() throws Exception {
        mvc.perform(get("/api/v1/accounts/{id}/transactions", UUID.randomUUID()).param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("size must be between 1 and 100"));

        verifyNoInteractions(service);
    }

    @Test
    void transactionsOfAnUnknownAccountReturn404() throws Exception {
        UUID id = UUID.randomUUID();
        given(service.history(eq(id), any(HistoryQuery.class))).willThrow(new NotFoundException("Account", id));

        mvc.perform(get("/api/v1/accounts/{id}/transactions", id)).andExpect(status().isNotFound());
    }
}
