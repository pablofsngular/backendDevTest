package com.backenddevtest.similarproducts.infrastructure.outbound.http;

import com.backenddevtest.similarproducts.domain.exception.ProductNotFoundException;
import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
public class HttpProductCatalogAdapter implements ProductCatalogPort {

    private static final ParameterizedTypeReference<List<String>> SIMILAR_IDS_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;

    public HttpProductCatalogAdapter(@Qualifier("upstreamRestClient") RestClient restClient) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
    }

    @Override
    public List<String> findSimilarProductIds(String productId) {
        try {
            return restClient.get()
                    .uri("/product/{productId}/similarids", productId)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == HttpStatus.NOT_FOUND.value()) {
                            throw new ProductNotFoundException(productId);
                        }
                        if (response.getStatusCode().isError()) {
                            throw new UpstreamCatalogException(
                                    "Upstream similarids endpoint returned HTTP " + status
                                            + " for product '" + productId + "'"
                            );
                        }
                        List<String> rawIds = response.bodyTo(SIMILAR_IDS_TYPE);
                        if (rawIds == null || rawIds.isEmpty()) {
                            return List.of();
                        }
                        return rawIds.stream()
                                .filter(Objects::nonNull)
                                .map(String::trim)
                                .filter(id -> !id.isEmpty())
                                .toList();
                    });
        } catch (ProductNotFoundException | UpstreamCatalogException ex) {
            throw ex;
        } catch (RestClientException | HttpMessageConversionException ex) {
            throw new UpstreamCatalogException(
                    "Failed to retrieve similar product IDs for product '" + productId + "'",
                    ex
            );
        }
    }

    @Override
    public Optional<ProductDetail> findProductDetail(String productId) {
        try {
            return restClient.get()
                    .uri("/product/{productId}", productId)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == HttpStatus.NOT_FOUND.value()) {
                            return Optional.empty();
                        }
                        if (response.getStatusCode().isError()) {
                            throw new UpstreamCatalogException(
                                    "Upstream product detail endpoint returned HTTP " + status
                                            + " for product '" + productId + "'"
                            );
                        }
                        UpstreamProductDetailDto dto = response.bodyTo(UpstreamProductDetailDto.class);
                        if (dto == null) {
                            throw new UpstreamCatalogException(
                                    "Empty upstream product detail payload for product '" + productId + "'"
                            );
                        }
                        return Optional.of(dto.toDomain());
                    });
        } catch (UpstreamCatalogException ex) {
            throw ex;
        } catch (RestClientException | HttpMessageConversionException ex) {
            throw new UpstreamCatalogException(
                    "Failed to retrieve product detail for product '" + productId + "'",
                    ex
            );
        }
    }
}
