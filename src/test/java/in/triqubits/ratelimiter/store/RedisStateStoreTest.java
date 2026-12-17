package in.triqubits.ratelimiter.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisStateStoreTest {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate raw;
    private RedisStateStore store;

    @BeforeAll
    static void startRedis() {
        REDIS.start();
    }

    @AfterAll
    static void stopRedis() {
        REDIS.stop();
    }

    @BeforeEach
    void setUp() {
        RedisStandaloneConfiguration config =
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379));
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(1000))
                .shutdownTimeout(Duration.ZERO)
                .build();
        connectionFactory = new LettuceConnectionFactory(config, clientConfig);
        connectionFactory.afterPropertiesSet();

        raw = new StringRedisTemplate(connectionFactory);
        raw.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
        store = new RedisStateStore(raw, "rl");
    }

    @AfterEach
    void tearDown() {
        connectionFactory.destroy();
    }

    @Test
    void readsAndChecksKeys() {
        raw.opsForValue().set("rl:nachiket", "3");
        raw.opsForValue().set("rl:aayushi", "7");

        assertThat(store.exists("nachiket")).isTrue();
        assertThat(store.exists("missing")).isFalse();
        assertThat(store.get("nachiket")).isEqualTo("3");
        assertThat(store.multiGet(List.of("nachiket", "missing", "aayushi")))
                .containsExactly("3", null, "7");
    }

    @Test
    void executesLuaScriptFromFile(@TempDir Path tempDir) throws IOException {
        Path scriptFile = tempDir.resolve("incr.lua");
        Files.writeString(scriptFile, "return {redis.call('INCR', KEYS[1]), ARGV[1]}");

        assertThat(store.execute(scriptFile, List.of("nachiket"), "OK")).containsExactly(1L, "OK");
        assertThat(store.execute(scriptFile.toString(), List.of("nachiket"), "OK")).containsExactly(2L, "OK");
        assertThat(store.get("nachiket")).isEqualTo("2");
    }

    @Test
    void rejectsMissingFileOrBlankKey() {
        assertThatThrownBy(() -> store.get(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.execute("nonexistent-script.lua", List.of("nachiket")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

