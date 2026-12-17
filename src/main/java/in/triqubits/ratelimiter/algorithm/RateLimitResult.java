package in.triqubits.ratelimiter.algorithm;

import java.util.List;

/**
 * Outcome of one token bucket check. Durations are in milliseconds.
 *
 * @param allowed      true if the request may proceed
 * @param neverAllowed true if the request costs more than the bucket holds
 * @param remaining    whole tokens left after this check
 * @param retryAfterMs ms until the request could succeed; 0 if allowed or never allowed
 * @param resetAfterMs ms until the bucket is full again
 */
public record RateLimitResult(boolean allowed, boolean neverAllowed, long remaining,
                              long retryAfterMs, long resetAfterMs) {

    /** Reads the five values returned by token-bucket.lua, in the order the script returns them. */
    public static RateLimitResult fromScriptValues(List<?> values) {
        if (values.size() != 5) {
            throw new IllegalStateException("token-bucket script must return 5 values, got " + values.size());
        }
        return new RateLimitResult(
                number(values.get(0)) == 1,
                number(values.get(1)) == 1,
                number(values.get(2)),
                number(values.get(3)),
                number(values.get(4)));
    }

    private static long number(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        throw new IllegalStateException("expected a number from token-bucket script, got " + value);
    }
}
