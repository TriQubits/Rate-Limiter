package in.triqubits.ratelimiter.configs.redisConfig;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Library-owned Redis settings from {@code ratelimiter.redis.*}.
 * Connection details, authentication, pooling, and timeouts are provided by the host
 * application via standard {@code spring.data.redis.*} properties or custom Redis beans.
 */
@ConfigurationProperties(prefix = "ratelimiter.redis")
public class RateLimiterRedisProperties {

    private boolean enabled = false;
    /** Start of every key, for example {@code rl} gives {@code rl:api_key_8f3a}. */
    private String keyPrefix = "rl";
    /** Maximum number of distinct Lua scripts cached in memory ({@code >= 1}). */
    private int maxCachedScripts = 256;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public int getMaxCachedScripts() {
        return maxCachedScripts;
    }

    public void setMaxCachedScripts(int maxCachedScripts) {
        this.maxCachedScripts = maxCachedScripts;
    }
}
