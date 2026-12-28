package com.backenddevtest.similarproducts.infrastructure.outbound.cache;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import com.backenddevtest.similarproducts.infrastructure.config.CacheProperties;
import com.backenddevtest.similarproducts.infrastructure.outbound.http.UpstreamCatalogException;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

public class ResilientProductCatalogAdapter implements ProductCatalogPort {

    private final ProductCatalogPort delegate;
    private final boolean cacheEnabled;
    private final boolean failureCooldownEnabled;
    private final AsyncCache<String, LookupOutcome<List<String>>> similarIdsCache;
    private final AsyncCache<String, LookupOutcome<Optional<ProductDetail>>> productDetailCache;
    private final Cache<String, Boolean> failedProductCooldownCache;

    public ResilientProductCatalogAdapter(
            ProductCatalogPort delegate,
            CacheProperties properties,
            Executor asyncExecutor
    ) {
        this(delegate, properties, asyncExecutor, Ticker.systemTicker());
    }

    public ResilientProductCatalogAdapter(
            ProductCatalogPort delegate,
            CacheProperties properties,
            Executor asyncExecutor,
            Ticker ticker
    ) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        Objects.requireNonNull(asyncExecutor, "asyncExecutor must not be null");
        Objects.requireNonNull(ticker, "ticker must not be null");

        this.cacheEnabled = properties.enabled() && !properties.ttl().isZero() && !properties.ttl().isNegative();
        this.failureCooldownEnabled = !properties.failureCooldown().isZero() && !properties.failureCooldown().isNegative();

        this.similarIdsCache = Caffeine.newBuilder()
                .maximumSize(properties.maximumSize())
                .expireAfterWrite(properties.ttl())
                .executor(asyncExecutor)
                .ticker(ticker)
                .buildAsync();

        this.productDetailCache = Caffeine.newBuilder()
                .maximumSize(properties.maximumSize())
                .expireAfterWrite(properties.ttl())
                .executor(asyncExecutor)
                .ticker(ticker)
                .buildAsync();

        this.failedProductCooldownCache = Caffeine.newBuilder()
                .maximumSize(properties.maximumSize())
                .expireAfterWrite(properties.failureCooldown())
                .ticker(ticker)
                .build();
    }

    @Override
    public List<String> findSimilarProductIds(String productId) {
        if (!cacheEnabled) {
            return delegate.findSimilarProductIds(productId);
        }
        return getOrCompute(similarIdsCache, productId, () -> delegate.findSimilarProductIds(productId));
    }

    @Override
    public Optional<ProductDetail> findProductDetail(String productId) {
        if (failureCooldownEnabled && failedProductCooldownCache.getIfPresent(productId) != null) {
            throw new UpstreamCatalogException(
                    "Fast-failing product detail request for '" + productId + "' during failure cooldown"
            );
        }
        if (!cacheEnabled) {
            return loadDetailTrackingFailures(productId);
        }
        return getOrCompute(productDetailCache, productId, () -> loadDetailTrackingFailures(productId));
    }

    private Optional<ProductDetail> loadDetailTrackingFailures(String productId) {
        try {
            return delegate.findProductDetail(productId);
        } catch (UpstreamCatalogException ex) {
            if (failureCooldownEnabled) {
                failedProductCooldownCache.put(productId, Boolean.TRUE);
            }
            throw ex;
        }
    }

    private static <T> T getOrCompute(
            AsyncCache<String, LookupOutcome<T>> cache,
            String key,
            Supplier<T> supplier
    ) {
        CompletableFuture<LookupOutcome<T>> future = cache.get(
                key,
                (ignoredKey, executor) -> CompletableFuture.supplyAsync(() -> captureOutcome(supplier), executor)
        );
        LookupOutcome<T> outcome = future.join();
        if (outcome instanceof LookupOutcome.Failure<T>(RuntimeException error)) {
            cache.asMap().remove(key, future);
            throw error;
        }
        return ((LookupOutcome.Success<T>) outcome).value();
    }

    private static <T> LookupOutcome<T> captureOutcome(Supplier<T> supplier) {
        try {
            return new LookupOutcome.Success<>(supplier.get());
        } catch (RuntimeException ex) {
            return new LookupOutcome.Failure<>(ex);
        }
    }

    private sealed interface LookupOutcome<T> {
        record Success<T>(T value) implements LookupOutcome<T> {}
        record Failure<T>(RuntimeException error) implements LookupOutcome<T> {}
    }
}
