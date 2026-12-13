package dev.banking.gateway.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration
@ConditionalOnProperty(name = "banking.rate-limit.enabled", havingValue = "true")
class RedisRateLimitConfiguration {
    @Bean
    FilterRegistrationBean<RedisRateLimitFilter> redisRateLimitFilter(StringRedisTemplate redis) {
        var registration = new FilterRegistrationBean<>(new RedisRateLimitFilter(redis));
        registration.setName("redisRateLimitFilter");
        registration.setOrder(-99);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
