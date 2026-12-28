package com.backenddevtest.similarproducts.infrastructure.outbound.cache;

import com.backenddevtest.similarproducts.domain.exception.ProductNotFoundException;
import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import com.backenddevtest.similarproducts.infrastructure.config.CacheProperties;
import com.backenddevtest.similarproducts.infrastructure.outbound.http.UpstreamCatalogException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientProductCatalogAdapterTest {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void tearDown() {
        executor.close();
    }

    @Test
    void cachesSimilarIdsAndProductDetailsUntilTtlExpires() {
        AtomicLong fakeNanos = new AtomicLong(1_000_000_000L);
        AtomicInteger similarCalls = new AtomicInteger();
        AtomicInteger detailCalls = new AtomicInteger();

        ProductCatalogPort delegate = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                similarCalls.incrementAndGet();
                return List.of("2", "3");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                detailCalls.incrementAndGet();
                return Optional.of(new ProductDetail(productId, "Item-" + productId, BigDecimal.TEN, true));
            }
        };

        CacheProperties properties = new CacheProperties(true, Duration.ofSeconds(30), 100, Duration.ofSeconds(5));
        ResilientProductCatalogAdapter adapter = new ResilientProductCatalogAdapter(
                delegate, properties, executor, fakeNanos::get
        );

        assertThat(adapter.findSimilarProductIds("1")).containsExactly("2", "3");
        assertThat(adapter.findSimilarProductIds("1")).containsExactly("2", "3");
        assertThat(similarCalls.get()).isEqualTo(1);

        assertThat(adapter.findProductDetail("2")).isPresent();
        assertThat(adapter.findProductDetail("2")).isPresent();
        assertThat(detailCalls.get()).isEqualTo(1);

        fakeNanos.addAndGet(Duration.ofSeconds(31).toNanos());

        assertThat(adapter.findSimilarProductIds("1")).containsExactly("2", "3");
        assertThat(adapter.findProductDetail("2")).isPresent();
        assertThat(similarCalls.get()).isEqualTo(2);
        assertThat(detailCalls.get()).isEqualTo(2);
    }

    @Test
    void coalescesConcurrentColdCacheMissesIntoSingleUpstreamCall() throws InterruptedException {
        AtomicInteger upstreamCalls = new AtomicInteger();
        CountDownLatch releaseResponse = new CountDownLatch(1);
        CountDownLatch upstreamEntered = new CountDownLatch(1);

        ProductCatalogPort delegate = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("2");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                upstreamCalls.incrementAndGet();
                upstreamEntered.countDown();
                try {
                    releaseResponse.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Optional.of(new ProductDetail(productId, "Dress", new BigDecimal("19.99"), true));
            }
        };

        CacheProperties properties = new CacheProperties(true, Duration.ofSeconds(30), 100, Duration.ofSeconds(5));
        ResilientProductCatalogAdapter adapter = new ResilientProductCatalogAdapter(delegate, properties, executor);

        List<CompletableFuture<Optional<ProductDetail>>> callers = IntStream.range(0, 25)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> adapter.findProductDetail("2"), executor))
                .toList();

        assertThat(upstreamEntered.await(2, TimeUnit.SECONDS)).isTrue();
        releaseResponse.countDown();

        List<Optional<ProductDetail>> results = callers.stream().map(CompletableFuture::join).toList();

        assertThat(results).hasSize(25).allMatch(Optional::isPresent);
        assertThat(upstreamCalls.get()).isEqualTo(1);
    }

    @Test
    void doesNotCacheRootProductNotFoundExceptionAndPropagatesCleanly() {
        AtomicInteger calls = new AtomicInteger();
        ProductCatalogPort delegate = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                if (calls.incrementAndGet() == 1) {
                    throw new ProductNotFoundException(productId);
                }
                return List.of("1");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                return Optional.empty();
            }
        };

        CacheProperties properties = new CacheProperties(true, Duration.ofSeconds(30), 100, Duration.ofSeconds(5));
        ResilientProductCatalogAdapter adapter = new ResilientProductCatalogAdapter(delegate, properties, executor);

        assertThatThrownBy(() -> adapter.findSimilarProductIds("999"))
                .isInstanceOf(ProductNotFoundException.class);
        assertThat(adapter.findSimilarProductIds("999")).containsExactly("1");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void shortCircuitsFailingProductDuringCooldownAndRecoversAfterExpiry() {
        AtomicLong fakeNanos = new AtomicLong(1_000_000_000L);
        AtomicInteger upstreamCalls = new AtomicInteger();
        AtomicBoolean healthy = new AtomicBoolean(false);

        ProductCatalogPort delegate = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("10000");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                upstreamCalls.incrementAndGet();
                if (!healthy.get()) {
                    throw new UpstreamCatalogException("Read timed out");
                }
                return Optional.of(new ProductDetail(productId, "Recovered Coat", new BigDecimal("89.99"), true));
            }
        };

        CacheProperties properties = new CacheProperties(true, Duration.ofSeconds(30), 100, Duration.ofSeconds(5));
        ResilientProductCatalogAdapter adapter = new ResilientProductCatalogAdapter(
                delegate, properties, executor, fakeNanos::get
        );

        assertThatThrownBy(() -> adapter.findProductDetail("10000"))
                .isInstanceOf(UpstreamCatalogException.class)
                .hasMessageContaining("Read timed out");
        assertThat(upstreamCalls.get()).isEqualTo(1);

        assertThatThrownBy(() -> adapter.findProductDetail("10000"))
                .isInstanceOf(UpstreamCatalogException.class)
                .hasMessageContaining("cooldown");
        assertThat(upstreamCalls.get()).isEqualTo(1);

        healthy.set(true);
        fakeNanos.addAndGet(Duration.ofSeconds(6).toNanos());

        Optional<ProductDetail> recovered = adapter.findProductDetail("10000");
        assertThat(recovered).isPresent();
        assertThat(recovered.get().name()).isEqualTo("Recovered Coat");
        assertThat(upstreamCalls.get()).isEqualTo(2);
    }

    @Test
    void bypassesPositiveCacheWhenCacheDisabled() {
        AtomicInteger detailCalls = new AtomicInteger();
        ProductCatalogPort delegate = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("1");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                detailCalls.incrementAndGet();
                return Optional.of(new ProductDetail(productId, "Shirt", BigDecimal.ONE, true));
            }
        };

        CacheProperties properties = new CacheProperties(false, Duration.ofSeconds(30), 100, Duration.ZERO);
        ResilientProductCatalogAdapter adapter = new ResilientProductCatalogAdapter(delegate, properties, executor);

        adapter.findProductDetail("1");
        adapter.findProductDetail("1");

        assertThat(detailCalls.get()).isEqualTo(2);
    }
}
