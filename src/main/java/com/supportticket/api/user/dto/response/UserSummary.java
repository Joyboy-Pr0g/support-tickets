package com.supportticket.api.user.dto.response;

public record UserSummary(
        Long id,
        String fullName,
        String email) {
}