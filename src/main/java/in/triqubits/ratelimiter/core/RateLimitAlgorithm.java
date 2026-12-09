package in.triqubits.ratelimiter.core;

/**
 * A rate-limiting algorithm
 * Implementations must not read the system clock, mutate their inputs, or
 * touch any external system. Time is epoch milliseconds, passed in.
 */
public interface RateLimitAlgorithm<S> {

    /** State for a brand-new limit that has never been used (e.g. no key in Redis). */
    S initialState(long nowMs);

    /**
     * Decide whether one request passes.
     *
     * @param state the last saved state
     * @param nowMs current time, epoch milliseconds
     */
    Evaluation<S> tryConsume(S state, long nowMs);
}
