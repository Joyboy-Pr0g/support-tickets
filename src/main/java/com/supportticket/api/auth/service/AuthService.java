package com.supportticket.api.auth.service;

import org.springframework.stereotype.Service;
import com.supportticket.api.user.service.UserService;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;

import org.springframework.transaction.annotation.Transactional;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.LoginRequest;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import com.supportticket.api.auth.dto.response.AuthResponse;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.TokenDenylistService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.common.exception.InvalidTokenException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserService userService;
    private final RefreshTokenService refreshTokenService;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final TokenDenylistService tokenDenylistService;

    public AuthResponse login(LoginRequest request) {
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email().trim().toLowerCase(), request.password()));

        return issueToken((UserPrincipal) auth.getPrincipal());
    }

    public AuthResponse regsiter(CreateUserRequest request) {
        User user = userService.create(request);
        return issueToken(UserPrincipal.from(user));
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
