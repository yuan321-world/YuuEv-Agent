package com.yuuev.security;

import com.yuuev.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    public static final String CLAIM_TYPE = "type";
    public static final String CLAIM_USERNAME = "username";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private final AppProperties properties;

    public JwtTokenProvider(AppProperties properties) {
        this.properties = properties;
    }

    public String createAccessToken(Long userId, String username) {
        Instant now = Instant.now();
        Instant expiry = now.plus(properties.getJwt().getAccessExpireMinutes(), ChronoUnit.MINUTES);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(CLAIM_TYPE, TYPE_ACCESS)
                .claim(CLAIM_USERNAME, username)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(resolveSigningKey())
                .compact();
    }

    public RefreshTokenBundle createRefreshToken(Long userId, String username) {
        String jti = UUID.randomUUID().toString().replace("-", "");
        Instant now = Instant.now();
        Instant expiry = now.plus(properties.getJwt().getRefreshExpireDays(), ChronoUnit.DAYS);
        String token = Jwts.builder()
                .id(jti)
                .subject(String.valueOf(userId))
                .claim(CLAIM_TYPE, TYPE_REFRESH)
                .claim(CLAIM_USERNAME, username)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(resolveSigningKey())
                .compact();
        return new RefreshTokenBundle(token, jti, properties.getJwt().getRefreshExpireDays());
    }

    public Optional<ParsedToken> parseToken(String token, String expectedType) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(resolveSigningKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String type = claims.get(CLAIM_TYPE, String.class);
            if (!expectedType.equals(type)) {
                return Optional.empty();
            }
            Long userId = Long.parseLong(claims.getSubject());
            String username = claims.get(CLAIM_USERNAME, String.class);
            String jti = claims.getId();
            return Optional.of(new ParsedToken(userId, username, jti, type));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public long getAccessExpireSeconds() {
        return properties.getJwt().getAccessExpireMinutes() * 60L;
    }

    public long getRefreshExpireSeconds() {
        return properties.getJwt().getRefreshExpireDays() * 86400L;
    }

    private SecretKey resolveSigningKey() {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 bytes long");
        }
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public record RefreshTokenBundle(String token, String jti, long expireDays) {
    }

    public record ParsedToken(Long userId, String username, String jti, String type) {
    }
}
