package com.backenddevtest.similarproducts.infrastructure.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.cache")
public record CacheProperties(
        boolean enabled,
        @NotNull Duration ttl,
        @Positive long maximumSize,
        @NotNull Duration failureCooldown
) {
}
