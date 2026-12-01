package com.supportticket.api.auth.dto.request;

import com.supportticket.api.common.validation.MaxUtf8Bytes;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
                @NotBlank @Size(max = 100) String fullName,
                @NotBlank @Size(max = 255) @Email String email,
                @NotBlank @Size(min = 8, message = "Password must be at least 8 characters") @MaxUtf8Bytes(value = 72, message = "Password is too long") String password) {
}
