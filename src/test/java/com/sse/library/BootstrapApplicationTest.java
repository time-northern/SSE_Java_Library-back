package com.sse.library;

import javax.sql.DataSource;

import com.sse.library.config.LibraryProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("bootstrap")
class BootstrapApplicationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private LibraryProperties properties;

    @Test
    void startsHttpServerAndExposesHealthWithoutExternalServices() {
        var response = http.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBeansOfType(RedisConnectionFactory.class)).isEmpty();
        assertThat(context.getBeansOfType(JavaMailSender.class)).isEmpty();
        assertThat(properties.milvus().vectorDimension()).isEqualTo(1152);
        assertThat(properties.jwt().expiration().toHours()).isEqualTo(24);
    }
}
