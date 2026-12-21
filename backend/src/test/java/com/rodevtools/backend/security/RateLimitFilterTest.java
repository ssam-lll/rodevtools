package com.rodevtools.backend.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RateLimitFilterTest {

    private RateLimitFilter rateLimitFilter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        rateLimitFilter = new RateLimitFilter();
        filterChain = mock(FilterChain.class);
    }

    @Test
    void loginEndpoint_allowsFiveRequestsThenReturns429() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest request = request("POST", "/auth/login", "10.0.0.1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }

        MockHttpServletRequest blockedRequest = request("POST", "/auth/login", "10.0.0.1");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(blockedRequest, blockedResponse, filterChain);

        assertEquals(429, blockedResponse.getStatus());
        assertEquals("60", blockedResponse.getHeader("Retry-After"));
        assertTrue(blockedResponse.getContentAsString().contains("Too Many Requests"));
        verify(filterChain, times(5)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void registerEndpoint_allowsThreeRequestsThenReturns429() throws Exception {
        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = request("POST", "/auth/register", "10.0.0.2");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }

        MockHttpServletRequest blockedRequest = request("POST", "/auth/register", "10.0.0.2");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(blockedRequest, blockedResponse, filterChain);

        assertEquals(429, blockedResponse.getStatus());
        verify(filterChain, times(3)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void xForwardedFor_usesFirstIpAndIsolatesBucketsPerClient() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest request = request("POST", "/auth/login", "127.0.0.1");
            request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }

        MockHttpServletRequest blockedFirstClient = request("POST", "/auth/login", "127.0.0.1");
        blockedFirstClient.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.99");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(blockedFirstClient, blockedResponse, filterChain);
        assertEquals(429, blockedResponse.getStatus());

        MockHttpServletRequest secondClient = request("POST", "/auth/login", "127.0.0.1");
        secondClient.addHeader("X-Forwarded-For", "203.0.113.20, 10.0.0.1");
        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(secondClient, secondResponse, filterChain);
        assertEquals(200, secondResponse.getStatus());
    }

    @Test
    void generalApiEndpoint_allowsSixtyRequestsThenReturns429() throws Exception {
        for (int i = 0; i < 60; i++) {
            MockHttpServletRequest request = request("GET", "/api/universes", "10.0.0.3");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }

        MockHttpServletRequest blockedRequest = request("GET", "/api/universes", "10.0.0.3");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(blockedRequest, blockedResponse, filterChain);
        assertEquals(429, blockedResponse.getStatus());
    }

    @Test
    void thumbnailsEndpoint_allowsFiveHundredRequestsThenReturns429() throws Exception {
        for (int i = 0; i < 500; i++) {
            MockHttpServletRequest request = request("GET", "/api/thumbnails", "10.0.0.4");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }

        MockHttpServletRequest blockedRequest = request("GET", "/api/thumbnails", "10.0.0.4");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        rateLimitFilter.doFilterInternal(blockedRequest, blockedResponse, filterChain);
        assertEquals(429, blockedResponse.getStatus());
    }

    @Test
    void nonLimitedEndpoint_bypassesRateLimiting() throws Exception {
        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest request = request("GET", "/actuator/health", "10.0.0.5");
            MockHttpServletResponse response = new MockHttpServletResponse();
            rateLimitFilter.doFilterInternal(request, response, filterChain);
            assertEquals(200, response.getStatus());
        }
        verify(filterChain, times(20)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private MockHttpServletRequest request(String method, String servletPath, String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, servletPath);
        request.setServletPath(servletPath);
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
