package in.triqubits.ratelimiter.core.tokenbucket;

/**
 * Saved state of one token bucket.
 *
 * @param tokens       tokens currently in the bucket (may be fractional)
 * @param lastRefillMs epoch milliseconds when tokens was last brought up to date
 */
public record BucketState(double tokens, long lastRefillMs) {

    public BucketState {
        if (!Double.isFinite(tokens) || tokens < 0) {
            throw new IllegalArgumentException("tokens must be finite and >= 0, was " + tokens);
        }
    }
}
