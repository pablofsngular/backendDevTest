package com.backenddevtest.similarproducts.application;

import com.backenddevtest.similarproducts.domain.exception.ProductNotFoundException;
import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimilarProductsServiceTest {

    @Test
    void returnsSimilarProductsPreservingSimilarityOrderEvenWhenFasterItemsFinishFirst() {
        CountDownLatch fastItemsDone = new CountDownLatch(2);

        ProductCatalogPort catalogPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("10", "20", "30");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                if ("10".equals(productId)) {
                    awaitLatch(fastItemsDone);
                } else {
                    fastItemsDone.countDown();
                }
                return Optional.of(sampleProduct(productId));
            }
        };

        SimilarProductsService service = new SimilarProductsService(catalogPort);

        List<ProductDetail> result = service.getSimilarProducts("1");

        assertThat(result)
                .extracting(ProductDetail::id)
                .containsExactly("10", "20", "30");
    }

    @Test
    void fetchesProductDetailsConcurrentlyAcrossVirtualThreads() {
        CountDownLatch allRequestsInFlight = new CountDownLatch(3);

        ProductCatalogPort catalogPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("2", "3", "4");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                allRequestsInFlight.countDown();
                boolean startedConcurrently = awaitLatch(allRequestsInFlight);
                if (!startedConcurrently) {
                    throw new IllegalStateException("Expected concurrent execution for product " + productId);
                }
                return Optional.of(sampleProduct(productId));
            }
        };

        SimilarProductsService service = new SimilarProductsService(catalogPort);

        List<ProductDetail> result = service.getSimilarProducts("1");

        assertThat(result)
                .extracting(ProductDetail::id)
                .containsExactly("2", "3", "4");
    }

    @Test
    void deduplicatesAndSanitizesSimilarIdsKeepingFirstSeenOrder() {
        Map<String, AtomicInteger> invocationCounts = new ConcurrentHashMap<>();

        ProductCatalogPort catalogPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return Arrays.asList(" 3 ", "1", null, "   ", "3", "2", "1");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                invocationCounts.computeIfAbsent(productId, key -> new AtomicInteger()).incrementAndGet();
                return Optional.of(sampleProduct(productId));
            }
        };

        SimilarProductsService service = new SimilarProductsService(catalogPort);

        List<ProductDetail> result = service.getSimilarProducts(" 1 ");

        assertThat(result)
                .extracting(ProductDetail::id)
                .containsExactly("3", "1", "2");
        assertThat(invocationCounts).hasSize(3);
        assertThat(invocationCounts.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(1));
    }

    @Test
    void omitsNotFoundAndFailingSimilarProductsGracefully() {
        ProductCatalogPort catalogPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of("1", "5", "2", "6");
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                return switch (productId) {
                    case "5" -> Optional.empty();
                    case "6" -> throw new RuntimeException("Upstream 500 / Read timeout");
                    default -> Optional.of(sampleProduct(productId));
                };
            }
        };

        SimilarProductsService service = new SimilarProductsService(catalogPort);

        List<ProductDetail> result = service.getSimilarProducts("4");

        assertThat(result)
                .extracting(ProductDetail::id)
                .containsExactly("1", "2");
    }

    @Test
    void propagatesProductNotFoundExceptionWhenRootProductDoesNotExist() {
        ProductCatalogPort catalogPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                throw new ProductNotFoundException(productId);
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                throw new AssertionError("Should not fetch product details when root product does not exist");
            }
        };

        SimilarProductsService service = new SimilarProductsService(catalogPort);

        assertThatThrownBy(() -> service.getSimilarProducts("999"))
                .isInstanceOf(ProductNotFoundException.class)
                .extracting("productId")
                .isEqualTo("999");
    }

    @Test
    void returnsEmptyListWithoutFetchingDetailsWhenSimilarIdsEmptyOrNull() {
        AtomicInteger detailCalls = new AtomicInteger();

        ProductCatalogPort emptyPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return "nullCase".equals(productId) ? null : List.of();
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                detailCalls.incrementAndGet();
                return Optional.empty();
            }
        };

        SimilarProductsService service = new SimilarProductsService(emptyPort);

        assertThat(service.getSimilarProducts("emptyCase")).isEmpty();
        assertThat(service.getSimilarProducts("nullCase")).isEmpty();
        assertThat(detailCalls.get()).isZero();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsNullOrBlankRootProductId(String invalidId) {
        ProductCatalogPort unusedPort = new ProductCatalogPort() {
            @Override
            public List<String> findSimilarProductIds(String productId) {
                return List.of();
            }

            @Override
            public Optional<ProductDetail> findProductDetail(String productId) {
                return Optional.empty();
            }
        };

        SimilarProductsService service = new SimilarProductsService(unusedPort);

        assertThatThrownBy(() -> service.getSimilarProducts(invalidId))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ProductDetail sampleProduct(String id) {
        return new ProductDetail(id, "Product-" + id, new BigDecimal("19.99"), true);
    }

    private static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
