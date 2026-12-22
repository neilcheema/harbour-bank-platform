package dev.harbour.bank.support;

import dev.harbour.bank.security.SecurityConfig;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AliasFor;
import org.springframework.security.test.context.support.WithMockUser;

/**
 * A controller slice test with the real security rules switched on. Since Week 5 every endpoint needs a
 * signed-in caller, so a slice test must load {@link SecurityConfig} (the real filter chain and method
 * security) and say who is calling. By default the caller has the roles CUSTOMER and ADMIN, which
 * is enough to reach every endpoint; tests about roles override it with their own {@code @WithMockUser}.
 *
 * <p>Pair it with {@link ControllerTestSupport}, which mocks the ownership check and the caller.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@WebMvcTest
@Import(SecurityConfig.class)
@WithMockUser(roles = {"CUSTOMER", "ADMIN"})
public @interface ControllerTest {

    @AliasFor(annotation = WebMvcTest.class, attribute = "controllers")
    Class<?>[] value() default {};
}
