package in.triqubits.ratelimiter.configs.redisConfig;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuration properties under {@code ratelimiter.redis}.
 */
@ConfigurationProperties(prefix = "ratelimiter.redis")
public class RateLimiterRedisProperties {

    private boolean enabled = false;
    /** Key prefix producing {@code <keyPrefix>:<algorithm>:<key>}. */
    private String keyPrefix = "rl";
    /** Maps algorithm names to Spring resource locations (e.g. {@code classpath:lua/token-bucket.lua}). */
    private Map<String, String> scripts = new LinkedHashMap<>();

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

    public Map<String, String> getScripts() {
        return scripts;
    }

    public void setScripts(Map<String, String> scripts) {
        this.scripts = scripts == null ? new LinkedHashMap<>() : scripts;
    }
}
