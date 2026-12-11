package in.triqubits.ratelimiter.core;

/**
 * What one call to {@link RateLimitAlgorithm#tryConsume} returns.
 *
 * @param newState state the caller should persist
 * @param result   decision and numbers for the caller
 */
public record Evaluation<S>(S newState, RateLimitResult result) {}
