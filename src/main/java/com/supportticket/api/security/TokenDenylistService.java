package com.supportticket.api.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TokenDenylistService {

    private static final String PREFIX = "denylist:";

    private final StringRedisTemplate redis;

    public void deny(String jti, Date expiresAt) {
        try {
            Duration ttl = Duration.between(Instant.now(), expiresAt.toInstant());
            if (ttl.isNegative() || ttl.isZero()) {
                return;
            }
            redis.opsForValue().set(PREFIX + jti, "1", ttl);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable, could not deny access token {}", jti, ex);
        }
    }

    public boolean isDenied(String jti) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(PREFIX + jti));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, skipping denylist check", e);
            return false;
        }
    }
}