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

    public static final String TYPE_STAFF_ACCESS = "staff_access";
    public static final String TYPE_STAFF_REFRESH = "staff_refresh";
    public static final String CLAIM_STAFF_ID = "staffId";
    public static final String CLAIM_SESSION_ID = "sid";

    private static final String STAFF_TYPE_PREFIX = "staff_";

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

    /**
     * @param requiredType если не null — токен должен иметь claim typ = requiredType.
     *                     Staff-токены здесь не принимаются никогда (только через {@link #parseStaffToken}).
     */
    public JwtClaims parseToken(String token, String requiredType) {
        Claims claims = parseClaims(token);
        String typ = claims.get(CLAIM_TOKEN_TYPE, String.class);
        if (isStaffType(typ)) {
            throw new JwtException("Staff token is not accepted as user token");
        }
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

    // --- Staff (админ-панель) ---

    public String generateStaffAccessToken(UUID staffId, UUID sessionId, String role, long ttlMs) {
        return buildStaffToken(staffId, sessionId, role, TYPE_STAFF_ACCESS, ttlMs);
    }

    public String generateStaffRefreshToken(UUID staffId, UUID sessionId, String role, long ttlMs) {
        return buildStaffToken(staffId, sessionId, role, TYPE_STAFF_REFRESH, ttlMs);
    }

    private String buildStaffToken(UUID staffId, UUID sessionId, String role, String type, long ttlMs) {
        return Jwts.builder()
                .subject(staffId.toString())
                .id(UUID.randomUUID().toString())
                .claim(CLAIM_STAFF_ID, staffId.toString())
                .claim(CLAIM_SESSION_ID, sessionId.toString())
                .claim("role", role)
                .claim(CLAIM_TOKEN_TYPE, type)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ttlMs))
                .signWith(key)
                .compact();
    }

    /** @param requiredType {@link #TYPE_STAFF_ACCESS} или {@link #TYPE_STAFF_REFRESH} */
    public StaffClaims parseStaffToken(String token, String requiredType) {
        Claims claims = parseClaims(token);
        String typ = claims.get(CLAIM_TOKEN_TYPE, String.class);
        if (!isStaffType(typ)) {
            throw new JwtException("Not a staff token");
        }
        if (requiredType != null && !requiredType.equals(typ)) {
            throw new JwtException("Invalid staff token type: expected " + requiredType + ", got " + typ);
        }
        String staffId = claims.get(CLAIM_STAFF_ID, String.class);
        String sessionId = claims.get(CLAIM_SESSION_ID, String.class);
        if (staffId == null || sessionId == null || !staffId.equals(claims.getSubject())) {
            throw new JwtException("Malformed staff token");
        }
        return new StaffClaims(
                UUID.fromString(staffId),
                UUID.fromString(sessionId),
                claims.get("role", String.class),
                typ
        );
    }

    public StaffClaims parseStaffAccessToken(String token) {
        return parseStaffToken(token, TYPE_STAFF_ACCESS);
    }

    public StaffClaims parseStaffRefreshToken(String token) {
        return parseStaffToken(token, TYPE_STAFF_REFRESH);
    }

    public record StaffClaims(UUID staffId, UUID sessionId, String role, String tokenType) {}

    private Claims parseClaims(String token) {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token);
        return jws.getPayload();
    }

    private static boolean isStaffType(String typ) {
        return typ != null && typ.startsWith(STAFF_TYPE_PREFIX);
    }
}
