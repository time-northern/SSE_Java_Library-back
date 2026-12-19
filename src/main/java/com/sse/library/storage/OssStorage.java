package com.sse.library.storage;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import com.aliyun.oss.ClientBuilderConfiguration;
import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.common.auth.DefaultCredentialProvider;
import com.aliyun.oss.common.comm.SignVersion;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.ResponseHeaderOverrides;
import com.sse.library.common.ApiException;
import com.sse.library.config.LibraryProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
@Profile("!bootstrap")
public class OssStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(OssStorage.class);

    private final LibraryProperties.Oss settings;
    private OSS client;

    public OssStorage(LibraryProperties properties) {
        this.settings = properties.oss();
    }

    public String uploadAvatar(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(500, "用户没有上传头像");
        }

        return upload(file, "avatars/", "头像");
    }

    public String uploadDocument(MultipartFile file, String category) {
        return upload(file, "files/" + category + "/", "文档");
    }

    public String uploadCover(MultipartFile file, String category) {
        return upload(file, "covers/" + category + "/", "文档封面");
    }

    private String upload(MultipartFile file, String directory, String label) {
        String key = directory + UUID.randomUUID() + extension(file.getOriginalFilename());
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(file.getSize());
        if (file.getContentType() != null) {
            metadata.setContentType(file.getContentType());
        }

        try (var content = file.getInputStream()) {
            client().putObject(bucket(), key, content, metadata);
            return key;
        } catch (IOException exception) {
            throw new ApiException(500, "打开" + label + "文件失败");
        } catch (RuntimeException exception) {
            throw new ApiException(500, label + "上传失败");
        }
    }

    public String readUrl(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        if (!configured()) {
            return key;
        }
        String objectKey = objectKey(key);
        if (objectKey == null || !(objectKey.startsWith("avatars/")
                || objectKey.startsWith("covers/") || objectKey.startsWith("files/"))) {
            return key;
        }
        return signReadUrl(objectKey, false);
    }

    /** The download disposition must be included in the OSS signature. */
    public String downloadUrl(String key) {
        if (!configured()) {
            return null;
        }
        String objectKey = objectKey(key);
        return objectKey == null || !objectKey.startsWith("files/") ? null : signReadUrl(objectKey, true);
    }

    private String signReadUrl(String key, boolean attachment) {
        try {
            var request = new GeneratePresignedUrlRequest(bucket(), key, HttpMethod.GET);
            request.setExpiration(Date.from(Instant.now().plus(settings.readUrlExpiration())));
            if (attachment) {
                var headers = new ResponseHeaderOverrides();
                headers.setContentDisposition("attachment");
                request.setResponseHeaders(headers);
            }
            return client().generatePresignedUrl(request).toExternalForm();
        } catch (RuntimeException exception) {
            throw new ApiException(500, "生成文件访问地址失败");
        }
    }

    public void deleteAvatarQuietly(String key) {
        deleteQuietly(key, "avatars/");
    }

    public void deleteDocumentQuietly(String key) {
        deleteQuietly(key, "files/");
    }

    public void deleteCoverQuietly(String key) {
        deleteQuietly(key, "covers/");
    }

    /** Download only objects from the configured bucket; never request arbitrary video URLs. */
    public void downloadDocument(String key, Path target) throws IOException {
        try {
            String objectKey = objectKey(key);
            if (objectKey == null || !objectKey.startsWith("files/")) {
                throw new ApiException(400, "仅支持本系统 OSS 存储的 PDF");
            }
            try (var content = client().getObject(bucket(), objectKey).getObjectContent()) {
                try (var output = Files.newOutputStream(target)) {
                    byte[] buffer = new byte[8192];
                    long size = 0;
                    int read;
                    while ((read = content.read(buffer)) != -1) {
                        size += read;
                        if (size > 160L * 1024 * 1024) {
                            throw new IOException("PDF size exceeds document limit");
                        }
                        output.write(buffer, 0, read);
                    }
                }
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IOException("OSS download failed");
        }
    }

    private void deleteQuietly(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return;
        }
        try {
            client().deleteObject(bucket(), key);
        } catch (RuntimeException exception) {
            LOGGER.warn("OSS object cleanup failed");
        }
    }

    private synchronized OSS client() {
        if (client == null) {
            if (!configured()) {
                throw new IllegalStateException("OSS connection is not configured");
            }
            Duration expiration = settings.readUrlExpiration();
            if (expiration == null || expiration.isNegative() || expiration.isZero()
                    || expiration.compareTo(Duration.ofDays(7)) > 0) {
                throw new IllegalStateException("OSS read URL expiration must be positive and at most seven days");
            }
            var config = new ClientBuilderConfiguration();
            config.setSignatureVersion(SignVersion.V4);
            client = OSSClientBuilder.create()
                    .endpoint(endpoint().toString())
                    .credentialsProvider(new DefaultCredentialProvider(settings.accessKeyId(), settings.accessKeySecret()))
                    .clientConfiguration(config)
                    .region(settings.region())
                    .build();
        }
        return client;
    }

    private boolean configured() {
        return !settings.bucketName().isBlank() && !settings.region().isBlank()
                && !settings.accessKeyId().isBlank() && !settings.accessKeySecret().isBlank();
    }

    private URI endpoint() {
        String value = settings.endpoint().isBlank()
                ? "https://oss-" + settings.region() + ".aliyuncs.com" : settings.endpoint();
        URI uri = URI.create(value.contains("://") ? value : "https://" + value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getPort() != -1 || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw new IllegalStateException("Invalid OSS HTTPS endpoint");
        }
        return uri;
    }

    private String bucket() {
        return settings.bucketName();
    }

    private String objectKey(String value) {
        if (value == null || !(value.startsWith("http://") || value.startsWith("https://"))) {
            return value;
        }
        if (!configured()) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        String host = bucket() + "." + endpoint().getHost();
        String path = uri.getPath();
        if (!host.equalsIgnoreCase(uri.getHost()) || uri.getUserInfo() != null
                || uri.getPort() != -1 || path == null || !path.startsWith("/")) {
            return null;
        }
        return path.substring(1);
    }

    private static String extension(String name) {
        if (name != null && name.lastIndexOf('.') >= 0) {
            String extension = name.substring(name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            if (extension.matches("\\.[a-z0-9]{1,10}")) {
                return extension;
            }
        }
        return "";
    }

    @PreDestroy
    public synchronized void close() {
        if (client != null) {
            client.shutdown();
        }
    }
}
