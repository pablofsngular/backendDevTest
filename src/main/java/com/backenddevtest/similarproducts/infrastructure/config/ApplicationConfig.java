package com.backenddevtest.similarproducts.infrastructure.config;

import com.backenddevtest.similarproducts.application.SimilarProductsService;
import com.backenddevtest.similarproducts.domain.port.in.SimilarProductsUseCase;
import com.backenddevtest.similarproducts.domain.port.out.ProductCatalogPort;
import com.backenddevtest.similarproducts.infrastructure.outbound.cache.ResilientProductCatalogAdapter;
import com.backenddevtest.similarproducts.infrastructure.outbound.http.HttpProductCatalogAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
public class ApplicationConfig {

    @Bean(destroyMethod = "close")
    public ExecutorService catalogVirtualExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    @Primary
    public ProductCatalogPort resilientProductCatalogPort(
            HttpProductCatalogAdapter httpProductCatalogAdapter,
            CacheProperties cacheProperties,
            ExecutorService catalogVirtualExecutor
    ) {
        return new ResilientProductCatalogAdapter(
                httpProductCatalogAdapter,
                cacheProperties,
                catalogVirtualExecutor
        );
    }

    @Bean
    public SimilarProductsUseCase similarProductsUseCase(
            ProductCatalogPort productCatalogPort,
            ExecutorService catalogVirtualExecutor
    ) {
        return new SimilarProductsService(productCatalogPort, catalogVirtualExecutor);
    }
}
