package com.supportticket.api.auth.dto.response;

public record AuthResponse(
                String token,
                String refreshToken,
                String tokenType,
                Long expiresIn) {

}
