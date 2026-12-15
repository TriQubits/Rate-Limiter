package in.triqubits.ratelimiter.configs;

import in.triqubits.ratelimiter.configs.redisConfig.RateLimiterRedisAutoConfig;
import in.triqubits.ratelimiter.configs.redisConfig.RateLimiterRedisProperties;
import in.triqubits.ratelimiter.store.RedisStateStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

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
    void createsStoreAndRegistersConfiguredScripts(@TempDir Path tempDir) throws IOException {
        Path scriptFile = tempDir.resolve("fixed-window.lua");
        Files.writeString(scriptFile, "return {1, 1}");

        contextRunner
                .withPropertyValues(
                        "ratelimiter.redis.enabled=true",
                        "ratelimiter.redis.key-prefix=custom-rl",
                        "ratelimiter.redis.scripts.fixed-window=file:" + scriptFile.toAbsolutePath())
                .withBean(StringRedisTemplate.class, () -> {
                    StringRedisTemplate template = new StringRedisTemplate();
                    template.setConnectionFactory(mock(RedisConnectionFactory.class));
                    return template;
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisStateStore.class);
                    RateLimiterRedisProperties props = context.getBean(RateLimiterRedisProperties.class);
                    assertThat(props.getKeyPrefix()).isEqualTo("custom-rl");

                    RedisStateStore store = context.getBean(RedisStateStore.class);
                    assertThat(store.hasScript("fixed-window")).isTrue();
                    assertThat(store.hasScript("token-bucket")).isFalse();
                });
    }

    @Test
    void backsOffWhenStringRedisTemplateIsMissing() {
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(RedisStateStore.class));
    }

    @Test
    void respectsCustomRedisStateStoreBean() {
        RedisStateStore custom = new RedisStateStore(new StringRedisTemplate(), "override");
        contextRunner
                .withPropertyValues("ratelimiter.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisStateStore.class, () -> custom)
                .run(context -> assertThat(context.getBean(RedisStateStore.class)).isSameAs(custom));
    }
}