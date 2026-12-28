package com.backenddevtest.similarproducts.application;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.domain.port.in.SimilarProductsUseCase;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class SimilarProductsService implements SimilarProductsUseCase {

    private static final Logger log = LoggerFactory.getLogger(SimilarProductsService.class);

    private final ProductCatalogPort productCatalogPort;
    private final Executor taskExecutor;

    public SimilarProductsService(ProductCatalogPort productCatalogPort) {
        this(productCatalogPort, Executors.newVirtualThreadPerTaskExecutor());
    }

    public SimilarProductsService(ProductCatalogPort productCatalogPort, Executor taskExecutor) {
        this.productCatalogPort = Objects.requireNonNull(productCatalogPort, "productCatalogPort must not be null");
        this.taskExecutor = Objects.requireNonNull(taskExecutor, "taskExecutor must not be null");
    }

    @Override
    public List<ProductDetail> getSimilarProducts(String productId) {
        if (productId == null || productId.isBlank()) {
            throw new IllegalArgumentException("productId must not be null or blank");
        }
        String normalizedProductId = productId.trim();

        List<String> rawSimilarIds = productCatalogPort.findSimilarProductIds(normalizedProductId);
        if (rawSimilarIds == null || rawSimilarIds.isEmpty()) {
            return List.of();
        }

        List<String> uniqueOrderedIds = rawSimilarIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();

        if (uniqueOrderedIds.isEmpty()) {
            return List.of();
        }

        List<CompletableFuture<Optional<ProductDetail>>> detailFutures = uniqueOrderedIds.stream()
                .map(similarId -> fetchProductDetailAsync(normalizedProductId, similarId))
                .toList();

        return detailFutures.stream()
                .map(CompletableFuture::join)
                .flatMap(Optional::stream)
                .toList();
    }

    private CompletableFuture<Optional<ProductDetail>> fetchProductDetailAsync(
            String rootProductId,
            String similarId
    ) {
        return CompletableFuture
                .supplyAsync(
                        () -> Objects.requireNonNullElse(
                                productCatalogPort.findProductDetail(similarId),
                                Optional.<ProductDetail>empty()
                        ),
                        taskExecutor
                )
                .exceptionally(ex -> {
                    log.debug("Omitting unavailable similar product '{}' for root product '{}': {}",
                            similarId, rootProductId, ex.getMessage());
                    return Optional.empty();
                });
    }
}
