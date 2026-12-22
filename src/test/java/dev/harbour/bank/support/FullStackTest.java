package dev.harbour.bank.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/**
 * The whole application with a real PostgreSQL and the real security rules, driven through MockMvc.
 *
 * <p>The rate limits are raised far above anything a test sends, so only the tests that are ABOUT rate
 * limiting ({@code RateLimitEndToEndTest}) ever see a 429. (Those tests use their own, small limits.)
 * Properties are set here, not in a {@code src/test/resources/application.yml}, because a file of that
 * name would replace the main one instead of adding to it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "harbour.security.rate-limit.transfers.capacity=100000",
    "harbour.security.rate-limit.movements.capacity=100000"
})
public @interface FullStackTest {}
