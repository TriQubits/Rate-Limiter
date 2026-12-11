package in.triqubits.ratelimiter.core;

/**
 * Outcome of one rate-limit check. All durations are milliseconds.
 *
 * @param allowed       true if the request may proceed
 * @param neverAllowed  true if the request costs more than the bucket can hold,
 *                      so it will be refused no matter how long the caller waits
 * @param remaining     whole tokens left after this check
 * @param retryAfterMs  0 if allowed or never allowed; otherwise ms until the request could succeed
 * @param resetAfterMs  ms until the bucket is completely full again
 */
public record RateLimitResult(boolean allowed, boolean neverAllowed, long remaining,
                              long retryAfterMs, long resetAfterMs) {
}
