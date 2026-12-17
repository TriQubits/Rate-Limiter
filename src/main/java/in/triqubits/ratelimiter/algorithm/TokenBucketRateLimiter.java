package in.triqubits.ratelimiter.algorithm;

import in.triqubits.ratelimiter.store.RedisStateStore;

import java.util.Objects;

/**
 * Checks requests against a token bucket. The settings are validated when they are built,
 * and the script is run through the store by its built-in name.
 */
public class TokenBucketRateLimiter {

    private static final String ALGORITHM = "token-bucket";

    private final RedisStateStore store;
    private final TokenBucketSettings settings;

    public TokenBucketRateLimiter(RedisStateStore store, TokenBucketSettings settings) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
    }

    public RateLimitResult tryConsume(String key, long nowMs) {
        String[] args = settings.toScriptArgs(nowMs).toArray(new String[0]);
        return RateLimitResult.fromScriptValues(store.execute(ALGORITHM, key, args));
    }
}
