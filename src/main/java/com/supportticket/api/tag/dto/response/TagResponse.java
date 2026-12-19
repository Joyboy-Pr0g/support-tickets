package com.supportticket.api.tag.dto.response;

import java.time.Instant;

public record TagResponse(
        Long id,
        String name,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        boolean deleted) {

}
