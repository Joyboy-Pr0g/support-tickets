package com.supportticket.api.common.validation;

import java.util.Set;

import com.supportticket.api.user.entity.Role;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class RoleNotInValidator implements ConstraintValidator<RoleNotIn, Role> {

    private Set<Role> forbidden;

    @Override
    public void initialize(RoleNotIn annotation) {
        this.forbidden = Set.of(annotation.value());
    }

    @Override
    public boolean isValid(Role role, ConstraintValidatorContext context) {
        return role == null || !forbidden.contains(role);
    }
}