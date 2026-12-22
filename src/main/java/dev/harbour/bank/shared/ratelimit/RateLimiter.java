package dev.harbour.bank.shared.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A token-bucket rate limiter, one bucket per key (here: per signed-in user).
 *
 * <p>A bucket holds up to {@code capacity} tokens and refills continuously at {@code capacity / period}.
 * Each request takes one token. A user can therefore burst up to {@code capacity} requests at once, then
 * is held to the steady rate. When the bucket is empty the request is refused and we say how long until
 * a token is back.
 *
 * <p>In-memory and per instance: with several API instances each would have its own buckets, so a user's
 * real limit is capacity times the number of instances. Fine for this project; ADR-016 names the fix
 * (a shared store such as Redis, or the gateway) for real deployments.
 *
 * <p>The clock is injected so tests can move time without sleeping.
 */
public final class RateLimiter {

    /** @param retryAfterSeconds 0 when allowed; otherwise at least 1 */
    public record Decision(boolean allowed, long retryAfterSeconds) {}

    private static final int CLEANUP_THRESHOLD = 10_000;

    private final Clock clock;
    private final int capacity;
    private final double periodMillis;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private long nextCleanupMillis;

    public RateLimiter(Clock clock, int capacity, Duration period) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        if (period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("period must be positive");
        }
        this.clock = clock;
        this.capacity = capacity;
        this.periodMillis = period.toMillis();
        this.nextCleanupMillis = clock.millis();
    }

    public Decision tryAcquire(String key) {
        long now = clock.millis();
        Decision[] result = new Decision[1];
        // compute() runs atomically for one key, so two threads cannot take the same token.
        buckets.compute(key, (k, bucket) -> {
            Bucket b = bucket == null ? new Bucket(capacity, now) : bucket;
            b.refill(now, capacity, periodMillis);
            if (b.tokens >= 1.0) {
                b.tokens -= 1.0;
                result[0] = new Decision(true, 0);
            } else {
                // Written as (missing * period / capacity) rather than dividing by a rate, so that whole
                // numbers stay whole (20000 ms, not 20000.000000000004 ms) and round up to the right second.
                double millisUntilToken = (1.0 - b.tokens) * periodMillis / capacity;
                result[0] = new Decision(false, Math.max(1, (long) Math.ceil(millisUntilToken / 1000.0)));
            }
            return b;
        });
        cleanUpIfNeeded(now);
        return result[0];
    }

    /** Drops buckets that have refilled completely: they are identical to a brand-new bucket. */
    private synchronized void cleanUpIfNeeded(long now) {
        if (buckets.size() < CLEANUP_THRESHOLD || now < nextCleanupMillis) {
            return;
        }
        buckets.values().removeIf(b -> b.isFullAt(now, capacity, periodMillis));
        nextCleanupMillis = now + 60_000;
    }

    int size() {
        return buckets.size();
    }

    private static final class Bucket {
        double tokens;
        long lastMillis;

        Bucket(double tokens, long lastMillis) {
            this.tokens = tokens;
            this.lastMillis = lastMillis;
        }

        void refill(long now, int capacity, double periodMillis) {
            long elapsed = Math.max(0, now - lastMillis);
            tokens = Math.min(capacity, tokens + elapsed * capacity / periodMillis);
            lastMillis = now;
        }

        boolean isFullAt(long now, int capacity, double periodMillis) {
            long elapsed = Math.max(0, now - lastMillis);
            return tokens + elapsed * capacity / periodMillis >= capacity;
        }
    }
}
