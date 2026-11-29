package com.supportticket.api.user.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
                @NotBlank @Size(max = 100) String fullName,
                @NotBlank @Size(max = 255) @Email String email,
                @NotBlank @Size(min = 8, max = 72) @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%*?&])[A-Za-z\\d@$!%*?&]+$", message = "Password must containt at least one uppercase, one lowercase,one digit, and one special character") String password) {

}
