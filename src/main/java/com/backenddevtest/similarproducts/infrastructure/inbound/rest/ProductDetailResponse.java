package com.backenddevtest.similarproducts.infrastructure.inbound.rest;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;

import java.math.BigDecimal;

public record ProductDetailResponse(
        String id,
        String name,
        BigDecimal price,
        boolean availability
) {
    public static ProductDetailResponse fromDomain(ProductDetail detail) {
        return new ProductDetailResponse(
                detail.id(),
                detail.name(),
                detail.price(),
                detail.availability()
        );
    }
}
