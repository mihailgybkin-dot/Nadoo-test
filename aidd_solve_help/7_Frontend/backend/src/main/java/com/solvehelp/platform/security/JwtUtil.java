package com.solvehelp.platform.security;

import com.solvehelp.platform.config.JwtProperties;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

@Component
public class JwtUtil {

    public static final String CLAIM_TOKEN_TYPE = "typ";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private final JwtProperties properties;
    private final SecretKey key;

    public JwtUtil(JwtProperties properties) {
        this.properties = properties;
        String secret = properties.getSecret();
        if (secret == null || secret.isBlank()) {
            secret = "defaultSecretKeyForDevelopmentOnlyChangeInProductionMinimum256Bits";
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String generateAccessToken(UUID userId, String phone, String role) {
        return buildToken(userId, phone, role, TYPE_ACCESS, properties.getExpirationMs());
    }

    public String generateRefreshToken(UUID userId, String phone, String role) {
        return buildToken(userId, phone, role, TYPE_REFRESH, properties.getRefreshExpirationMs());
    }

    private String buildToken(UUID userId, String phone, String role, String type, long ttlMs) {
        return Jwts.builder()
                .subject(userId.toString())
                .claim("phone", phone)
                .claim("role", role != null ? role : "USER")
                .claim(CLAIM_TOKEN_TYPE, type)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ttlMs))
                .signWith(key)
                .compact();
    }

    public JwtClaims parseToken(String token) {
        return parseToken(token, null);
    }

    /** @param requiredType если не null — токен должен иметь claim typ = requiredType */
    public JwtClaims parseToken(String token, String requiredType) {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token);
        Claims claims = jws.getPayload();
        String typ = claims.get(CLAIM_TOKEN_TYPE, String.class);
        if (requiredType != null && !requiredType.equals(typ)) {
            throw new JwtException("Invalid token type: expected " + requiredType + ", got " + typ);
        }
        return new JwtClaims(
                UUID.fromString(claims.getSubject()),
                claims.get("phone", String.class),
                claims.get("role", String.class),
                typ
        );
    }

    public record JwtClaims(UUID userId, String phone, String role, String tokenType) {}
}
