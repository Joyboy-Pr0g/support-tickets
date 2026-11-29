package com.supportticket.api.user.dto.response;

import com.supportticket.api.user.entity.Role;

import java.time.Instant;

public record UserResponse(
                Long id,
                String fullName,
                String email,
                Role role,
                boolean enabled,
                Instant createdAt,
                Instant updatedAt) {
}
