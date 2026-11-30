package com.supportticket.api.user.dto.request;

import com.supportticket.api.common.validation.RoleNotIn;
import com.supportticket.api.user.entity.Role;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Size(max = 255) @Email String email,
        @NotNull @RoleNotIn(Role.ADMIN) Role role) {
}
