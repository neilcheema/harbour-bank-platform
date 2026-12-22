package dev.harbour.bank.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** The real filter chain with the real JWT decoder (no test shortcuts): what a stranger on the network sees. */
@FullStackTest
class SecurityEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void healthIsOpenForTheLoadBalancer() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void everythingElseOnTheActuatorIsClosed() throws Exception {
        mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }

    @Test
    void noTokenMeans401() throws Exception {
        mvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
    }

    @Test
    void aMalformedTokenMeans401NotAServerError() throws Exception {
        mvc.perform(get("/api/v1/accounts").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication is required"));
    }

    @Test
    void aWellFormedButUnsignedTokenMeans401() throws Exception {
        // header {"alg":"none"}, payload {"sub":"mallory","realm_access":{"roles":["ADMIN"]}}, no signature
        String unsigned = "eyJhbGciOiJub25lIn0.eyJzdWIiOiJtYWxsb3J5IiwicmVhbG1fYWNjZXNzIjp7InJvbGVzIjpbIkFETUlOIl19fQ.";

        mvc.perform(get("/api/v1/accounts").header("Authorization", "Bearer " + unsigned))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aBasicAuthHeaderIsNotAnAcceptedLogin() throws Exception {
        mvc.perform(get("/api/v1/accounts").header("Authorization", "Basic YWxpY2U6cGFzc3dvcmQ="))
                .andExpect(status().isUnauthorized());
    }
}
