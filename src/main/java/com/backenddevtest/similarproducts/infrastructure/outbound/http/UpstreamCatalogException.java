package com.backenddevtest.similarproducts.infrastructure.outbound.http;

public class UpstreamCatalogException extends RuntimeException {

    public UpstreamCatalogException(String message) {
        super(message);
    }

    public UpstreamCatalogException(String message, Throwable cause) {
        super(message, cause);
    }
}
