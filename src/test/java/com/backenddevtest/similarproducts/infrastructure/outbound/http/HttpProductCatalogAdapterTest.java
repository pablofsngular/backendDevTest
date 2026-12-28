package com.backenddevtest.similarproducts.infrastructure.outbound.http;

import com.backenddevtest.similarproducts.domain.exception.ProductNotFoundException;
import com.backenddevtest.similarproducts.domain.model.ProductDetail;
import com.backenddevtest.similarproducts.infrastructure.config.UpstreamHttpClientConfig;
import com.backenddevtest.similarproducts.infrastructure.config.UpstreamProperties;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@WireMockTest
class HttpProductCatalogAdapterTest {

    private CloseableHttpClient httpClient;
    private HttpProductCatalogAdapter adapter;

    @BeforeEach
    void setUp(WireMockRuntimeInfo wmRuntimeInfo) {
        UpstreamProperties properties = new UpstreamProperties(
                wmRuntimeInfo.getHttpBaseUrl(),
                Duration.ofMillis(300),
                Duration.ofMillis(180),
                50
        );
        httpClient = UpstreamHttpClientConfig.createHttpClient(properties);
        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .build();
        adapter = new HttpProductCatalogAdapter(restClient);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (httpClient != null) {
            httpClient.close();
        }
    }

    @Test
    void findSimilarProductIdsParsesNumericJsonArrayFromSimulado() {
        stubFor(get(urlEqualTo("/product/1/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[2,3,4]")));

        List<String> ids = adapter.findSimilarProductIds("1");

        assertThat(ids).containsExactly("2", "3", "4");
    }

    @Test
    void findSimilarProductIdsSanitizesMixedStringsNullsAndBlanks() {
        stubFor(get(urlEqualTo("/product/2/similarids"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[\" 10 \", null, \"   \", 20]")));

        List<String> ids = adapter.findSimilarProductIds("2");

        assertThat(ids).containsExactly("10", "20");
    }

    @Test
    void findSimilarProductIdsThrowsProductNotFoundExceptionOn404() {
        stubFor(get(urlEqualTo("/product/999/similarids"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Product not found\"}")));

        assertThatThrownBy(() -> adapter.findSimilarProductIds("999"))
                .isInstanceOf(ProductNotFoundException.class)
                .extracting("productId")
                .isEqualTo("999");
    }

    @Test
    void findSimilarProductIdsThrowsUpstreamCatalogExceptionOn500() {
        stubFor(get(urlEqualTo("/product/5/similarids"))
                .willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> adapter.findSimilarProductIds("5"))
                .isInstanceOf(UpstreamCatalogException.class)
                .hasMessageContaining("500");
    }

    @Test
    void findProductDetailMapsValidPayloadAndIgnoresUnknownFields() {
        stubFor(get(urlEqualTo("/product/1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"1\",\"name\":\"Shirt\",\"price\":9.99,\"availability\":true,\"extra\":\"ignored\"}")));

        Optional<ProductDetail> result = adapter.findProductDetail("1");

        assertThat(result).isPresent();
        assertThat(result.get().id()).isEqualTo("1");
        assertThat(result.get().name()).isEqualTo("Shirt");
        assertThat(result.get().price()).isEqualByComparingTo(new BigDecimal("9.99"));
        assertThat(result.get().availability()).isTrue();
    }

    @Test
    void findProductDetailReturnsEmptyOptionalOn404() {
        stubFor(get(urlEqualTo("/product/5"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Product not found\"}")));

        Optional<ProductDetail> result = adapter.findProductDetail("5");

        assertThat(result).isEmpty();
    }

    @Test
    void findProductDetailThrowsUpstreamCatalogExceptionOn500() {
        stubFor(get(urlEqualTo("/product/6"))
                .willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> adapter.findProductDetail("6"))
                .isInstanceOf(UpstreamCatalogException.class)
                .hasMessageContaining("500");
    }

    @Test
    void findProductDetailRejectsIncompleteOrMalformedPayload() {
        stubFor(get(urlEqualTo("/product/bad-missing-field"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"1\",\"name\":\"Shirt\",\"price\":9.99}")));

        stubFor(get(urlEqualTo("/product/bad-json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{broken-json")));

        assertThatThrownBy(() -> adapter.findProductDetail("bad-missing-field"))
                .isInstanceOf(UpstreamCatalogException.class)
                .hasMessageContaining("Incomplete");

        assertThatThrownBy(() -> adapter.findProductDetail("bad-json"))
                .isInstanceOf(UpstreamCatalogException.class);
    }

    @Test
    void findProductDetailFailsFastWhenUpstreamExceedsReadTimeout() {
        stubFor(get(urlEqualTo("/product/10000"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(700)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"10000\",\"name\":\"Leather jacket\",\"price\":89.99,\"availability\":true}")));

        long startNanos = System.nanoTime();

        assertThatThrownBy(() -> adapter.findProductDetail("10000"))
                .isInstanceOf(UpstreamCatalogException.class);

        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
        assertThat(elapsed).isLessThan(Duration.ofMillis(600));
    }
}
