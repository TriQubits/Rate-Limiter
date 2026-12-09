package in.triqubits.ratelimiter.core.tokenbucket;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import in.triqubits.ratelimiter.core.Evaluation;
import in.triqubits.ratelimiter.core.RateLimitResult;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TokenBucketTest {

    // Each case in the JSON file runs as its own test
    @TestFactory
    Stream<DynamicTest> casesFromJsonFile() throws IOException {
        List<Case> cases;
        try (InputStream in = getClass().getResourceAsStream("/token-bucket-cases.json")) {
            cases = new ObjectMapper().readValue(in, new TypeReference<List<Case>>() {});
        }
        return cases.stream().map(c -> DynamicTest.dynamicTest(c.name(), () -> runCase(c)));
    }

    // Two configs with the same calls should not give the same answers.
    @Test
    void differentConfigsBehaveDifferently() {
        int allowedWithRoomyBucket = countAllowed(new TokenBucketConfig(5, 1.0, 1), 3);
        int allowedWithSmallBucket = countAllowed(new TokenBucketConfig(2, 10.0, 1), 3);

        assertEquals(3, allowedWithRoomyBucket);
        assertEquals(2, allowedWithSmallBucket);
    }

    // A bad config should fail when it is built, not later when a request arrives.
    @Test
    void invalidConfigIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(0, 1.0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(-1, 1.0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(5, 0.0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(5, -1.0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(5, Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(5, 1.0, 0));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucketConfig(5, 1.0, -1));
    }

    private static int countAllowed(TokenBucketConfig config, int calls) {
        TokenBucket bucket = new TokenBucket(config);
        BucketState state = bucket.initialState(0);
        int allowed = 0;
        for (int i = 0; i < calls; i++) {
            Evaluation<BucketState> eval = bucket.tryConsume(state, 0);
            state = eval.newState();
            if (eval.result().allowed()) {
                allowed++;
            }
        }
        return allowed;
    }

    private static void runCase(Case c) {
        TokenBucket bucket = new TokenBucket(
                new TokenBucketConfig(c.capacity(), c.refillTokensPerSecond(), c.cost()));
        BucketState state = bucket.initialState(c.startMs());

        for (int i = 0; i < c.steps().size(); i++) {
            Step step = c.steps().get(i);
            Evaluation<BucketState> eval = bucket.tryConsume(state, step.atMs());
            state = eval.newState();
            RateLimitResult result = eval.result();

            String where = "step " + i + " at " + step.atMs() + " ms";
            assertEquals(step.allowed(), result.allowed(), where + " allowed");
            assertEquals(step.neverAllowed(), result.neverAllowed(), where + " neverAllowed");
            assertEquals(step.remaining(), result.remaining(), where + " remaining");
            assertEquals(step.retryAfterMs(), result.retryAfterMs(), where + " retryAfterMs");
            assertEquals(step.resetAfterMs(), result.resetAfterMs(), where + " resetAfterMs");
        }
    }

    record Case(String name, long capacity, double refillTokensPerSecond, long cost,
                long startMs, List<Step> steps) {}

    record Step(long atMs, boolean allowed, boolean neverAllowed, long remaining,
                long retryAfterMs, long resetAfterMs) {}
}
