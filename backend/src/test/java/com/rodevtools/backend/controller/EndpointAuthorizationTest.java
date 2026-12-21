package com.rodevtools.backend.controller;

import com.rodevtools.backend.config.SecurityConfig;
import com.rodevtools.backend.dto.AuthResponseDto;
import com.rodevtools.backend.dto.GameResponseDto;
import com.rodevtools.backend.dto.XRayDetailsDto;
import com.rodevtools.backend.exception.GlobalExceptionHandler;
import com.rodevtools.backend.exception.ResourceNotFoundException;
import com.rodevtools.backend.security.RateLimitFilter;
import com.rodevtools.backend.service.AuthService;
import com.rodevtools.backend.service.GameAnalyticsService;
import com.rodevtools.backend.service.GameService;
import com.rodevtools.backend.service.TokenService;
import com.rodevtools.backend.service.UserRadarService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        AuthController.class,
        UserRadarController.class,
        GameController.class,
        ThumbnailController.class
})
@Import({SecurityConfig.class, RateLimitFilter.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "app.api-key=integration-test-api-key"
})
class EndpointAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private UserRadarService userRadarService;

    @MockitoBean
    private GameService gameService;

    @MockitoBean
    private GameAnalyticsService gameAnalyticsService;

    @MockitoBean
    private RestClient restClient;

    @Test
    void publicEndpoints_accessibleWithoutAuth() throws Exception {
        when(authService.login(any())).thenReturn(new AuthResponseDto("tok", "a@b.com", "USER"));
        when(authService.register(any())).thenReturn(new AuthResponseDto("tok", "a@b.com", "USER"));
        when(gameService.findAllPaginated(any(), any(), any())).thenReturn(Page.empty());

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/universes"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/thumbnails").param("universeIds", "invalid-ids"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void protectedEndpoints_return401WithoutAuth() throws Exception {
        mockMvc.perform(get("/api/radar")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/radar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"universeId\":123}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/radar/123")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/radar")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/radar/export/csv")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/universes/123/sync")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"old\",\"newPassword\":\"NewPass123!\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/auth/account")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"pass\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpoint_returns401WithInvalidBearerToken() throws Exception {
        when(tokenService.validateAndGetClaims("invalid")).thenThrow(new JwtException("bad token"));

        mockMvc.perform(get("/api/radar")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void radarEndpoint_usesAuthenticatedUserIdFromJwtNotRequestParams() throws Exception {
        UUID realUserId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        mockValidToken("valid-user-jwt", realUserId, "owner@example.com", "USER");
        when(userRadarService.getRadarGames(realUserId)).thenReturn(List.of(mock(GameResponseDto.class)));

        mockMvc.perform(get("/api/radar")
                        .param("userId", otherUserId.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-user-jwt"))
                .andExpect(status().isOk());

        verify(userRadarService).getRadarGames(realUserId);
    }

    @Test
    void deleteRadarItemNotOwnedByUser_returns404() throws Exception {
        UUID userId = UUID.randomUUID();
        mockValidToken("valid-user-jwt", userId, "owner@example.com", "USER");
        doThrow(new ResourceNotFoundException("Game not found in user radar"))
                .when(userRadarService).removeFromRadar(userId, 999L);

        mockMvc.perform(delete("/api/radar/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-user-jwt"))
                .andExpect(status().isNotFound());
    }

    @Test
    void syncUniverse_allowedWithValidApiKey() throws Exception {
        when(gameService.syncGameOnDemand(123L)).thenReturn(mock(XRayDetailsDto.class));

        mockMvc.perform(post("/api/universes/123/sync")
                        .header("X-API-Key", "integration-test-api-key"))
                .andExpect(status().isOk());

        verify(gameService).syncGameOnDemand(123L);
    }

    @Test
    void duplicateRegistration_returns400() throws Exception {
        when(authService.register(any())).thenThrow(new IllegalArgumentException("User already exists"));

        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"dup@example.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void protectedEndpoint_returns401WithRevokedBearerToken() throws Exception {
        Claims claims = Jwts.claims()
                .subject(UUID.randomUUID().toString())
                .add("tokenVersion", 0)
                .build();
        when(tokenService.validateAndGetClaims("revoked-jwt")).thenReturn(claims);
        when(tokenService.isTokenCurrent(claims)).thenReturn(false);

        mockMvc.perform(get("/api/radar")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer revoked-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Token inválido o revocado"));
    }

    @Test
    void changePassword_successReturnsNewToken() throws Exception {
        UUID userId = UUID.randomUUID();
        mockValidToken("valid-user-jwt", userId, "owner@example.com", "USER");
        when(authService.changePassword(eq(userId), any())).thenReturn("rotated-jwt");

        mockMvc.perform(patch("/auth/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"OldPass123!\",\"newPassword\":\"NewPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Password updated successfully"))
                .andExpect(jsonPath("$.token").value("rotated-jwt"));
    }

    @Test
    void changePassword_wrongCurrentPasswordReturns400() throws Exception {
        UUID userId = UUID.randomUUID();
        mockValidToken("valid-user-jwt", userId, "owner@example.com", "USER");
        when(authService.changePassword(eq(userId), any()))
                .thenThrow(new IllegalArgumentException("Invalid current password"));

        mockMvc.perform(patch("/auth/password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong\",\"newPassword\":\"NewPass123!\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deleteAccount_wrongPasswordReturns400() throws Exception {
        UUID userId = UUID.randomUUID();
        mockValidToken("valid-user-jwt", userId, "owner@example.com", "USER");
        doThrow(new IllegalArgumentException("Invalid password"))
                .when(authService).deleteAccount(userId, "wrong");

        mockMvc.perform(delete("/auth/account")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"wrong\"}"))
                .andExpect(status().isBadRequest());
    }

    private void mockValidToken(String token, UUID userId, String email, String role) {
        Claims claims = Jwts.claims()
                .subject(userId.toString())
                .add("email", email)
                .add("username", email)
                .add("role", role)
                .build();
        when(tokenService.validateAndGetClaims(token)).thenReturn(claims);
        when(tokenService.isTokenCurrent(claims)).thenReturn(true);
    }
}
