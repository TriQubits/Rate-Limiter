package in.triqubits.ratelimiter.configs;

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
            .withConfiguration(AutoConfigurations.of(RateLimiterRedisAutoConfig.class));

    @Test
    void doesNotCreateStoreByDefault() {
        contextRunner
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> assertThat(context).doesNotHaveBean(RedisStateStore.class));
    }

    @Test
    void createsStoreWhenEnabled() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> {
                    StringRedisTemplate template = new StringRedisTemplate();
                    template.setConnectionFactory(mock(RedisConnectionFactory.class));
                    return template;
                })
                .run(context -> assertThat(context).hasSingleBean(RedisStateStore.class));
    }
}
