package dev.harbour.bank.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Small helper for end-to-end tests: creates customers and accounts and moves money through the real
 * HTTP API, so the setup exercises the same code as production.
 */
public class BankFixture {

    private final MockMvc mvc;
    // Who owns each account created by this fixture, so later calls can be made as that owner.
    private final Map<UUID, String> owners = new ConcurrentHashMap<>();

    public BankFixture(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** Requests made "as the owner" of the account, with a customer token. */
    public RequestPostProcessor asOwnerOf(UUID account) {
        return Auth.customer(owners.get(account));
    }

    public String ownerSubject(UUID account) {
        return owners.get(account);
    }

    /** A new customer with one ACTIVE CAD chequing account holding {@code balance}. */
    public UUID accountWith(String balance) throws Exception {
        return accountWith("CAD", balance);
    }

    public UUID accountWith(String currency, String balance) throws Exception {
        // Every account belongs to a different customer with a login of their own, as in real use.
        String subject = "sub-" + UUID.randomUUID();
        String customerBody = mvc.perform(post("/api/v1/customers")
                        .with(Auth.customer(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName": "Test Customer", "email": "t-%s@example.com"}"""
                                .formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID customerId = UUID.fromString(JsonPath.read(customerBody, "$.id"));

        String accountBody = mvc.perform(post("/api/v1/accounts")
                        .with(Auth.customer(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "CHEQUING", "currency": "%s"}"""
                                .formatted(customerId, currency)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID accountId = UUID.fromString(JsonPath.read(accountBody, "$.id"));
        owners.put(accountId, subject);

        if (new java.math.BigDecimal(balance).signum() > 0) {
            deposit(accountId, balance).andExpect(status().isCreated());
        }
        return accountId;
    }

    public org.springframework.test.web.servlet.ResultActions deposit(UUID account, String amount) throws Exception {
        return mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                .with(asOwnerOf(account))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\": " + amount + "}"));
    }

    /** Sends a transfer as the owner of {@code from} and returns the raw result, whatever the status. */
    public MvcResult transfer(String key, UUID from, UUID to, String amount) throws Exception {
        return transfer(key, from, to, amount, "CAD");
    }

    public MvcResult transfer(String key, UUID from, UUID to, String amount, String currency) throws Exception {
        return mvc.perform(post("/api/v1/transfers")
                        .with(asOwnerOf(from))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": %s, "currency": "%s",
                                 "description": "Test transfer"}""".formatted(from, to, amount, currency)))
                .andReturn();
    }

    /** Status changes are made by an admin, who may do all of them (a customer may only close). */
    public MvcResult setStatus(UUID account, String newStatus) throws Exception {
        return mvc.perform(patch("/api/v1/accounts/{id}/status", account)
                        .with(Auth.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"" + newStatus + "\"}"))
                .andReturn();
    }
}
