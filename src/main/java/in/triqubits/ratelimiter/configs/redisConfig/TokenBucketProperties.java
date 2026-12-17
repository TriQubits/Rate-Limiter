package in.triqubits.ratelimiter.configs.redisConfig;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "ratelimiter.redis.token-bucket")
public record TokenBucketProperties(
        @DefaultValue("10") long capacity,
        @DefaultValue("1.0") double refillTokensPerSecond,
        @DefaultValue("1") long cost) {
}
