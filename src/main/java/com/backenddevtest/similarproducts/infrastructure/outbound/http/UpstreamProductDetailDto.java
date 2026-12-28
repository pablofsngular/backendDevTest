package com.backenddevtest.similarproducts.infrastructure.outbound.http;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UpstreamProductDetailDto(
        String id,
        String name,
        BigDecimal price,
        Boolean availability
) {

    public ProductDetail toDomain() {
        if (id == null || id.isBlank()
                || name == null || name.isBlank()
                || price == null
                || availability == null) {
            throw new UpstreamCatalogException("Incomplete upstream product detail payload: " + this);
        }
        return new ProductDetail(id, name, price, availability);
    }
}
