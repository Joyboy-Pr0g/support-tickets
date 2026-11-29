package com.supportticket.api.user.dto.request;

import com.supportticket.api.user.entity.Role;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record ListUserRequest(
        String search,
        Role role,
        Boolean enabled,
        String cursor,

        @Min(10) @Max(100) Integer size) {

}
