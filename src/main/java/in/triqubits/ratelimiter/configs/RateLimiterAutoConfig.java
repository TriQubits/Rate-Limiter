package in.triqubits.ratelimiter.configs;

import in.triqubits.ratelimiter.filter.RateLimiterFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties({RateLimiterProperties.class})
public class RateLimiterAutoConfig {

    @Bean
    @ConditionalOnMissingBean
    public RateLimiterFilter rateLimiterFilter(RateLimiterProperties properties) {
        return new RateLimiterFilter(properties);
    }
}
