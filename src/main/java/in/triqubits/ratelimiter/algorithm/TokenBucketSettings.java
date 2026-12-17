package in.triqubits.ratelimiter.algorithm;

import java.util.List;

public record TokenBucketSettings(long capacity, double refillTokensPerSecond, long cost) {

    public TokenBucketSettings {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, was " + capacity);
        }
        if (!Double.isFinite(refillTokensPerSecond) || refillTokensPerSecond <= 0) {
            throw new IllegalArgumentException(
                    "refillTokensPerSecond must be finite and > 0, was " + refillTokensPerSecond);
        }
        if (cost < 1) {
            throw new IllegalArgumentException("cost must be at least 1, was " + cost);
        }
    }

    /** Arguments in the order token-bucket.lua reads them: capacity, refill, cost, now. */
    public List<String> toScriptArgs(long nowMs) {
        return List.of(
                Long.toString(capacity),
                Double.toString(refillTokensPerSecond),
                Long.toString(cost),
                Long.toString(nowMs));
    }
}
