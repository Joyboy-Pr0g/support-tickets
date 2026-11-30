package com.supportticket.api.user.service;

import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.common.utils.PasswordGenerator;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.auth.dto.request.RegisterRequest;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.ListUserRequest;
import com.supportticket.api.user.dto.request.UpdateUserRequest;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.mapper.UserMapper;
import com.supportticket.api.user.repository.UserRepository;
import com.supportticket.api.user.specification.UserSpecification;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;

    @Transactional
    public User create(CreateUserRequest request) {
        String email = request.email().trim().toLowerCase();

        if (userRepo.existsByEmailIgnoreCase(email)) {
            throw new DuplicateResourceException("This email alreayd exists!");
        }

        String password = PasswordGenerator.generate();

        User user = new User(
                request.fullName(),
                email,
                passwordEncoder.encode(password),
                request.role());

        return userRepo.save(user);
    }

    public UserResponse getById(Long id) {
        return userMapper.toResponse(findOrThrow(id));
    }

    public PageResponse<UserResponse> list(
            ListUserRequest request) {

        int size = request.size() != null ? request.size() : 20;

        CursorUtils.CursorDate cursorDate = CursorUtils.decode(request.cursor());

        Long cursorId = cursorDate != null ? cursorDate.id() : null;
        var cursorCreatedAt = cursorDate != null ? cursorDate.createdAt() : null;

        var specification = UserSpecification.filter(request.search(), request.role(), request.enabled(), cursorId,
                cursorCreatedAt);

        var pagable = PageRequest.of(
                0,
                size + 1,
                Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")));

        var users = userRepo.findAll(specification, pagable).getContent();

        boolean hasNext = users.size() > size;

        if (hasNext)
            users = users.subList(0, size);

        String nextCursor = null;

        if (hasNext && !users.isEmpty()) {
            User lastUser = users.get(users.size() - 1);
            nextCursor = CursorUtils.encode(lastUser.getCreatedAt(), lastUser.getId());
        }

        List<UserResponse> content = users.stream().map(userMapper::toResponse).toList();

        return new PageResponse<>(content, nextCursor, hasNext);
    }

    @Transactional
    public UserResponse update(Long id, UpdateUserRequest request) {
        User user = findOrThrow(id);
        user.setFullName(request.fullName());

        return userMapper.toResponse(user);
    }

    @Transactional
    public void delete(Long id, UserPrincipal me) {
        if (me.getId() == id) {
            throw new BusinessRuleException("ADMIN and SUB_ADMIN can not delete their own account");
        }
        User user = findOrThrow(id);
        if (user.getRole() == Role.ADMIN) {
            throw new BusinessRuleException("Can not delete another admin");
        }
        if (me.getRole() == Role.SUB_AADMIN && user.getRole() == Role.SUB_AADMIN) {
            throw new BusinessRuleException("SUB_ADMIN Can not delete another SUB_ADMIN");
        }
        userRepo.deleteById(user.getId());

    }

    private User findOrThrow(Long id) {
        return userRepo.findById(id).orElseThrow(() -> new ResourceNotFoundException("User not found!"));
    }
}
