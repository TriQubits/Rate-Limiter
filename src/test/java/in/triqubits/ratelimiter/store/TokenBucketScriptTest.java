package in.triqubits.ratelimiter.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketScriptTest {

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
                .commandTimeout(Duration.ofSeconds(5))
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

    // Each scenario from the JSON file runs as its own test, with its own key.
    @TestFactory
    Stream<DynamicTest> scenariosFromJsonFile() throws IOException {
        List<Scenario> scenarios;
        try (InputStream in = getClass().getResourceAsStream("/token-bucket-cases.json")) {
            scenarios = new ObjectMapper().readValue(in, new TypeReference<List<Scenario>>() {});
        }
        return IntStream.range(0, scenarios.size())
                .mapToObj(i -> DynamicTest.dynamicTest(
                        scenarios.get(i).name(),
                        () -> runScenario("scenario-" + i, scenarios.get(i))));
    }

    @Test
    void oneCallStoresTokensTimestampAndExpiry() {
        store.execute("token-bucket", "state", "5", "1", "1", "0");

        assertThat(raw.opsForHash().get("rl:token-bucket:state", "tokens")).isEqualTo("4");
        assertThat(raw.opsForHash().get("rl:token-bucket:state", "ts")).isEqualTo("0");
        assertThat(raw.getExpire("rl:token-bucket:state", TimeUnit.MILLISECONDS)).isBetween(900L, 1000L);
    }

    @Test
    void aBucketThatIsFullAgainLeavesNoKeyBehind() {
        store.execute("token-bucket", "full", "5", "1", "10", "0");

        assertThat(raw.hasKey("rl:token-bucket:full")).isFalse();
    }

    @Test
    void concurrentCallsOnOneKeyAllowExactlyTheCapacity() throws Exception {
        int capacity = 10;
        int callers = 100;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> outcomes = new ArrayList<>();

        for (int i = 0; i < callers; i++) {
            outcomes.add(pool.submit(() -> {
                start.await();
                return (Long) store.execute("token-bucket", "shared", "10", "1", "1", "0").get(0);
            }));
        }
        start.countDown();

        long allowed = 0;
        for (Future<Long> outcome : outcomes) {
            allowed += outcome.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(allowed).isEqualTo(capacity);
    }

    private void runScenario(String key, Scenario scenario) {
        for (int i = 0; i < scenario.steps().size(); i++) {
            Step step = scenario.steps().get(i);
            List<Object> result = store.execute(
                    "token-bucket",
                    key,
                    Long.toString(scenario.capacity()),
                    Double.toString(scenario.refillTokensPerSecond()),
                    Long.toString(scenario.cost()),
                    Long.toString(step.atMs()));

            assertThat(result)
                    .as("step %d at %d ms", i, step.atMs())
                    .containsExactly(
                            bit(step.allowed()),
                            bit(step.neverAllowed()),
                            step.remaining(),
                            step.retryAfterMs(),
                            step.resetAfterMs());
        }
    }

    private static long bit(boolean value) {
        return value ? 1L : 0L;
    }

    record Scenario(String name, long capacity, double refillTokensPerSecond, long cost, List<Step> steps) {}

    record Step(long atMs, boolean allowed, boolean neverAllowed, long remaining,
                long retryAfterMs, long resetAfterMs) {}
}
