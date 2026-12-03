package com.leavemgt.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Function;

@Slf4j
@Service
public class JwtService {

    @Value("${jwt.secret:}")
    private String secret;

    @Value("${jwt.access-token-expiration-ms:28800000}")
    private long accessTokenExpirationMs;

    private final Environment environment;
    private SecretKey signingKey;

    public JwtService(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validateJwtConfiguration() {
        boolean isProductionOrCloud = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> p.equalsIgnoreCase("prod") || p.equalsIgnoreCase("production"))
                || environment.getProperty("RAILWAY_ENVIRONMENT") != null
                || environment.getProperty("RAILWAY_PROJECT_ID") != null
                || environment.getProperty("RENDER") != null;

        String trimmed = secret != null ? secret.trim() : "";

        if (trimmed.isEmpty()) {
            if (isProductionOrCloud) {
                throw new IllegalStateException(
                        "FATAL SECURITY RISK: JWT_SECRET environment variable is not set in a production/cloud environment. " +
                        "Configure a persistent, high-entropy JWT_SECRET (minimum 32 characters / 256 bits)."
                );
            }
            byte[] ephemeralKey = new byte[32];
            new SecureRandom().nextBytes(ephemeralKey);
            this.signingKey = Keys.hmacShaKeyFor(ephemeralKey);
            log.warn("SECURITY WARNING: JWT_SECRET is not configured. Generated an ephemeral 256-bit key for local development; " +
                    "active sessions will reset on restart. Set JWT_SECRET in your environment for persistent sessions.");
            return;
        }

        if (trimmed.length() < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 256 bits (32 characters) long.");
        }

        this.signingKey = Keys.hmacShaKeyFor(trimmed.getBytes(StandardCharsets.UTF_8));
    }

    private SecretKey getSigningKey() {
        if (signingKey == null) {
            validateJwtConfiguration();
        }
        return signingKey;
    }

    public String generateAccessToken(UUID userId, String email, String fullName, Collection<String> roles, Collection<String> permissions) {
        return generateAccessToken(userId, email, fullName, roles, permissions, 0);
    }

    public String generateAccessToken(UUID userId, String email, String fullName, Collection<String> roles, Collection<String> permissions, int tokenVersion) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("email", email);
        claims.put("fullName", fullName);
        claims.put("roles", new ArrayList<>(roles));
        claims.put("permissions", new ArrayList<>(permissions));
        claims.put("tokenVersion", tokenVersion);

        return Jwts.builder()
                .claims(claims)
                .subject(userId.toString())
                .issuedAt(new Date(System.currentTimeMillis()))
                .expiration(new Date(System.currentTimeMillis() + accessTokenExpirationMs))
                .signWith(getSigningKey())
                .compact();
    }

    public Integer extractTokenVersion(String token) {
        return extractClaim(token, claims -> claims.get("tokenVersion", Integer.class));
    }

    public UUID extractUserId(String token) {
        return UUID.fromString(extractClaim(token, Claims::getSubject));
    }

    public String extractEmail(String token) {
        return extractClaim(token, claims -> claims.get("email", String.class));
    }

    @SuppressWarnings("unchecked")
    public List<String> extractRoles(String token) {
        return extractClaim(token, claims -> claims.get("roles", List.class));
    }

    @SuppressWarnings("unchecked")
    public List<String> extractPermissions(String token) {
        return extractClaim(token, claims -> claims.get("permissions", List.class));
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public boolean isTokenValid(String token) {
        try {
            return !isTokenExpired(token);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
