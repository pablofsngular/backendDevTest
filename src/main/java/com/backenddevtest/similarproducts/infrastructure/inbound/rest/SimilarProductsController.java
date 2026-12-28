package com.backenddevtest.similarproducts.infrastructure.inbound.rest;

import com.backenddevtest.similarproducts.domain.port.in.SimilarProductsUseCase;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/product")
public class SimilarProductsController {

    private final SimilarProductsUseCase similarProductsUseCase;

    public SimilarProductsController(SimilarProductsUseCase similarProductsUseCase) {
        this.similarProductsUseCase = Objects.requireNonNull(
                similarProductsUseCase,
                "similarProductsUseCase must not be null"
        );
    }

    @GetMapping(value = "/{productId}/similar", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<ProductDetailResponse> getSimilarProducts(@PathVariable String productId) {
        return similarProductsUseCase.getSimilarProducts(productId).stream()
                .map(ProductDetailResponse::fromDomain)
                .toList();
    }
}
