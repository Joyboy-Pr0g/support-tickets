package com.supportticket.api.user.controller;

import org.springframework.web.bind.annotation.RestController;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.ListUserRequest;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<UserResponse> create(@Valid @RequestBody
    CreateUserRequest request) {
    User user = userService.create(request);
    UserResponse created = new UserResponse(
    user.getId(),
    user.getFullName(),
    user.getEmail(),
    user.getRole(),
    user.isEnabled(),
    user.getCreatedAt(),
    user.getUpdatedAt());

    return ResponseEntity.created(URI.create("/api/users/" +
    created.id())).body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public UserResponse getById(@PathVariable Long id) {
        return userService.getById(id);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<UserResponse> list(@Valid @ModelAttribute ListUserRequest request) {
        return userService.list(request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UserPrincipal me ,@PathVariable Long id) {
        userService.delete(id, me);
        return ResponseEntity.noContent().build();
    }

}
