package in.triqubits.ratelimiter.configs.redisConfig;

import in.triqubits.ratelimiter.configs.RateLimiterAutoConfig;
import in.triqubits.ratelimiter.store.RedisStateStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ResourceLoader;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Configures {@link RedisStateStore} and registers algorithm Lua scripts from
 * {@code ratelimiter.redis.scripts} when enabled.
 */
@AutoConfiguration(
        after = RateLimiterAutoConfig.class,
        afterName = {
                "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
        })
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "ratelimiter.redis", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(RateLimiterRedisProperties.class)
public class RateLimiterRedisAutoConfig {

    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnMissingBean
    public RedisStateStore redisStateStore(
            StringRedisTemplate redisTemplate,
            RateLimiterRedisProperties properties,
            ResourceLoader resourceLoader) {
        RedisStateStore store = new RedisStateStore(redisTemplate, properties.getKeyPrefix());
        properties.getScripts().forEach((algorithm, location) ->
                store.registerScript(algorithm, resourceLoader.getResource(location)));
        return store;
    }
}
