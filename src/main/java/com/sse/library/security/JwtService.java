package com.sse.library.security;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sse.library.common.ApiException;
import com.sse.library.common.ResourceId;
import com.sse.library.config.LibraryProperties;
import com.sse.library.user.User;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
public class JwtService {

    private final LibraryProperties.Jwt settings;
    private final ObjectMapper json;

    public JwtService(LibraryProperties properties, ObjectMapper json) {
        this.settings = properties.jwt();
        this.json = json;
    }

    public String issue(User user) {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
                .claim("user_id", user.id())
                .claim("username", user.username())
                .claim("role", user.role())
                .issuer(settings.issuer())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(now.plus(settings.expiration())))
                .build();

        try {
            SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            token.sign(new MACSigner(signingKey()));
            return token.serialize();
        } catch (JOSEException | IllegalArgumentException exception) {
            throw new ApiException(500, "Token生成失败");
        }
    }

    public BigInteger verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(signingKey()))) {
                throw new IllegalArgumentException("Invalid JWT signature");
            }

            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Instant now = Instant.now();
            Date expires = claims.getExpirationTime();
            Date validFrom = claims.getNotBeforeTime();
            if (!settings.issuer().equals(claims.getIssuer())
                    || expires == null || !now.isBefore(expires.toInstant())
                    || validFrom == null || now.isBefore(validFrom.toInstant())
                    || claims.getIssueTime() == null
                    || now.isBefore(claims.getIssueTime().toInstant())) {
                throw new IllegalArgumentException("Invalid JWT claims");
            }
            // Read the signed payload as an exact JSON integer to retain unsigned 64-bit IDs.
            JsonNode id = json.readTree(jwt.getPayload().toString()).get("user_id");
            if (id == null || !id.isIntegralNumber()) {
                throw new IllegalArgumentException("Invalid JWT user ID");
            }
            BigInteger userId = ResourceId.parse(id.bigIntegerValue().toString());
            if (userId.signum() == 0) {
                throw new IllegalArgumentException("Invalid JWT user ID");
            }
            return userId;
        } catch (Exception exception) {
            throw new ApiException(401, "Token解析失败");
        }
    }

    private byte[] signingKey() {
        byte[] key = settings.secret().getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalArgumentException("JWT signing key must contain at least 32 bytes");
        }
        return key;
    }
}
