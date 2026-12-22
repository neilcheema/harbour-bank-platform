package dev.harbour.bank.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    /** A clock the test moves by hand, so no test sleeps. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    // 3 requests per minute: a burst of 3, then one more every 20 seconds.
    private final RateLimiter limiter = new RateLimiter(clock, 3, Duration.ofMinutes(1));

    @Test
    void allowsABurstUpToTheCapacityThenRefuses() {
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();

        RateLimiter.Decision fourth = limiter.tryAcquire("alice");

        assertThat(fourth.allowed()).isFalse();
        assertThat(fourth.retryAfterSeconds()).isEqualTo(20);
    }

    @Test
    void refillsContinuouslyNotInOneBigStep() {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("alice");
        }

        clock.advance(Duration.ofSeconds(10));
        RateLimiter.Decision tooEarly = limiter.tryAcquire("alice");
        assertThat(tooEarly.allowed()).isFalse();
        assertThat(tooEarly.retryAfterSeconds()).isEqualTo(10);

        clock.advance(Duration.ofSeconds(10)); // 20 s since the burst: exactly one token is back
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
    }

    @Test
    void neverHoldsMoreThanTheCapacityHoweverLongTheUserWaits() {
        clock.advance(Duration.ofHours(5));

        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
    }

    @Test
    void usersHaveSeparateBuckets() {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("alice");
        }

        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @Test
    void aRefusedRequestDoesNotUseUpTheNextToken() {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("alice");
        }
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire("alice").allowed()).isFalse(); // hammering changes nothing
        }

        clock.advance(Duration.ofSeconds(20));

        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
    }

    @Test
    void retryAfterIsAlwaysAtLeastOneSecond() {
        RateLimiter fast = new RateLimiter(clock, 1000, Duration.ofSeconds(1));
        for (int i = 0; i < 1000; i++) {
            fast.tryAcquire("alice");
        }

        assertThat(fast.tryAcquire("alice").retryAfterSeconds()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void rejectsNonsenseConfiguration() {
        assertThatThrownBy(() -> new RateLimiter(clock, 0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(clock, 5, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }
}
