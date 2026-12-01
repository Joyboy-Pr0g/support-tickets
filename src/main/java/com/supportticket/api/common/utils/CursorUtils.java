package com.supportticket.api.common.utils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import com.supportticket.api.common.exception.BusinessRuleException;

public final class CursorUtils {
    private CursorUtils() {
    }

    public record CursorDate(Instant createdAt, Long id) {
    }

    public static String encode(Instant createdAt, Long id) {
        String value = createdAt + "|" + id;

        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static CursorDate decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }

        try {
            String decode = new String(
                    Base64.getUrlDecoder().decode(cursor),
                    StandardCharsets.UTF_8);

            String[] parts = decode.split("\\|", -1);

            if (parts.length != 2) {
                throw new BusinessRuleException("Invalid cursor");
            }

            Instant createdAt = Instant.parse(parts[0]);
            Long id = Long.parseLong(parts[1]);

            if (id <= 0) {
                throw new BusinessRuleException("Invalid cursor");
            }

            return new CursorDate(createdAt, id);
        } catch (RuntimeException ex) {
            throw new BusinessRuleException("Invalid cursor");
        }
    }
}
