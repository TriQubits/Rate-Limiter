package in.triqubits.ratelimiter.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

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
    void offersOnlyTheBuiltInAlgorithms() {
        assertThat(store.algorithms()).containsExactly("token-bucket");
    }

    @Test
    void tokenBucketRunsAndStoresStateUnderAlgorithmNamespace() {
        // capacity 5, refill 1 token/sec, cost 1, now 0
        List<Object> result = store.execute("token-bucket", "nachiket", "5", "1", "1", "0");

        assertThat(result).containsExactly(1L, 0L, 4L, 0L, 1000L);
        assertThat(raw.hasKey("rl:token-bucket:nachiket")).isTrue();
        assertThat(raw.hasKey("rl:nachiket")).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "0|1|1|0|capacity must be a whole number >= 1, got 0",
            "2.5|1|1|0|capacity must be a whole number >= 1, got 2.5",
            "abc|1|1|0|capacity must be a whole number >= 1, got abc",
            "5|0|1|0|refill rate must be a finite number > 0, got 0",
            "5|-1|1|0|refill rate must be a finite number > 0, got -1",
            "5|1e999|1|0|refill rate must be a finite number > 0, got 1e999",
            "5|1|0|0|cost must be a whole number >= 1, got 0",
            "5|1|1.5|0|cost must be a whole number >= 1, got 1.5",
            "5|1|1|-1|now must be a whole number of milliseconds >= 0, got -1",
            "5|1|1|1.5|now must be a whole number of milliseconds >= 0, got 1.5"
    })
    void rejectsBadArgumentsWithAClearMessageAndWritesNothing(
            String capacity, String refill, String cost, String now, String expectedMessage) {
        assertThatThrownBy(() -> store.execute("token-bucket", "nachiket", capacity, refill, cost, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("token-bucket: " + expectedMessage);
        assertThat(raw.hasKey("rl:token-bucket:nachiket")).isFalse();
    }

    @Test
    void rejectsWrongArgumentCount() {
        assertThatThrownBy(() -> store.execute("token-bucket", "nachiket", "5", "1", "1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("token-bucket: expected 4 arguments, got 3");
    }

    @Test
    void rejectsUnknownAlgorithmAndBlankKey() {
        assertThatThrownBy(() -> store.execute("leaky-bucket", "nachiket", "5", "1", "1", "0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("leaky-bucket");
        assertThatThrownBy(() -> store.execute("token-bucket", " ", "5", "1", "1", "0"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
