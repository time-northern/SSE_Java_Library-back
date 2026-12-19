package com.sse.library.security;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sse.library.common.ApiException;
import com.sse.library.config.LibraryProperties;
import com.sse.library.user.User;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String KEY = "fixture-signing-key-for-test-only-32-bytes";
    private final JwtService service = new JwtService(
            new LibraryProperties(null, null, null,
                    new LibraryProperties.Jwt(KEY, Duration.ofHours(24), "sse-library"), null), new ObjectMapper());

    @Test
    void preservesUnsigned64BitUserIdsAndOriginalClaims() throws Exception {
        BigInteger maxId = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
        var user = new User(maxId, "fixture", "", "fixture@example.test", "user", "", "active",
                LocalDateTime.now());
        String token = service.issue(user);
        assertThat(service.verify(token)).isEqualTo(maxId);
        var parsed = SignedJWT.parse(token);
        assertThat(parsed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
        assertThat(parsed.getJWTClaimsSet().getStringClaim("username")).isEqualTo("fixture");
        assertThat(parsed.getJWTClaimsSet().getStringClaim("role")).isEqualTo("user");
        assertThat(parsed.getJWTClaimsSet().getIssuer()).isEqualTo("sse-library");
    }

    @Test
    void rejectsExpiredWrongIssuerAndWrongSignature() throws Exception {
        Instant now = Instant.now();
        String expired = token(now.minusSeconds(60), now.minusSeconds(1), "sse-library", KEY);
        String wrongIssuer = token(now.minusSeconds(1), now.plusSeconds(60), "other-issuer", KEY);
        String wrongSignature = token(now.minusSeconds(1), now.plusSeconds(60), "sse-library",
                "different-fixture-signing-key-test-only-32-bytes");

        for (String invalid : new String[]{expired, wrongIssuer, wrongSignature}) {
            assertThatThrownBy(() -> service.verify(invalid))
                    .isInstanceOf(ApiException.class)
                    .hasMessage("Token解析失败");
        }
    }

    private String token(Instant issued, Instant expires, String issuer, String key) throws Exception {
        var claims = new JWTClaimsSet.Builder().claim("user_id", 1)
                .issuer(issuer).issueTime(Date.from(issued)).notBeforeTime(Date.from(issued))
                .expirationTime(Date.from(expires)).build();
        var signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        signed.sign(new MACSigner(key.getBytes(StandardCharsets.UTF_8)));
        return signed.serialize();
    }
}
