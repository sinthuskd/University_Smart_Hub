package com.smartcampus.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.smartcampus.dto.AuthDTOs;
import com.smartcampus.exception.BadRequestException;
import com.smartcampus.exception.ResourceNotFoundException;
import com.smartcampus.model.User;
import com.smartcampus.repository.UserRepository;
import com.smartcampus.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    @Value("${google.client.id}")
    private String googleClientId;

    public AuthDTOs.AuthResponse register(AuthDTOs.RegisterRequest req) {
        if (userRepository.existsByEmail(req.getEmail())) {
            throw new BadRequestException("Email already registered");
        }

        // Allow USER or TECHNICIAN self-registration; ADMIN must be set manually
        User.Role role = User.Role.USER;
        if ("TECHNICIAN".equalsIgnoreCase(req.getRole())) {
            role = User.Role.TECHNICIAN;
        }

        // Handle profile picture (base64 stored directly; in production use file storage)
        String picture = null;
        if (req.getPictureBase64() != null && !req.getPictureBase64().isBlank()) {
            picture = req.getPictureBase64();
        }

        User user = User.builder()
                .name(req.getName())
                .email(req.getEmail())
                .password(passwordEncoder.encode(req.getPassword()))
                .role(role)
                .provider("LOCAL")
                .picture(picture)
                .phone(req.getPhone())
                .department(req.getDepartment())
                .build();
        user = userRepository.save(user);
        String token = jwtUtil.generateToken(user.getEmail(), user.getRole().name());
        return new AuthDTOs.AuthResponse(token, toDTO(user));
    }

    public AuthDTOs.AuthResponse login(AuthDTOs.LoginRequest req) {
        User user = userRepository.findByEmail(req.getEmail())
                .orElseThrow(() -> new BadRequestException("Invalid credentials"));
        if (!passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            throw new BadRequestException("Invalid credentials");
        }
        String token = jwtUtil.generateToken(user.getEmail(), user.getRole().name());
        return new AuthDTOs.AuthResponse(token, toDTO(user));
    }

    public AuthDTOs.AuthResponse loginWithGoogle(String idTokenString) {
        try {
            GoogleIdTokenVerifier verifier = new GoogleIdTokenVerifier.Builder(
                    new NetHttpTransport(), new GsonFactory())
                    .setAudience(Collections.singletonList(googleClientId))
                    .build();

            GoogleIdToken idToken = verifier.verify(idTokenString);
            if (idToken == null) throw new BadRequestException("Invalid Google token");

            GoogleIdToken.Payload payload = idToken.getPayload();
            String email = payload.getEmail();
            String name = (String) payload.get("name");
            String picture = (String) payload.get("picture");

            User user = userRepository.findByEmail(email).orElseGet(() ->
                    userRepository.save(User.builder()
                            .email(email).name(name).picture(picture)
                            .role(User.Role.USER).provider("GOOGLE")
                            .password(passwordEncoder.encode(java.util.UUID.randomUUID().toString()))
                            .build())
            );

            String token = jwtUtil.generateToken(user.getEmail(), user.getRole().name());
            return new AuthDTOs.AuthResponse(token, toDTO(user));
        } catch (Exception e) {
            throw new BadRequestException("Google login failed: " + e.getMessage());
        }
    }

    public AuthDTOs.UserDTO getProfile(String email) {
        return toDTO(userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found")));
    }

    public AuthDTOs.UserDTO updateProfile(String email, AuthDTOs.UpdateProfileRequest req) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // Update name
        if (req.getName() != null && !req.getName().isBlank()) {
            user.setName(req.getName());
        }

        // Update phone & department
        if (req.getPhone() != null) user.setPhone(req.getPhone());
        if (req.getDepartment() != null) user.setDepartment(req.getDepartment());

        // Update profile picture
        if (req.getPictureBase64() != null && !req.getPictureBase64().isBlank()) {
            user.setPicture(req.getPictureBase64());
        }

        // Password change - requires currentPassword
        if (req.getNewPassword() != null && !req.getNewPassword().isBlank()) {
            if (req.getCurrentPassword() == null || req.getCurrentPassword().isBlank()) {
                throw new BadRequestException("Current password is required to set a new password");
            }
            // GOOGLE users may not have a real password
            if ("GOOGLE".equals(user.getProvider())) {
                throw new BadRequestException("Google-linked accounts cannot change password here");
            }
            if (!passwordEncoder.matches(req.getCurrentPassword(), user.getPassword())) {
                throw new BadRequestException("Current password is incorrect");
            }
            user.setPassword(passwordEncoder.encode(req.getNewPassword()));
        }

        user = userRepository.save(user);
        return toDTO(user);
    }

    private AuthDTOs.UserDTO toDTO(User user) {
        AuthDTOs.UserDTO dto = new AuthDTOs.UserDTO();
        dto.setId(user.getId());
        dto.setName(user.getName());
        dto.setEmail(user.getEmail());
        dto.setRole(user.getRole().name());
        dto.setPicture(user.getPicture());
        dto.setProvider(user.getProvider());
        dto.setPhone(user.getPhone());
        dto.setDepartment(user.getDepartment());
        return dto;
    }
}
