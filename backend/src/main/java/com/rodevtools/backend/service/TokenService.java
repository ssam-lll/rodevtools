package com.rodevtools.backend.service;

import com.rodevtools.backend.repository.UserRepository;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TokenService {

    public static final String TOKEN_VERSION_CLAIM = "tokenVersion";

    private final UserRepository userRepository;

    @Value("${jwt.secret}")
    private String hmacSecret;

    @Value("${jwt.expirationtime}")
    private Long expirationTimeInMs;

    private SecretKey signingKey;

    @PostConstruct
    public void init() {
        byte[] decodedKey = Base64.getDecoder().decode(hmacSecret);
        this.signingKey = Keys.hmacShaKeyFor(decodedKey);
    }

    public String generateToken(UUID userId, String email, String role) {
        return generateToken(userId, email, role, 0);
    }

    public String generateToken(UUID userId, String email, String role, int tokenVersion) {
        Date now = new Date();
        Date expiration = new Date(now.getTime() + expirationTimeInMs);

        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId.toString())
                .claims(Map.of(
                        "email", email,
                        "username", email,
                        "role", role,
                        TOKEN_VERSION_CLAIM, tokenVersion
                ))
                .issuedAt(now)
                .expiration(expiration)
                .signWith(signingKey)
                .compact();
    }

    public Claims validateAndGetClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public UUID getUserId(String token) {
        return UUID.fromString(validateAndGetClaims(token).getSubject());
    }

    public String getUsername(String token) {
        String username = validateAndGetClaims(token).get("username", String.class);
        if (username == null) {
            username = validateAndGetClaims(token).get("email", String.class);
        }
        return username;
    }

    public String getRole(String token) {
        return validateAndGetClaims(token).get("role", String.class);
    }

    public Integer getTokenVersion(Claims claims) {
        return claims.get(TOKEN_VERSION_CLAIM, Integer.class);
    }

    public Integer getTokenVersion(String token) {
        return getTokenVersion(validateAndGetClaims(token));
    }

    public boolean isTokenCurrent(Claims claims) {
        if (claims == null) {
            return false;
        }
        Integer tokenVersion = getTokenVersion(claims);
        String subject = claims.getSubject();
        if (tokenVersion == null || subject == null) {
            return false;
        }
        final UUID userId;
        try {
            userId = UUID.fromString(subject);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return userRepository.findById(userId)
                .map(user -> user.getTokenVersion() == tokenVersion)
                .orElse(false);
    }

    public boolean isTokenValid(String token) {
        try {
            validateAndGetClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }
}
