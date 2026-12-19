package com.sse.library.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings shared by the migration modules. Vendor clients will consume these
 * settings when their corresponding integrations are implemented.
 */
@ConfigurationProperties(prefix = "library")
public record LibraryProperties(
        Oss oss,
        Milvus milvus,
        Dashscope dashscope,
        Jwt jwt,
        Email email) {

    public record Oss(
            String bucketName,
            String region,
            String endpoint,
            String accessKeyId,
            String accessKeySecret,
            Duration readUrlExpiration) {
    }

    public record Milvus(
            String address,
            String knowledgeCollection,
            String bookCollection,
            int vectorDimension) {
    }

    public record Dashscope(
            String apiKey,
            String model,
            String endpoint,
            String embeddingModel,
            String embeddingEndpoint) {
    }

    public record Jwt(String secret, Duration expiration, String issuer) {
    }

    public record Email(String fromAddress) {
    }
}
