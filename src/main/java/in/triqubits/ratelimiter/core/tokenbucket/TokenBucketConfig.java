package in.triqubits.ratelimiter.core.tokenbucket;

/**
 * Rules for one token bucket. Everything that controls behavior lives here.
 *
 * @param capacity              maximum tokens the bucket holds (burst size)
 * @param refillTokensPerSecond tokens added per second (sustained rate)
 * @param cost                  tokens each request consumes
 */
public record TokenBucketConfig(long capacity, double refillTokensPerSecond, long cost) {

    public TokenBucketConfig {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0, was " + capacity);
        }
        if (!Double.isFinite(refillTokensPerSecond) || refillTokensPerSecond <= 0) {
            throw new IllegalArgumentException(
                    "refillTokensPerSecond must be finite and > 0, was " + refillTokensPerSecond);
        }
        if (cost <= 0) {
            throw new IllegalArgumentException("cost must be > 0, was " + cost);
        }
    }
}