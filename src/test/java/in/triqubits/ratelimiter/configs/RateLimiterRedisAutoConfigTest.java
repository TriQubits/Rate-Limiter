package in.triqubits.ratelimiter.configs;

import in.triqubits.ratelimiter.algorithm.TokenBucketRateLimiter;
import in.triqubits.ratelimiter.algorithm.TokenBucketSettings;
import in.triqubits.ratelimiter.configs.redisConfig.RateLimiterRedisAutoConfig;
import in.triqubits.ratelimiter.store.RedisStateStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RateLimiterRedisAutoConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RateLimiterRedisAutoConfig.class))
            .withBean(StringRedisTemplate.class, () -> {
                StringRedisTemplate template = new StringRedisTemplate();
                template.setConnectionFactory(mock(RedisConnectionFactory.class));
                return template;
            });

    @Test
    void doesNotCreateStoreByDefault() {
        contextRunner
                .run(context -> assertThat(context).doesNotHaveBean(RedisStateStore.class));
    }

    @Test
    void createsStoreWhenEnabled() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(RedisStateStore.class));
    }

    @Test
    void usesDefaultTokenBucketSettingsWhenNothingIsSet() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .run(context -> assertThat(context.getBean(TokenBucketSettings.class))
                        .isEqualTo(new TokenBucketSettings(10, 1.0, 1)));
    }

    @Test
    void bindsTokenBucketSettingsFromProperties() {
        contextRunner
                .withPropertyValues(
                        "ratelimiter.redis.enabled=true",
                        "ratelimiter.redis.token-bucket.capacity=20",
                        "ratelimiter.redis.token-bucket.refill-tokens-per-second=2.5",
                        "ratelimiter.redis.token-bucket.cost=2")
                .run(context -> assertThat(context.getBean(TokenBucketSettings.class))
                        .isEqualTo(new TokenBucketSettings(20, 2.5, 2)));
    }

    @Test
    void failsAtStartupForInvalidTokenBucketSettings() {
        contextRunner
                .withPropertyValues(
                        "ratelimiter.redis.enabled=true",
                        "ratelimiter.redis.token-bucket.capacity=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("capacity must be at least 1");
                });
    }

    @Test
    void createsTokenBucketRateLimiterWhenStoreExists() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(TokenBucketRateLimiter.class));
    }

    @Test
    void noLimiterWithoutRedisEnabled() {
        contextRunner
                .run(context -> assertThat(context).doesNotHaveBean(TokenBucketRateLimiter.class));
    }

    @Test
    void usesTokenBucketByDefault() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsAtStartupForUnknownAlgorithm() {
        contextRunner
                .withPropertyValues(
                        "ratelimiter.redis.enabled=true",
                        "ratelimiter.redis.algorithm=leaky-bucket")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("leaky-bucket");
                });
    }
}
