package com.backenddevtest.similarproducts.domain.port.out;

import com.backenddevtest.similarproducts.domain.model.ProductDetail;

import java.util.List;
import java.util.Optional;

public interface ProductCatalogPort {

    List<String> findSimilarProductIds(String productId);

    Optional<ProductDetail> findProductDetail(String productId);
}
