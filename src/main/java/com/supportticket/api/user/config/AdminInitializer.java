package com.supportticket.api.user.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
import com.supportticket.api.user.service.UserService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminInitializer implements ApplicationRunner {
    private final UserRepository repository;
    private final AdminProperties props;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.existsByRole(Role.ADMIN)) {
            return;
        }

        if (!StringUtils.hasText(props.email()) || !StringUtils.hasText(props.password())) {
            log.warn("No ADMIN account exists and app.admin.email / app.admin.password are not set");
            return;
        }
        String email;
        try {
            email = userService.normalizeAndCheckEmail(props.email());
        } catch (DuplicateResourceException ex) {
            log.warn("Cannot create initial ADMIN: email {} is already used by a non-admin account", props.email());
            return;
        }
        repository.save(new User("Administrator", email, passwordEncoder.encode(props.password()), Role.ADMIN));
        log.info("Initial admin account created {}", email);
    }

}
