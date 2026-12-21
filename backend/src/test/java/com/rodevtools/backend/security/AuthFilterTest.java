package com.rodevtools.backend.security;

import com.rodevtools.backend.service.TokenService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthFilterTest {

    private static final String API_KEY = "test-secret-api-key-123";

    @Mock
    private TokenService tokenService;

    @Mock
    private FilterChain filterChain;

    private AuthFilter authFilter;

    @BeforeEach
    void setUp() {
        authFilter = new AuthFilter(tokenService, API_KEY);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldNotFilter_publicEndpointsReturnTrue() {
        assertTrue(authFilter.shouldNotFilter(request("POST", "/auth/login")));
        assertTrue(authFilter.shouldNotFilter(request("POST", "/auth/register")));
        assertTrue(authFilter.shouldNotFilter(request("GET", "/api/thumbnails")));
        assertTrue(authFilter.shouldNotFilter(request("GET", "/api/thumbnails/123")));
        assertTrue(authFilter.shouldNotFilter(request("GET", "/api/universes")));
        assertTrue(authFilter.shouldNotFilter(request("GET", "/api/universes/123")));
        assertTrue(authFilter.shouldNotFilter(request("GET", "/actuator/health")));
        assertTrue(authFilter.shouldNotFilter(request("HEAD", "/actuator/info")));
    }

    @Test
    void shouldNotFilter_protectedEndpointsReturnFalse() {
        assertFalse(authFilter.shouldNotFilter(request("GET", "/api/radar")));
        assertFalse(authFilter.shouldNotFilter(request("POST", "/api/radar")));
        assertFalse(authFilter.shouldNotFilter(request("POST", "/api/universes/123/sync")));
        assertFalse(authFilter.shouldNotFilter(request("DELETE", "/auth/account")));
        assertFalse(authFilter.shouldNotFilter(request("PATCH", "/auth/password")));
        assertFalse(authFilter.shouldNotFilter(request("POST", "/actuator/health")));
    }

    @Test
    void doFilter_validBearerTokenSetsSecurityContextAndAttributes() throws Exception {
        UUID userId = UUID.randomUUID();
        Claims claims = Jwts.claims()
                .subject(userId.toString())
                .add("username", "dev@example.com")
                .add("email", "dev@example.com")
                .add("role", "USER")
                .build();
        when(tokenService.validateAndGetClaims("valid-jwt")).thenReturn(claims);
        when(tokenService.isTokenCurrent(claims)).thenReturn(true);

        MockHttpServletRequest request = request("GET", "/api/radar");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer valid-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals(userId.toString(), request.getAttribute("userId"));
        assertEquals("dev@example.com", request.getAttribute("username"));
        assertEquals("USER", request.getAttribute("role"));
        assertEquals(claims, request.getAttribute("currentUser"));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals(userId.toString(), auth.getPrincipal());
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_USER")));
    }

    @Test
    void doFilter_validBearerTokenFallsBackToEmailAndDefaultRole() throws Exception {
        UUID userId = UUID.randomUUID();
        Claims claims = Jwts.claims()
                .subject(userId.toString())
                .add("email", "fallback@example.com")
                .build();
        when(tokenService.validateAndGetClaims("fallback-jwt")).thenReturn(claims);
        when(tokenService.isTokenCurrent(claims)).thenReturn(true);

        MockHttpServletRequest request = request("GET", "/api/radar");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer fallback-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals("fallback@example.com", request.getAttribute("username"));
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_USER")));
    }

    @Test
    void doFilter_invalidBearerTokenReturns401() throws Exception {
        when(tokenService.validateAndGetClaims("bad-jwt")).thenThrow(new io.jsonwebtoken.JwtException("Invalid"));

        MockHttpServletRequest request = request("GET", "/api/radar");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer bad-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("Unauthorized"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void doFilter_revokedBearerTokenReturns401() throws Exception {
        Claims claims = Jwts.claims()
                .subject(UUID.randomUUID().toString())
                .add("tokenVersion", 0)
                .build();
        when(tokenService.validateAndGetClaims("revoked-jwt")).thenReturn(claims);
        when(tokenService.isTokenCurrent(claims)).thenReturn(false);

        MockHttpServletRequest request = request("GET", "/api/radar");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer revoked-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("revocado"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void doFilter_validApiKeyAuthenticatesAsService() throws Exception {
        MockHttpServletRequest request = request("POST", "/api/universes/123/sync");
        request.addHeader("X-API-Key", API_KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals("SERVICE", auth.getPrincipal());
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_SERVICE")));
    }

    @Test
    void doFilter_lowercaseApiKeyHeaderAlsoAccepted() throws Exception {
        MockHttpServletRequest request = request("POST", "/api/universes/123/sync");
        request.addHeader("x-api-key", API_KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals("SERVICE", SecurityContextHolder.getContext().getAuthentication().getPrincipal());
    }

    @Test
    void doFilter_invalidApiKeyReturns401() throws Exception {
        MockHttpServletRequest request = request("POST", "/api/universes/123/sync");
        request.addHeader("X-API-Key", "wrong-key");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        assertEquals(401, response.getStatus());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void doFilter_blankConfiguredApiKeyRejectsAnyProvidedKey() throws Exception {
        AuthFilter filterWithoutKey = new AuthFilter(tokenService, "   ");
        MockHttpServletRequest request = request("POST", "/api/universes/123/sync");
        request.addHeader("X-API-Key", "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filterWithoutKey.doFilterInternal(request, response, filterChain);

        assertEquals(401, response.getStatus());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void doFilter_missingCredentialsReturns401() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/radar");
        MockHttpServletResponse response = new MockHttpServletResponse();

        authFilter.doFilterInternal(request, response, filterChain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("Unauthorized"));
        verify(filterChain, never()).doFilter(request, response);
    }

    private MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        return request;
    }
}
