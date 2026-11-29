package com.supportticket.api.user.controller;

import org.springframework.web.bind.annotation.RestController;

import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.ListUserRequest;
import com.supportticket.api.user.dto.request.UpdateUserRequest;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.service.UserService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    // @PostMapping
    // public ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
    //     UserResponse created = userService.create(request);

    //     return ResponseEntity.created(URI.create("/api/users/" + created.id())).body(created);
    // }

    @GetMapping("/{id}")
    public UserResponse getById(@PathVariable Long id) {
        return userService.getById(id);
    }

    @GetMapping
    public PageResponse<UserResponse> list(@Valid @ModelAttribute ListUserRequest request) {
        return userService.list(request);
    }

    @PutMapping("/{id}")
    public UserResponse update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest request) {
        return userService.update(id, request);
    }

}
