package com.supportticket.api.user.controller;

import org.springframework.web.bind.annotation.RestController;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.user.dto.request.ChangeUserRoleRequest;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.ListUserRequest;
import com.supportticket.api.user.dto.request.UpdateUserRequest;
import com.supportticket.api.user.dto.response.CreatedUser;
import com.supportticket.api.user.dto.response.UserResponse;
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
import org.springframework.web.bind.annotation.GetMapping;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<CreatedUser> create(
            @AuthenticationPrincipal UserPrincipal me, @Valid @RequestBody CreateUserRequest request) {
        CreatedUser createdUser = userService.create(request, me);

        return ResponseEntity.created(URI.create("/api/users/" +
                createdUser.user().id())).body(createdUser);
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

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal UserPrincipal me) {
        return userService.getById(me.getId());
    }

    @PutMapping("/me")
    public UserResponse update(@AuthenticationPrincipal UserPrincipal me,
            @Valid @RequestBody UpdateUserRequest request) {
        return userService.update(me.getId(), request);
    }

    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    @PatchMapping("/{id}/role")
    public UserResponse changeUserRole(
            @AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id,
            @Valid @RequestBody ChangeUserRoleRequest request) {
        return userService.changeUserRole(me, request, id);
    }

    @PatchMapping("/{id}/disable")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<Void> disable(@PathVariable Long id) {
        userService.disable(id);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/enable")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<Void> enable(@PathVariable Long id) {
        userService.enable(id);
        return ResponseEntity.noContent().build();
    }

}
