package com.supportticket.api.user.dto.request;

import com.supportticket.api.common.validation.RoleNotIn;
import com.supportticket.api.user.entity.Role;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ChangeUserRoleRequest(
        @NotNull @RoleNotIn(Role.ADMIN) Role role) {

}
