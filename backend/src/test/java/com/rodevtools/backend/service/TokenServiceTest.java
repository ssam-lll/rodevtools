package com.rodevtools.backend.service;

import com.rodevtools.backend.model.User;
import com.rodevtools.backend.repository.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TokenServiceTest {

    private static final String SECRET_RAW = "0123456789abcdef0123456789abcdef";
    private static final String SECRET_B64 = Base64.getEncoder().encodeToString(SECRET_RAW.getBytes(StandardCharsets.UTF_8));
    private static final long EXPIRATION_MS = 3_600_000L;

    @Mock
    private UserRepository userRepository;

    private TokenService tokenService;

    @BeforeEach
    void setUp() {
        tokenService = new TokenService(userRepository);
        ReflectionTestUtils.setField(tokenService, "hmacSecret", SECRET_B64);
        ReflectionTestUtils.setField(tokenService, "expirationTimeInMs", EXPIRATION_MS);
        tokenService.init();
    }

    @Test
    void generateAndValidateToken_containsExpectedClaims() {
        UUID userId = UUID.randomUUID();
        String token = tokenService.generateToken(userId, "user@example.com", "USER");

        Claims claims = tokenService.validateAndGetClaims(token);
        assertEquals(userId.toString(), claims.getSubject());
        assertEquals("user@example.com", claims.get("email", String.class));
        assertEquals("user@example.com", claims.get("username", String.class));
        assertEquals("USER", claims.get("role", String.class));
        assertEquals(0, tokenService.getTokenVersion(claims));
        assertEquals(0, tokenService.getTokenVersion(token));
        assertNotNull(claims.getId());
        assertNotNull(claims.getIssuedAt());
        assertNotNull(claims.getExpiration());
        assertTrue(claims.getExpiration().after(claims.getIssuedAt()));

        assertEquals(userId, tokenService.getUserId(token));
        assertEquals("user@example.com", tokenService.getUsername(token));
        assertEquals("USER", tokenService.getRole(token));
        assertTrue(tokenService.isTokenValid(token));
    }

    @Test
    void expiredToken_failsValidation() {
        TokenService shortLivedService = new TokenService(userRepository);
        ReflectionTestUtils.setField(shortLivedService, "hmacSecret", SECRET_B64);
        ReflectionTestUtils.setField(shortLivedService, "expirationTimeInMs", -1000L);
        shortLivedService.init();

        String expiredToken = shortLivedService.generateToken(UUID.randomUUID(), "exp@example.com", "USER");

        assertThrows(ExpiredJwtException.class, () -> tokenService.validateAndGetClaims(expiredToken));
        assertFalse(tokenService.isTokenValid(expiredToken));
    }

    @Test
    void tokenSignedWithDifferentKey_failsValidation() {
        SecretKey otherKey = Keys.hmacShaKeyFor("abcdef0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8));
        String forged = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("email", "evil@example.com")
                .claim("role", "ADMIN")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + EXPIRATION_MS))
                .signWith(otherKey)
                .compact();

        assertThrows(JwtException.class, () -> tokenService.validateAndGetClaims(forged));
        assertFalse(tokenService.isTokenValid(forged));
    }

    @Test
    void malformedOrBlankToken_failsValidation() {
        assertFalse(tokenService.isTokenValid("not.a.valid.jwt"));
        assertFalse(tokenService.isTokenValid(""));
        assertFalse(tokenService.isTokenValid(null));
    }

    @Test
    void getUsername_fallsBackToEmailWhenUsernameClaimMissing() {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET_B64));
        String tokenWithoutUsername = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("email", "legacy@example.com")
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + EXPIRATION_MS))
                .signWith(key)
                .compact();

        assertEquals("legacy@example.com", tokenService.getUsername(tokenWithoutUsername));
        assertNull(tokenService.getTokenVersion(tokenWithoutUsername));
    }

    @Test
    void isTokenCurrent_returnsTrueWhenTokenVersionMatchesUser() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setTokenVersion(3);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        String token = tokenService.generateToken(userId, "user@example.com", "USER", 3);
        Claims claims = tokenService.validateAndGetClaims(token);

        assertEquals(3, tokenService.getTokenVersion(claims));
        assertTrue(tokenService.isTokenCurrent(claims));
    }

    @Test
    void isTokenCurrent_returnsFalseWhenTokenVersionIsStale() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setTokenVersion(2);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        String oldToken = tokenService.generateToken(userId, "user@example.com", "USER", 1);
        Claims claims = tokenService.validateAndGetClaims(oldToken);

        assertFalse(tokenService.isTokenCurrent(claims));
    }

    @Test
    void isTokenCurrent_returnsFalseForNullMissingClaimInvalidSubOrDeletedUser() {
        assertFalse(tokenService.isTokenCurrent(null));

        Claims missingVersion = Jwts.claims().subject(UUID.randomUUID().toString()).build();
        assertFalse(tokenService.isTokenCurrent(missingVersion));

        Claims invalidSub = Jwts.claims()
                .subject("not-a-uuid")
                .add(TokenService.TOKEN_VERSION_CLAIM, 0)
                .build();
        assertFalse(tokenService.isTokenCurrent(invalidSub));

        Claims nullSub = Jwts.claims()
                .add(TokenService.TOKEN_VERSION_CLAIM, 0)
                .build();
        assertFalse(tokenService.isTokenCurrent(nullSub));

        UUID deletedUserId = UUID.randomUUID();
        when(userRepository.findById(deletedUserId)).thenReturn(Optional.empty());
        Claims deletedUserClaims = Jwts.claims()
                .subject(deletedUserId.toString())
                .add(TokenService.TOKEN_VERSION_CLAIM, 0)
                .build();
        assertFalse(tokenService.isTokenCurrent(deletedUserClaims));
    }
}
