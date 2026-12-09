package in.triqubits.ratelimiter.core.tokenbucket;

import in.triqubits.ratelimiter.core.Evaluation;
import in.triqubits.ratelimiter.core.RateLimitAlgorithm;
import in.triqubits.ratelimiter.core.RateLimitResult;

public final class TokenBucket implements RateLimitAlgorithm<BucketState> {

    /** Tolerance that absorbs floating-point noise (0.9999999999 counts as 1). */
    private static final double EPS = 1e-9;

    private final long capacity;
    private final long cost;
    private final double refillPerMs;

    public TokenBucket(TokenBucketConfig config) {
        this.capacity = config.capacity();
        this.cost = config.cost();
        this.refillPerMs = config.refillTokensPerSecond() / 1000.0;
    }

    @Override
    public BucketState initialState(long nowMs) {
        return new BucketState(capacity, nowMs);
    }

    @Override
    public Evaluation<BucketState> tryConsume(BucketState state, long nowMs) {
        // a backwards clock counts as zero elapsed time
        long elapsedMs = Math.max(0, nowMs - state.lastRefillMs());
        double refilled = Math.min(capacity, state.tokens() + elapsedMs * refillPerMs);
        long lastRefillMs = Math.max(state.lastRefillMs(), nowMs);

        // a request bigger than the whole bucket can never pass
        boolean neverAllowed = cost > capacity;
        boolean allowed = !neverAllowed && refilled + EPS >= cost;
        double tokensAfter = allowed ? Math.max(0, refilled - cost) : refilled;

        long retryAfterMs = 0;
        if (!allowed && !neverAllowed) {
            // 0 would read as "allowed", so a refused request waits at least 1 ms
            retryAfterMs = Math.max(1, ceilMs((cost - refilled) / refillPerMs));
        }
        long resetAfterMs = ceilMs((capacity - tokensAfter) / refillPerMs);
        long remaining = (long) Math.floor(tokensAfter + EPS);

        return new Evaluation<>(
                new BucketState(tokensAfter, lastRefillMs),
                new RateLimitResult(allowed, neverAllowed, remaining, retryAfterMs, resetAfterMs));
    }

    private static long ceilMs(double ms) {
        return (long) Math.ceil(ms - EPS); // stops 600.0000000001 from becoming 601
    }
}
