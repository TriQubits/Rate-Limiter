package in.triqubits.ratelimiter.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.junit.jupiter.api.Assertions.fail;

class RedisStateStoreTest {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static final Duration ONE_MINUTE = Duration.ofSeconds(60);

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
    void rejectsInvalidInputsBeforeCallingRedis() {
        assertThatThrownBy(() -> new RedisStateStore(raw, "  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedisStateStore(raw, "rl", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.read(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.create("alice", Map.of(), ONE_MINUTE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.create("alice", Map.of("tokens", "1"), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);

        Map<String, String> nullValued = new HashMap<>();
        nullValued.put("tokens", null);
        assertThatThrownBy(() -> store.create("alice", nullValued, ONE_MINUTE))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> store.runScript("return {1}", "alice", new String[] {null}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void respectsConfiguredScriptCacheLimit() {
        RedisStateStore tinyCacheStore = new RedisStateStore(raw, "rl", 1);
        assertThat(tinyCacheStore.runScript("return {tonumber(ARGV[1])}", "k1", "10")).containsExactly(10L);
        assertThat(tinyCacheStore.runScript("return {tonumber(ARGV[1]) + 1}", "k2", "20")).containsExactly(21L);
    }

    @Test
    void createStoresAHashAndReadReturnsIt() {
        Map<String, String> state = Map.of("tokens", "7.5", "ts", "1765112345678");

        assertThat(store.create("token-bucket:alice", state, ONE_MINUTE)).isTrue();
        assertThat(store.read("token-bucket:alice")).contains(state);
        assertThat(raw.type("rl:token-bucket:alice")).isEqualTo(DataType.HASH);
        assertThat(raw.opsForHash().entries("rl:token-bucket:alice"))
                .containsOnly(entry("tokens", "7.5"), entry("ts", "1765112345678"));
    }

    @Test
    void readOfAMissingKeyIsEmpty() {
        assertThat(store.read("token-bucket:nobody")).isEmpty();
    }

    @Test
    void createDoesNotOverwriteAnExistingKey() {
        store.create("token-bucket:alice", Map.of("tokens", "10", "ts", "1"), ONE_MINUTE);

        assertThat(store.create("token-bucket:alice", Map.of("tokens", "0", "ts", "2"), ONE_MINUTE)).isFalse();
        assertThat(store.read("token-bucket:alice")).contains(Map.of("tokens", "10", "ts", "1"));
    }

    @Test
    void updateReplacesTheWholeStateWithNoLeftoverFields() {
        store.create("alice", Map.of("tokens", "10", "ts", "1"), ONE_MINUTE);

        assertThat(store.update("alice", Map.of("level", "3", "ts", "99"), ONE_MINUTE)).isTrue();
        assertThat(store.read("alice")).contains(Map.of("level", "3", "ts", "99"));
    }

    @Test
    void updateOfAMissingKeyCreatesNothing() {
        assertThat(store.update("nobody", Map.of("tokens", "1", "ts", "1"), ONE_MINUTE)).isFalse();
        assertThat(raw.hasKey("rl:nobody")).isFalse();
    }

    @Test
    void deleteRemovesTheKey() {
        store.create("alice", Map.of("tokens", "1", "ts", "1"), ONE_MINUTE);

        assertThat(store.delete("alice")).isTrue();
        assertThat(store.read("alice")).isEmpty();
        assertThat(store.delete("alice")).isFalse();
    }

    @Test
    void aKeyExpiresAfterItsTtl() throws InterruptedException {
        store.create("alice", Map.of("tokens", "1", "ts", "1"), Duration.ofMillis(300));
        assertThat(raw.getExpire("rl:alice", TimeUnit.MILLISECONDS)).isPositive();
        assertThat(store.read("alice")).isPresent();

        awaitTrue(Duration.ofSeconds(5), () -> store.read("alice").isEmpty());
    }

    @Test
    void storesTheStateOfEveryAlgorithmShape() {
        Map<String, Map<String, String>> shapes = new LinkedHashMap<>();
        shapes.put("token-bucket", Map.of("tokens", "7.5", "ts", "1765112345678"));
        shapes.put("leaky-bucket", Map.of("level", "2.25", "ts", "1765112345678"));
        shapes.put("fixed-window", Map.of("count", "4", "window_start", "1765112340000"));
        shapes.put("sliding-window-counter", Map.of("current", "3", "previous", "8", "window_start", "1765112340000"));
        shapes.put("gcra", Map.of("tat", "1765112349999"));

        shapes.forEach((algorithm, state) -> {
            String key = algorithm + ":alice";
            assertThat(store.create(key, state, ONE_MINUTE)).as(algorithm).isTrue();
            assertThat(store.read(key)).as(algorithm).contains(state);
            assertThat(store.delete(key)).as(algorithm).isTrue();
        });
    }

    @Test
    void runsAnAlgorithmsOwnScriptEvenWhenItDoesNotFitAHash() {
        String slidingWindowLog = """
                local now, window, limit = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
                redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - window)
                local count = redis.call('ZCARD', KEYS[1])
                if count < limit then
                  redis.call('ZADD', KEYS[1], now, ARGV[4])
                  redis.call('PEXPIRE', KEYS[1], window)
                  return {1, count + 1}
                end
                return {0, count}
                """;
        String key = "sliding-window-log:alice";

        assertThat(store.runScript(slidingWindowLog, key, "10000", "1000", "2", "a")).containsExactly(1L, 1L);
        assertThat(store.runScript(slidingWindowLog, key, "10000", "1000", "2", "b")).containsExactly(1L, 2L);
        assertThat(store.runScript(slidingWindowLog, key, "10000", "1000", "2", "c")).containsExactly(0L, 2L);
        assertThat(store.runScript(slidingWindowLog, key, "11001", "1000", "2", "d")).containsExactly(1L, 1L);

        assertThat(raw.type("rl:" + key)).isEqualTo(DataType.ZSET);
    }

    @Test
    void anUnreachableRedisThrowsQuicklyInsteadOfHanging() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration("localhost", closedPort);
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(500))
                .shutdownTimeout(Duration.ZERO)
                .build();
        LettuceConnectionFactory brokenFactory = new LettuceConnectionFactory(config, clientConfig);
        brokenFactory.afterPropertiesSet();
        try {
            RedisStateStore broken = new RedisStateStore(new StringRedisTemplate(brokenFactory), "rl");
            long startedAt = System.nanoTime();

            assertThatThrownBy(() -> broken.read("alice")).isInstanceOf(RuntimeException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(5));
        } finally {
            brokenFactory.destroy();
        }
    }

    private static void awaitTrue(Duration timeout, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        fail("Condition was not met within " + timeout);
    }
}
