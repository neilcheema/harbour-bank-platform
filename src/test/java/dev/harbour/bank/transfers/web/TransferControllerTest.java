package dev.harbour.bank.transfers.web;

import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.ConflictException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.transfers.application.TransferService;
import dev.harbour.bank.transfers.domain.Transfer;
import dev.harbour.bank.transfers.domain.TransferRequest;
import dev.harbour.bank.transfers.domain.TransferResult;
import dev.harbour.bank.transfers.domain.TransferStatus;
import java.time.Instant;
import java.util.UUID;
import dev.harbour.bank.support.ControllerTest;
import dev.harbour.bank.support.ControllerTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ControllerTest(TransferController.class)
class TransferControllerTest extends ControllerTestSupport {

    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @MockitoBean
    TransferService service;

    private String body(String amount, String currency) {
        return """
                {"fromAccountId": "%s", "toAccountId": "%s", "amount": %s, "currency": "%s", "description": "Rent"}"""
                .formatted(from, to, amount, currency);
    }

    private MockHttpServletRequestBuilder postTransfer(String key, String json) {
        MockHttpServletRequestBuilder builder =
                post("/api/v1/transfers").contentType(MediaType.APPLICATION_JSON).content(json);
        return key == null ? builder : builder.header("Idempotency-Key", key);
    }

    private Transfer stored() {
        return new Transfer(
                UUID.randomUUID(),
                SUBJECT,
                "key-1",
                "hash",
                from,
                to,
                Money.cad("25.00"),
                "Rent",
                UUID.randomUUID(),
                TransferStatus.COMPLETED,
                Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void firstRequestReturns201WithLocation() throws Exception {
        Transfer transfer = stored();
        given(service.transfer(any())).willReturn(new TransferResult(transfer, false));

        mvc.perform(postTransfer("key-1", body("25.00", "CAD")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/v1/transfers/" + transfer.id())))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.id").value(transfer.id().toString()))
                .andExpect(jsonPath("$.amount").value(25.0))
                .andExpect(jsonPath("$.currency").value("CAD"))
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        verify(service).transfer(argThat((TransferRequest r) ->
                r.idempotencyKey().equals("key-1")
                        && r.fromAccountId().equals(from)
                        && r.amount().equals(Money.cad("25.00"))));
    }

    @Test
    void replayReturns200WithTheReplayedHeader() throws Exception {
        Transfer transfer = stored();
        given(service.transfer(any())).willReturn(new TransferResult(transfer, true));

        mvc.perform(postTransfer("key-1", body("25.00", "CAD")))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(transfer.id().toString()));
    }

    @Test
    void missingKeyHeaderIs400() throws Exception {
        mvc.perform(postTransfer(null, body("25.00", "CAD")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(service);
    }

    @Test
    void blankKeyHeaderIs400() throws Exception {
        mvc.perform(postTransfer("   ", body("25.00", "CAD")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Idempotency-Key")));
        verifyNoInteractions(service);
    }

    @Test
    void invalidBodyIs400WithFieldErrors() throws Exception {
        mvc.perform(postTransfer("k", "{\"amount\": 0, \"currency\": \"cad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(org.hamcrest.Matchers.greaterThanOrEqualTo(4))));
        verifyNoInteractions(service);
    }

    @Test
    void unknownCurrencyIs400() throws Exception {
        mvc.perform(postTransfer("k", body("25.00", "ZZZ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Unknown currency: ZZZ"));
        verifyNoInteractions(service);
    }

    @Test
    void sameAccountIs422() throws Exception {
        mvc.perform(postTransfer("k", """
                        {"fromAccountId": "%s", "toAccountId": "%s", "amount": 5, "currency": "CAD"}"""
                        .formatted(from, from)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Cannot transfer to the same account"));
        verifyNoInteractions(service);
    }

    @Test
    void moreThanTwoDecimalsIs422() throws Exception {
        mvc.perform(postTransfer("k", body("1.005", "CAD"))).andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(service);
    }

    // A mock that already throws cannot be stubbed again with given(service.transfer(...)), because that
    // call would throw while stubbing. willThrow(...).given(mock) avoids calling the method. One test each
    // keeps the three mappings independent.
    @Test
    void insufficientFundsIs422() throws Exception {
        willThrow(new BusinessRuleException("Insufficient funds")).given(service).transfer(any());

        mvc.perform(postTransfer("k1", body("25.00", "CAD")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Insufficient funds"));
    }

    @Test
    void aKeyReusedForADifferentRequestIs409() throws Exception {
        willThrow(new ConflictException("The Idempotency-Key was already used")).given(service).transfer(any());

        mvc.perform(postTransfer("k2", body("25.00", "CAD"))).andExpect(status().isConflict());
    }

    @Test
    void anUnknownAccountIs404() throws Exception {
        willThrow(new NotFoundException("Account", from)).given(service).transfer(any());

        mvc.perform(postTransfer("k3", body("25.00", "CAD"))).andExpect(status().isNotFound());
    }

    @Test
    void getReturnsATransferOr404() throws Exception {
        Transfer transfer = stored();
        given(service.get(transfer.id())).willReturn(transfer);
        UUID unknown = UUID.randomUUID();
        given(service.get(unknown)).willThrow(new NotFoundException("Transfer", unknown));

        mvc.perform(get("/api/v1/transfers/{id}", transfer.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryId").value(transfer.entryId().toString()));
        mvc.perform(get("/api/v1/transfers/{id}", unknown)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/transfers/not-a-uuid")).andExpect(status().isBadRequest());
    }
}
