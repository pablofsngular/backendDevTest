package com.backenddevtest.similarproducts.domain.port.in;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;

import java.util.List;

public interface SimilarProductsUseCase {

    List<ProductDetail> getSimilarProducts(String productId);
}
