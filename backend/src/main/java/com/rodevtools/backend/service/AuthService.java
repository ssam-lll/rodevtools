package com.rodevtools.backend.service;

import com.rodevtools.backend.dto.AuthResponseDto;
import com.rodevtools.backend.dto.ChangePasswordRequestDto;
import com.rodevtools.backend.dto.LoginRequestDto;
import com.rodevtools.backend.dto.RegisterRequestDto;
import com.rodevtools.backend.exception.ResourceNotFoundException;
import com.rodevtools.backend.model.User;
import com.rodevtools.backend.repository.UserRadarRepository;
import com.rodevtools.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final UserRadarRepository userRadarRepository;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;

    public AuthResponseDto register(RegisterRequestDto request) {
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("User already exists");
        }

        String hashedPassword = passwordEncoder.encode(request.getPassword());

        User user = new User();
        user.setEmail(request.getEmail());
        user.setPasswordHash(hashedPassword);
        user.setSalt("BCRYPT");
        user.setRole("USER");

        userRepository.save(user);

        String token = tokenService.generateToken(user.getId(), user.getEmail(), user.getRole(), user.getTokenVersion());
        return new AuthResponseDto(token, user.getEmail(), user.getRole());
    }

    public AuthResponseDto login(LoginRequestDto request) {
        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(() -> new IllegalArgumentException("Invalid credentials"));

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid credentials");
        }

        String token = tokenService.generateToken(user.getId(), user.getEmail(), user.getRole(), user.getTokenVersion());
        return new AuthResponseDto(token, user.getEmail(), user.getRole());
    }

    @Transactional
    public void deleteAccount(UUID userId, String password) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid password");
        }

        userRadarRepository.deleteByUserId(userId);
        userRepository.delete(user);
    }

    @Transactional
    public String changePassword(UUID userId, ChangePasswordRequestDto request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid current password");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);

        return tokenService.generateToken(user.getId(), user.getEmail(), user.getRole(), user.getTokenVersion());
    }
}
