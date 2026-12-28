package com.backenddevtest.similarproducts.infrastructure.inbound.rest;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SimilarProductsApiIntegrationTest {

    private static final ParameterizedTypeReference<List<ProductDetailResponse>> PRODUCT_LIST_TYPE =
            new ParameterizedTypeReference<>() {};

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("app.upstream.base-url", wireMock::baseUrl);
        registry.add("app.upstream.connect-timeout", () -> "300ms");
        registry.add("app.upstream.read-timeout", () -> "250ms");
        registry.add("app.cache.enabled", () -> "true");
        registry.add("app.cache.ttl", () -> "30s");
        registry.add("app.cache.failure-cooldown", () -> "5s");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @BeforeEach
    void resetWireMock() {
        wireMock.resetAll();
        stubProduct("1", "Shirt", "9.99", true, 0);
        stubProduct("2", "Dress", "19.99", true, 0);
        stubProduct("3", "Blazer", "29.99", false, 60);
        stubProduct("4", "Boots", "39.99", true, 0);
    }

    @Test
    void returnsOrderedSimilarProductsAndServesSubsequentRequestFromCache() {
        wireMock.stubFor(get(urlEqualTo("/product/1/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[2,3,4]")));

        ResponseEntity<List<ProductDetailResponse>> first = restTemplate.exchange(
                "/product/1/similar",
                HttpMethod.GET,
                null,
                PRODUCT_LIST_TYPE
        );

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getContentType()).isNotNull();
        assertThat(first.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
        assertThat(first.getBody()).containsExactly(
                new ProductDetailResponse("2", "Dress", new BigDecimal("19.99"), true),
                new ProductDetailResponse("3", "Blazer", new BigDecimal("29.99"), false),
                new ProductDetailResponse("4", "Boots", new BigDecimal("39.99"), true)
        );

        ResponseEntity<List<ProductDetailResponse>> second = restTemplate.exchange(
                "/product/1/similar",
                HttpMethod.GET,
                null,
                PRODUCT_LIST_TYPE
        );

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).hasSize(3);
        wireMock.verify(1, getRequestedFor(urlEqualTo("/product/1/similarids")));
    }

    @Test
    void returns404WhenRootProductDoesNotExist() {
        wireMock.stubFor(get(urlEqualTo("/product/999/similarids"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Product not found\"}")));

        ResponseEntity<ErrorResponse> response = restTemplate.getForEntity(
                "/product/999/similar",
                ErrorResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Product Not found");
    }

    @Test
    void degradesGracefullyWhenSimilarProductReturns404() {
        wireMock.stubFor(get(urlEqualTo("/product/4/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[1,2,5]")));
        wireMock.stubFor(get(urlEqualTo("/product/5"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Product not found\"}")));

        ResponseEntity<List<ProductDetailResponse>> response = restTemplate.exchange(
                "/product/4/similar",
                HttpMethod.GET,
                null,
                PRODUCT_LIST_TYPE
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .extracting(ProductDetailResponse::id)
                .containsExactly("1", "2");
    }

    @Test
    void degradesGracefullyWhenSimilarProductReturns500() {
        wireMock.stubFor(get(urlEqualTo("/product/5/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[1,2,6]")));
        wireMock.stubFor(get(urlEqualTo("/product/6"))
                .willReturn(aResponse().withStatus(500)));

        ResponseEntity<List<ProductDetailResponse>> response = restTemplate.exchange(
                "/product/5/similar",
                HttpMethod.GET,
                null,
                PRODUCT_LIST_TYPE
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .extracting(ProductDetailResponse::id)
                .containsExactly("1", "2");
    }

    @Test
    void omitsVerySlowSimilarProductExceedingReadTimeout() {
        wireMock.stubFor(get(urlEqualTo("/product/3/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[100,10000]")));
        stubProduct("100", "Trousers", "49.99", false, 40);
        stubProduct("10000", "Leather jacket", "89.99", true, 800);

        ResponseEntity<List<ProductDetailResponse>> response = restTemplate.exchange(
                "/product/3/similar",
                HttpMethod.GET,
                null,
                PRODUCT_LIST_TYPE
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(
                new ProductDetailResponse("100", "Trousers", new BigDecimal("49.99"), false)
        );
    }

    @Test
    void returns400WhenProductIdIsBlank() {
        ResponseEntity<ErrorResponse> response = restTemplate.getForEntity(
                URI.create(restTemplate.getRootUri() + "/product/%20%20/similar"),
                ErrorResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void returns502WhenRootSimilarIdsEndpointFailsWith500() {
        wireMock.stubFor(get(urlEqualTo("/product/888/similarids"))
                .willReturn(aResponse().withStatus(500)));

        ResponseEntity<ErrorResponse> response = restTemplate.getForEntity(
                "/product/888/similar",
                ErrorResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    private static void stubProduct(
            String id,
            String name,
            String price,
            boolean availability,
            int delayMillis
    ) {
        wireMock.stubFor(get(urlEqualTo("/product/" + id))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(delayMillis)
                        .withHeader("Content-Type", "application/json")
                        .withBody(String.format(
                                "{\"id\":\"%s\",\"name\":\"%s\",\"price\":%s,\"availability\":%s}",
                                id, name, price, availability
                        ))));
    }
}
