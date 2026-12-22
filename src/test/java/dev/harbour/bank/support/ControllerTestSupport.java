package dev.harbour.bank.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import dev.harbour.bank.security.Caller;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.security.OwnershipGuard;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Base class for controller slice tests. The controllers are tested alone, so their two security
 * collaborators are mocks: the guard does nothing (every ownership check passes) and the caller is a fixed
 * identity. Role rules ({@code @PreAuthorize}) are NOT mocked, they run for real. Ownership rules have
 * their own unit tests ({@code OwnershipGuardTest}) and end-to-end tests ({@code BolaEndToEndTest}).
 */
public abstract class ControllerTestSupport {

    public static final String SUBJECT = "test-subject";

    @MockitoBean
    protected OwnershipGuard guard;

    @MockitoBean
    protected CallerProvider callers;

    @BeforeEach
    void fixedCaller() {
        given(callers.current()).willReturn(new Caller(SUBJECT, "tester", Set.of("CUSTOMER", "ADMIN")));
        // A mocked guard returns null from resolveListScope; make it behave like "list what was asked for".
        given(guard.resolveListScope(any())).willAnswer(call -> call.getArgument(0));
    }
}
