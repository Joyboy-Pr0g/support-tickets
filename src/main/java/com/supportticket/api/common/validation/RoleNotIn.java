package com.supportticket.api.common.validation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.supportticket.api.user.entity.Role;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

@Target({ ElementType.FIELD, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = RoleNotInValidator.class)
public @interface RoleNotIn {

    Role[] value();

    String message() default "This role cannot be assigned";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}