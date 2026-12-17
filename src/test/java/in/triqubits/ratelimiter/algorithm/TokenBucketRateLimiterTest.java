package in.triqubits.ratelimiter.algorithm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenBucketRateLimiterTest extends RedisBackedTest {

    @Test
    void firstCallReturnsNamedFields() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(store, new TokenBucketSettings(5, 1.0, 1));

        RateLimitResult result = limiter.tryConsume("nachiket", 0);

        assertThat(result).isEqualTo(new RateLimitResult(true, false, 4, 0, 1000));
    }

    @Test
    void refusedCallReturnsRetryTime() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(store, new TokenBucketSettings(5, 1.0, 1));
        for (int i = 0; i < 5; i++) {
            limiter.tryConsume("nachiket", 0);
        }

        RateLimitResult result = limiter.tryConsume("nachiket", 0);

        assertThat(result).isEqualTo(new RateLimitResult(false, false, 0, 1000, 5000));
    }

    @Test
    void costAboveCapacityIsMarkedNeverAllowed() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(store, new TokenBucketSettings(5, 1.0, 10));

        RateLimitResult result = limiter.tryConsume("nachiket", 0);

        assertThat(result).isEqualTo(new RateLimitResult(false, true, 5, 0, 0));
    }

    // Each row is rejected by the settings class and by the script, so the two rule sets must agree.
    @ParameterizedTest
    @CsvSource({
            "0,1.0,1",
            "5,0.0,1",
            "5,-1.0,1",
            "5,Infinity,1",
            "5,NaN,1",
            "5,1.0,0",
            "5,1.0,-1"
    })
    void badValuesAreRejectedByTheSettingsClassAndByTheScript(long capacity, double refill, long cost) {
        assertThatThrownBy(() -> new TokenBucketSettings(capacity, refill, cost))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> store.execute("token-bucket", "parity",
                String.valueOf(capacity), String.valueOf(refill), String.valueOf(cost), "0"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
