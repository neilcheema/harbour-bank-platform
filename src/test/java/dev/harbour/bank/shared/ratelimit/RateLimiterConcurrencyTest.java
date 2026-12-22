package dev.harbour.bank.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Many threads, one user: no more than {@code capacity} may get through, never one extra. */
class RateLimiterConcurrencyTest {

    @Test
    void exactlyCapacityRequestsPassWhenManyThreadsRaceForOneUser() throws Exception {
        // A 1-hour period: no token can refill during the test, so the count is exact.
        RateLimiter limiter = new RateLimiter(Clock.systemUTC(), 20, Duration.ofHours(1));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 400; i++) {
                tasks.add(() -> limiter.tryAcquire("alice").allowed());
            }
            long allowed = 0;
            for (Future<Boolean> f : pool.invokeAll(tasks)) {
                if (f.get()) {
                    allowed++;
                }
            }
            assertThat(allowed).isEqualTo(20);
        } finally {
            pool.shutdownNow();
        }
    }
}
