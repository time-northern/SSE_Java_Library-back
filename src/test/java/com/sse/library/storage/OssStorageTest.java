package com.sse.library.storage;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;

import com.sse.library.common.ApiException;
import com.sse.library.config.LibraryProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OssStorageTest {
    @Test
    void signsPrivateObjectUrlsWithV4WithoutNetworkAccess() {
        var storage = new OssStorage(new LibraryProperties(
                new LibraryProperties.Oss("fixture-library", "cn-hangzhou", "", "fixture-id", "fixture-secret", Duration.ofHours(1)),
                null, null, null, null));
        try {
            var url = URI.create(storage.readUrl("avatars/中文 avatar.png"));
            assertThat(url.getScheme()).isEqualTo("https");
            assertThat(url.getHost()).isEqualTo("fixture-library.oss-cn-hangzhou.aliyuncs.com");
            assertThat(url.getPath()).isEqualTo("/avatars/中文 avatar.png");
            assertThat(url.getQuery()).contains("x-oss-signature-version=OSS4-HMAC-SHA256", "x-oss-signature=");
            String expires = Arrays.stream(url.getQuery().split("&"))
                    .filter(parameter -> parameter.startsWith("x-oss-expires="))
                    .findFirst().orElseThrow().substring("x-oss-expires=".length());
            assertThat(Long.parseLong(expires)).isBetween(3590L, 3600L);
            var download = URI.create(storage.downloadUrl("files/course/sample.pdf"));
            assertThat(download.getPath()).isEqualTo("/files/course/sample.pdf");
            assertThat(download.getQuery()).contains("response-content-disposition=attachment", "x-oss-signature=");
            assertThat(storage.downloadUrl("https://external.example.test/files/sample.pdf")).isNull();
            assertThat(URI.create(storage.readUrl(url.toString())).getPath()).isEqualTo(url.getPath());
            assertThat(storage.readUrl("https://storage.example.test/existing.png"))
                    .isEqualTo("https://storage.example.test/existing.png");
            assertThat(storage.readUrl(null)).isEmpty();
            assertThatThrownBy(() -> storage.downloadDocument("https://external.example.test/files/sample.pdf", Path.of("unused.pdf")))
                    .isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> storage.downloadDocument("avatars/avatar.png", Path.of("unused.pdf")))
                    .isInstanceOf(ApiException.class);
        } finally {
            storage.close();
        }
    }

    @Test
    void retainsObjectKeysUntilStorageIsConfigured() {
        var storage = new OssStorage(new LibraryProperties(
                new LibraryProperties.Oss("", "", "", "", "", Duration.ofHours(1)), null, null, null, null));
        assertThat(storage.readUrl("files/course/sample.pdf")).isEqualTo("files/course/sample.pdf");
        assertThat(storage.downloadUrl("files/course/sample.pdf")).isNull();
        assertThat(storage.readUrl("https://storage.example.test/existing.png"))
                .isEqualTo("https://storage.example.test/existing.png");
    }
}
