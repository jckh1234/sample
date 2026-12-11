package com.example.ratelimit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers {@link RateLimitInterceptor} for {@code /api/xyz} and enables the
 * scheduled eviction of expired windows.
 *
 * <p>{@code /api/xyz} is the exact sample path. {@code /api/xyz/**} covers paths
 * under it. This is a separate example from {@link RateLimitFilter}. Registering
 * both counts each request twice, because each example keeps its own map.
 */
@Configuration
@EnableScheduling
public class RateLimitConfiguration implements WebMvcConfigurer {

    @Bean
    public RateLimitInterceptor rateLimitInterceptor() {
        return new RateLimitInterceptor();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(rateLimitInterceptor())
                .addPathPatterns("/api/xyz", "/api/xyz/**");
    }
}
