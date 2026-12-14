package dev.harbour.bank.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Small helper for end-to-end tests: creates customers and accounts and moves money through the real
 * HTTP API, so the setup exercises the same code as production.
 */
public class BankFixture {

    private final MockMvc mvc;

    public BankFixture(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** A new customer with one ACTIVE CAD chequing account holding {@code balance}. */
    public UUID accountWith(String balance) throws Exception {
        return accountWith("CAD", balance);
    }

    public UUID accountWith(String currency, String balance) throws Exception {
        String customerBody = mvc.perform(post("/api/v1/customers")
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
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "CHEQUING", "currency": "%s"}"""
                                .formatted(customerId, currency)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID accountId = UUID.fromString(JsonPath.read(accountBody, "$.id"));

        if (new java.math.BigDecimal(balance).signum() > 0) {
            deposit(accountId, balance).andExpect(status().isCreated());
        }
        return accountId;
    }

    public org.springframework.test.web.servlet.ResultActions deposit(UUID account, String amount) throws Exception {
        return mvc.perform(post("/api/v1/accounts/{id}/deposits", account)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\": " + amount + "}"));
    }

    /** Sends a transfer and returns the raw result, whatever the status. */
    public MvcResult transfer(String key, UUID from, UUID to, String amount) throws Exception {
        return transfer(key, from, to, amount, "CAD");
    }

    public MvcResult transfer(String key, UUID from, UUID to, String amount, String currency) throws Exception {
        return mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": %s, "currency": "%s",
                                 "description": "Test transfer"}""".formatted(from, to, amount, currency)))
                .andReturn();
    }

    public MvcResult setStatus(UUID account, String newStatus) throws Exception {
        return mvc.perform(patch("/api/v1/accounts/{id}/status", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"" + newStatus + "\"}"))
                .andReturn();
    }
}
