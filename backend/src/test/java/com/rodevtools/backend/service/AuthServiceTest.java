package com.rodevtools.backend.service;

import com.rodevtools.backend.dto.AuthResponseDto;
import com.rodevtools.backend.dto.ChangePasswordRequestDto;
import com.rodevtools.backend.dto.LoginRequestDto;
import com.rodevtools.backend.dto.RegisterRequestDto;
import com.rodevtools.backend.exception.ResourceNotFoundException;
import com.rodevtools.backend.model.User;
import com.rodevtools.backend.repository.UserRadarRepository;
import com.rodevtools.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserRadarRepository userRadarRepository;

    @Mock
    private TokenService tokenService;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private AuthService authService;

    @Test
    void register_createsUserWithHashedPasswordAndReturnsToken() {
        RegisterRequestDto request = new RegisterRequestDto();
        request.setEmail("new@example.com");
        request.setPassword("StrongPass123!");

        when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
        when(passwordEncoder.encode("StrongPass123!")).thenReturn("hashed-pw");
        when(tokenService.generateToken(any(), org.mockito.ArgumentMatchers.eq("new@example.com"),
                org.mockito.ArgumentMatchers.eq("USER"), org.mockito.ArgumentMatchers.eq(0)))
                .thenReturn("jwt-token");

        AuthResponseDto response = authService.register(request);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertEquals("new@example.com", saved.getEmail());
        assertEquals("hashed-pw", saved.getPasswordHash());
        assertEquals("BCRYPT", saved.getSalt());
        assertEquals("USER", saved.getRole());

        assertEquals("jwt-token", response.getToken());
        assertEquals("new@example.com", response.getEmail());
        assertEquals("USER", response.getRole());
    }

    @Test
    void register_duplicateEmailThrowsIllegalArgumentException() {
        RegisterRequestDto request = new RegisterRequestDto();
        request.setEmail("dup@example.com");
        request.setPassword("StrongPass123!");

        when(userRepository.existsByEmail("dup@example.com")).thenReturn(true);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> authService.register(request));
        assertEquals("User already exists", ex.getMessage());
        verify(userRepository, never()).save(any());
    }

    @Test
    void login_validCredentialsReturnsToken() {
        UUID userId = UUID.randomUUID();
        User user = user(userId, "dev@example.com", "hashed", "USER");
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("dev@example.com");
        request.setPassword("CorrectPass!");

        when(userRepository.findByEmail("dev@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass!", "hashed")).thenReturn(true);
        when(tokenService.generateToken(userId, "dev@example.com", "USER", 0)).thenReturn("login-jwt");

        AuthResponseDto response = authService.login(request);

        assertEquals("login-jwt", response.getToken());
        assertEquals("dev@example.com", response.getEmail());
        assertEquals("USER", response.getRole());
    }

    @Test
    void login_unknownEmailThrowsInvalidCredentials() {
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("missing@example.com");
        request.setPassword("whatever");

        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> authService.login(request));
        assertEquals("Invalid credentials", ex.getMessage());
    }

    @Test
    void login_wrongPasswordThrowsInvalidCredentials() {
        User user = user(UUID.randomUUID(), "dev@example.com", "hashed", "USER");
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("dev@example.com");
        request.setPassword("WrongPass!");

        when(userRepository.findByEmail("dev@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass!", "hashed")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> authService.login(request));
        assertEquals("Invalid credentials", ex.getMessage());
        verify(tokenService, never()).generateToken(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void deleteAccount_validPasswordDeletesRadarAndUser() {
        UUID userId = UUID.randomUUID();
        User user = user(userId, "dev@example.com", "hashed", "USER");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("CorrectPass!", "hashed")).thenReturn(true);

        authService.deleteAccount(userId, "CorrectPass!");

        verify(userRadarRepository).deleteByUserId(userId);
        verify(userRepository).delete(user);
    }

    @Test
    void deleteAccount_wrongPasswordThrowsAndDoesNotDelete() {
        UUID userId = UUID.randomUUID();
        User user = user(userId, "dev@example.com", "hashed", "USER");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass!", "hashed")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> authService.deleteAccount(userId, "WrongPass!"));
        assertEquals("Invalid password", ex.getMessage());
        verify(userRadarRepository, never()).deleteByUserId(any());
        verify(userRepository, never()).delete(any());
    }

    @Test
    void deleteAccount_userNotFoundThrowsResourceNotFound() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> authService.deleteAccount(userId, "pass"));
    }

    @Test
    void changePassword_validCurrentPasswordUpdatesHashIncrementsTokenVersionAndReturnsNewToken() {
        UUID userId = UUID.randomUUID();
        User user = user(userId, "dev@example.com", "old-hash", "USER");
        user.setTokenVersion(2);
        ChangePasswordRequestDto request = new ChangePasswordRequestDto("OldPass123!", "NewPass456!");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("OldPass123!", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass456!")).thenReturn("new-hash");
        when(tokenService.generateToken(userId, "dev@example.com", "USER", 3)).thenReturn("new-version-jwt");

        String newToken = authService.changePassword(userId, request);

        assertEquals("new-hash", user.getPasswordHash());
        assertEquals(3, user.getTokenVersion());
        assertEquals("new-version-jwt", newToken);
        verify(userRepository).save(user);
        verify(tokenService).generateToken(userId, "dev@example.com", "USER", 3);
    }

    @Test
    void changePassword_wrongCurrentPasswordThrowsAndDoesNotSaveOrIncrementVersion() {
        UUID userId = UUID.randomUUID();
        User user = user(userId, "dev@example.com", "old-hash", "USER");
        user.setTokenVersion(2);
        ChangePasswordRequestDto request = new ChangePasswordRequestDto("WrongOld!", "NewPass456!");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongOld!", "old-hash")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> authService.changePassword(userId, request));
        assertEquals("Invalid current password", ex.getMessage());
        assertEquals("old-hash", user.getPasswordHash());
        assertEquals(2, user.getTokenVersion());
        verify(userRepository, never()).save(any());
        verify(tokenService, never()).generateToken(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void changePassword_userNotFoundThrowsResourceNotFound() {
        UUID userId = UUID.randomUUID();
        ChangePasswordRequestDto request = new ChangePasswordRequestDto("OldPass123!", "NewPass456!");
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> authService.changePassword(userId, request));
    }

    private User user(UUID id, String email, String hash, String role) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setPasswordHash(hash);
        u.setSalt("BCRYPT");
        u.setRole(role);
        return u;
    }
}
