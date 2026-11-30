package com.supportticket.api.auth.service;

import org.springframework.stereotype.Service;
import com.supportticket.api.user.service.UserService;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;

import org.springframework.transaction.annotation.Transactional;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.supportticket.api.auth.dto.request.LoginRequest;
import com.supportticket.api.auth.dto.request.RegisterRequest;
import com.supportticket.api.auth.dto.response.AuthResponse;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.TokenDenylistService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.common.exception.InvalidTokenException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserService userService;
    private final RefreshTokenService refreshTokenService;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;
    private final TokenDenylistService tokenDenylistService;

    public AuthResponse login(LoginRequest request) {
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email().trim().toLowerCase(), request.password()));

        return issueToken((UserPrincipal) auth.getPrincipal());
    }

    public AuthResponse regsiter(RegisterRequest request) {
        String email = request.email().trim().toLowerCase();

        if (userRepo.existsByEmailIgnoreCase(email)) {
            throw new DuplicateResourceException("This email alreayd exists!");
        }

        User user = new User(
                request.fullName(),
                email,
                passwordEncoder.encode(request.password()),
                Role.CUSTOMER);

        User created = userRepo.save(user);
        return issueToken(UserPrincipal.from(created));
    }

    @Transactional(noRollbackFor = InvalidTokenException.class)
    public AuthResponse refresh(String refreshToken) {
        User user = refreshTokenService.consume(refreshToken);
        return issueToken(UserPrincipal.from(user));
    }

    @Transactional
    public void logout(String refreshToken, String authHeader) {
        refreshTokenService.revoke(refreshToken);

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return;
        }

        try {
            Claims claims = jwtService.parse(authHeader.substring(7));
            tokenDenylistService.deny(claims.getId(), claims.getExpiration());
        } catch (JwtException | IllegalArgumentException e) {
            return;
        }
    }

    public UserResponse me(Long id) {
        return userService.getById(id);
    }

    private AuthResponse issueToken(UserPrincipal user) {
        String token = jwtService.generateAccessToken(user);
        String refreshToken = refreshTokenService.create(user.getId());

        return new AuthResponse(token, refreshToken, "Bearer", jwtService.accessTokenSeconds());
    }

}
