package com.backenddevtest.similarproducts.domain.model;

import com.backenddevtest.similarproducts.domain.exception.ProductNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductDetailTest {

    @Test
    void createsValidProductDetailAndTrimsTextFields() {
        ProductDetail detail = new ProductDetail(" 1 ", " Shirt ", new BigDecimal("9.99"), true);

        assertThat(detail.id()).isEqualTo("1");
        assertThat(detail.name()).isEqualTo("Shirt");
        assertThat(detail.price()).isEqualByComparingTo("9.99");
        assertThat(detail.availability()).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsNullOrBlankId(String invalidId) {
        assertThatThrownBy(() -> new ProductDetail(invalidId, "Shirt", BigDecimal.TEN, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\n"})
    void rejectsNullOrBlankName(String invalidName) {
        assertThatThrownBy(() -> new ProductDetail("1", invalidName, BigDecimal.TEN, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name");
    }

    @Test
    void rejectsNullPrice() {
        assertThatThrownBy(() -> new ProductDetail("1", "Shirt", null, false))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("price");
    }

    @Test
    void exposesProductIdInProductNotFoundException() {
        ProductNotFoundException exception = new ProductNotFoundException("42");

        assertThat(exception.getProductId()).isEqualTo("42");
        assertThat(exception.getMessage()).contains("42");
    }
}
