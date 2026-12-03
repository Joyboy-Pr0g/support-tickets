package com.supportticket.api.user.service;

import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.common.utils.PasswordGenerator;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.user.dto.request.ChangeUserRoleRequest;
import com.supportticket.api.user.dto.request.CreateUserRequest;
import com.supportticket.api.user.dto.request.ListUserRequest;
import com.supportticket.api.user.dto.request.UpdateUserRequest;
import com.supportticket.api.user.dto.response.CreatedUser;
import com.supportticket.api.user.dto.response.UserResponse;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.mapper.UserMapper;
import com.supportticket.api.user.repository.UserRepository;
import com.supportticket.api.user.specification.UserSpecification;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;

    @Transactional
    public CreatedUser create(CreateUserRequest request, UserPrincipal me) {
        if (me.getRole() == Role.SUB_ADMIN && request.role() == Role.SUB_ADMIN) {
            throw new BusinessRuleException("You cannot assign this role");
        }
        String email = normalizeAndCheckEmail(request.email());

        String password = PasswordGenerator.generate();

        User created = new User(
                request.fullName(),
                email,
                passwordEncoder.encode(password),
                request.role());

        UserResponse user = userMapper.toResponse(userRepo.save(created));

        return new CreatedUser(user, password);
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

        var users = userRepo.findBy(specification, q -> q.sortBy(Sort.by(
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id"))).limit(size + 1).all());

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
        userRepo.flush();
        return userMapper.toResponse(user);
    }

    @Transactional
    public UserResponse changeUserRole(UserPrincipal me, ChangeUserRoleRequest request, Long id) {
        if (Objects.equals(me.getId(), id)) {
            throw new BusinessRuleException("You cannot change your own role");
        }

        User user = findOrThrow(id);
        if (user.getRole() == Role.ADMIN) {
            throw new BusinessRuleException("You cannot change role of an ADMIN");
        }
        if (me.getRole() == Role.SUB_ADMIN &&
                (user.getRole() == Role.SUB_ADMIN || request.role() == Role.SUB_ADMIN)) {
            throw new BusinessRuleException("SUB_ADMIN cannot manage the SUB_ADMIN role");
        }

        user.setRole(request.role());
        userRepo.flush();
        return userMapper.toResponse(user);
    }

    @Transactional
    public UserResponse disable(UserPrincipal me, long id) {
        User user = findOrThrow(id);
        if (!canChangeUserStatus(me, user)) {
            throw new BusinessRuleException("SUB_ADMIN can not toggle their or other sub_admins account");
        }
        if (!user.isEnabled()) {
            throw new BusinessRuleException("User is already disabled");
        }
        user.setEnabled(false);

        userRepo.flush();

        return userMapper.toResponse(user);
    }

    @Transactional
    public UserResponse enable(UserPrincipal me, long id) {
        User user = findOrThrow(id);
        if (!canChangeUserStatus(me, user)) {
            throw new BusinessRuleException("SUB_ADMIN can not toggle their or other sub_admins account");
        }
        if (user.isEnabled()) {
            throw new BusinessRuleException("User is already enabled");
        }
        user.setEnabled(true);

        userRepo.flush();

        return userMapper.toResponse(user);
    }

    private boolean canChangeUserStatus(UserPrincipal me, User user) {
        if (Objects.equals(user.getId(), me.getId())) {
            return false;
        }
        if (me.getRole() == Role.SUB_ADMIN && (user.getRole() == Role.SUB_ADMIN || user.getRole() == Role.ADMIN)) {
            return false;
        }
        return true;
    }

    private User findOrThrow(Long id) {
        return userRepo.findById(id).orElseThrow(() -> new ResourceNotFoundException("User not found!"));
    }

    public String normalizeAndCheckEmail(String rawEmail) {
        String email = rawEmail.trim().toLowerCase();
        if (userRepo.existsByEmailIgnoreCase(email)) {
            throw new DuplicateResourceException("This email already exists!");
        }
        return email;
    }
}
