package com.supportticket.api.user.mapper;

import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.dto.response.UserSummary;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {
    public UserResponse toResponse(User user) {
        return new UserResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getRole(),
                user.isEnabled(),
                user.getCreatedAt(),
                user.getUpdatedAt());
    }

    public UserSummary toSummary(User user) {
        if (user == null) {
            return null;
        }
        return new UserSummary(user.getId(), user.getFullName(), user.getEmail());
    }
}
