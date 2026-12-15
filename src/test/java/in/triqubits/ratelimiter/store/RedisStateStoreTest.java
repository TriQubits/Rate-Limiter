package in.triqubits.ratelimiter.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisStateStoreTest {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static final String FIXED_WINDOW_LUA = """
            local limit = tonumber(ARGV[1])
            local windowMs = tonumber(ARGV[2])
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('PEXPIRE', KEYS[1], windowMs)
            end
            if count <= limit then
              return {1, limit - count}
            end
            return {0, 0}
            """;

    private static final String TOKEN_BUCKET_LUA = """
            local capacity = tonumber(ARGV[1])
            local refillRatePerSec = tonumber(ARGV[2])
            local nowMs = tonumber(ARGV[3])
            local requested = tonumber(ARGV[4])
            local ttlMs = tonumber(ARGV[5])

            local state = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(state[1])
            local lastTs = tonumber(state[2])

            if tokens == nil then
              tokens = capacity
              lastTs = nowMs
            else
              local elapsedSec = math.max(0, (nowMs - lastTs) / 1000.0)
              tokens = math.min(capacity, tokens + elapsedSec * refillRatePerSec)
              lastTs = nowMs
            end

            local allowed = 0
            if tokens >= requested then
              tokens = tokens - requested
              allowed = 1
            end

            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(lastTs))
            redis.call('PEXPIRE', KEYS[1], ttlMs)
            return {allowed, math.floor(tokens)}
            """;

    private static final String SLIDING_WINDOW_LOG_LUA = """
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

    private static final String LEAKY_BUCKET_LUA = """
            local capacity = tonumber(ARGV[1])
            local leakPerSec = tonumber(ARGV[2])
            local nowMs = tonumber(ARGV[3])
            local ttlMs = tonumber(ARGV[4])

            local state = redis.call('HMGET', KEYS[1], 'level', 'ts')
            local level = tonumber(state[1]) or 0
            local lastTs = tonumber(state[2]) or nowMs

            local elapsedSec = math.max(0, (nowMs - lastTs) / 1000.0)
            level = math.max(0, level - elapsedSec * leakPerSec)

            local allowed = 0
            if level + 1 <= capacity then
              level = level + 1
              allowed = 1
            end

            redis.call('HSET', KEYS[1], 'level', tostring(level), 'ts', tostring(nowMs))
            redis.call('PEXPIRE', KEYS[1], ttlMs)
            return {allowed, math.floor(capacity - level)}
            """;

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
        assertThatThrownBy(() -> store.registerScript(" ", "return {1}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.registerScript("fixed-window", " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.registerScript("missing", new ClassPathResource("does-not-exist.lua")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.execute("unregistered-algo", "alice", "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.executeLongs("unregistered-algo", "alice", "1"))
                .isInstanceOf(IllegalArgumentException.class);

        store.registerScript("noop", "return {1}");
        assertThatThrownBy(() -> store.execute("noop", " ", "1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.execute("noop", List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.execute("noop", "alice", new String[] {null}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void executesRegisteredFixedWindowLuaScriptInRedis() {
        store.registerScript("fixed-window", FIXED_WINDOW_LUA);

        assertThat(store.hasScript("fixed-window")).isTrue();
        assertThat(store.executeLongs("fixed-window", "alice", "2", "60000")).containsExactly(1L, 1L);
        assertThat(store.executeLongs("fixed-window", "alice", "2", "60000")).containsExactly(1L, 0L);
        assertThat(store.executeLongs("fixed-window", "alice", "2", "60000")).containsExactly(0L, 0L);
        assertThat(raw.opsForValue().get("rl:fixed-window:alice")).isEqualTo("3");
    }

    @Test
    void executesRegisteredTokenBucketLuaScriptInRedis() {
        store.registerScript("token-bucket", TOKEN_BUCKET_LUA);

        assertThat(store.executeLongs("token-bucket", "alice", "2", "1", "10000", "1", "60000"))
                .containsExactly(1L, 1L);
        assertThat(store.executeLongs("token-bucket", "alice", "2", "1", "10000", "1", "60000"))
                .containsExactly(1L, 0L);
        assertThat(store.executeLongs("token-bucket", "alice", "2", "1", "10000", "1", "60000"))
                .containsExactly(0L, 0L);
        assertThat(store.executeLongs("token-bucket", "alice", "2", "1", "11000", "1", "60000"))
                .containsExactly(1L, 0L);
        assertThat(raw.type("rl:token-bucket:alice")).isEqualTo(DataType.HASH);
    }

    @Test
    void executesRegisteredSlidingWindowLogAndLeakyBucketScriptsWithoutKeyCollision() {
        store.registerScript("sliding-window-log", SLIDING_WINDOW_LOG_LUA);
        store.registerScript("leaky-bucket", LEAKY_BUCKET_LUA);

        assertThat(store.executeLongs("sliding-window-log", "alice", "10000", "1000", "2", "req-1"))
                .containsExactly(1L, 1L);
        assertThat(store.executeLongs("sliding-window-log", "alice", "10000", "1000", "2", "req-2"))
                .containsExactly(1L, 2L);
        assertThat(store.executeLongs("sliding-window-log", "alice", "10000", "1000", "2", "req-3"))
                .containsExactly(0L, 2L);

        assertThat(store.executeLongs("leaky-bucket", "alice", "2", "1", "10000", "60000"))
                .containsExactly(1L, 1L);
        assertThat(store.executeLongs("leaky-bucket", "alice", "2", "1", "10000", "60000"))
                .containsExactly(1L, 0L);
        assertThat(store.executeLongs("leaky-bucket", "alice", "2", "1", "10000", "60000"))
                .containsExactly(0L, 0L);

        assertThat(raw.type("rl:sliding-window-log:alice")).isEqualTo(DataType.ZSET);
        assertThat(raw.type("rl:leaky-bucket:alice")).isEqualTo(DataType.HASH);
    }

    @Test
    void executesLuaScriptReturningMixedLongAndStringValues() {
        String mixedScript = """
                if ARGV[1] == 'allow' then
                  return {1, 'ALLOWED', 42}
                end
                return {0, 'THROTTLED', 0}
                """;
        store.registerScript("policy-check", mixedScript);

        assertThat(store.execute("policy-check", "alice", "allow"))
                .containsExactly(1L, "ALLOWED", 42L);
        assertThat(store.execute("policy-check", "alice", "deny"))
                .containsExactly(0L, "THROTTLED", 0L);
        assertThatThrownBy(() -> store.executeLongs("policy-check", "alice", "allow"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void registersLuaScriptFromResourceAndSupportsMultiKeyExecution() {
        String dualKeyScript = """
                local a = redis.call('INCR', KEYS[1])
                local b = redis.call('INCR', KEYS[2])
                return {a, b}
                """;
        store.registerScript(
                "dual-counter",
                new ByteArrayResource(dualKeyScript.getBytes(StandardCharsets.UTF_8)));

        assertThat(store.executeLongs("dual-counter", List.of("alice:curr", "alice:prev")))
                .containsExactly(1L, 1L);
        assertThat(store.executeLongs("dual-counter", List.of("alice:curr", "alice:prev")))
                .containsExactly(2L, 2L);
        assertThat(store.unregisterScript("dual-counter")).isTrue();
        assertThat(store.hasScript("dual-counter")).isFalse();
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
            broken.registerScript("fixed-window", FIXED_WINDOW_LUA);
            long startedAt = System.nanoTime();

            assertThatThrownBy(() -> broken.execute("fixed-window", "alice", "2", "60000"))
                    .isInstanceOf(RuntimeException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(5));
        } finally {
            brokenFactory.destroy();
        }
    }
}