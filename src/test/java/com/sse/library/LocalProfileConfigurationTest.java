package com.sse.library;

import com.sse.library.config.LibraryProperties;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:mysql://127.0.0.1:1/fixture",
                "spring.datasource.username=fixture",
                "spring.datasource.password=fixture",
                "spring.data.redis.host=127.0.0.1",
                "spring.data.redis.port=1",
                "spring.mail.host=127.0.0.1",
                "spring.mail.port=1",
                "library.oss.bucket-name=fixture-bucket",
                "library.milvus.address=127.0.0.1:1",
                "library.dashscope.api-key=fixture-key"
        })
@ActiveProfiles("local")
class LocalProfileConfigurationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private HikariDataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LettuceConnectionFactory redis;

    @Autowired
    private JavaMailSenderImpl mail;

    @Autowired
    private LibraryProperties properties;

    @Test
    void bindsServiceConfigurationAndStartsWithoutWritingToExternalServices() {
        var response = http.getForEntity("/actuator/health/liveness", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
        assertThat(dataSource.getJdbcUrl()).isEqualTo("jdbc:mysql://127.0.0.1:1/fixture");
        assertThat(jdbcTemplate.getDataSource()).isSameAs(dataSource);
        assertThat(redis.getHostName()).isEqualTo("127.0.0.1");
        assertThat(redis.getPort()).isEqualTo(1);
        assertThat(mail.getPort()).isEqualTo(1);
        assertThat(properties.oss().bucketName()).isEqualTo("fixture-bucket");
        assertThat(properties.milvus().address()).isEqualTo("127.0.0.1:1");
        assertThat(properties.dashscope().apiKey()).isEqualTo("fixture-key");
    }
}
