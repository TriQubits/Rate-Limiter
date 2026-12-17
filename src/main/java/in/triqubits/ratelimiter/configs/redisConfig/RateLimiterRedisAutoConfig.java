package in.triqubits.ratelimiter.configs.redisConfig;

import in.triqubits.ratelimiter.algorithm.TokenBucketRateLimiter;
import in.triqubits.ratelimiter.algorithm.TokenBucketSettings;
import in.triqubits.ratelimiter.configs.RateLimiterAutoConfig;
import in.triqubits.ratelimiter.store.RedisStateStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

@AutoConfiguration(
        after = RateLimiterAutoConfig.class,
        afterName = {
                "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
        })
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "ratelimiter.redis", name = "enabled", havingValue = "true")
@EnableConfigurationProperties({RateLimiterRedisProperties.class, TokenBucketProperties.class})
public class RateLimiterRedisAutoConfig {

    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnMissingBean
    public RedisStateStore redisStateStore(
            StringRedisTemplate redisTemplate,
            RateLimiterRedisProperties properties) {
        RedisStateStore store = new RedisStateStore(redisTemplate, properties.getKeyPrefix());
        if (!store.algorithms().contains(properties.getAlgorithm())) {
            throw new IllegalStateException("Unknown rate limit algorithm '" + properties.getAlgorithm()
                    + "' set in ratelimiter.redis.algorithm. Available: " + store.algorithms());
        }
        return store;
    }

    @Bean
    @ConditionalOnMissingBean
    public TokenBucketSettings tokenBucketSettings(TokenBucketProperties properties) {
        return new TokenBucketSettings(
                properties.capacity(),
                properties.refillTokensPerSecond(),
                properties.cost());
    }

    @Bean
    @ConditionalOnBean(RedisStateStore.class)
    @ConditionalOnMissingBean
    public TokenBucketRateLimiter tokenBucketRateLimiter(
            RedisStateStore store,
            TokenBucketSettings settings) {
        return new TokenBucketRateLimiter(store, settings);
    }
}
