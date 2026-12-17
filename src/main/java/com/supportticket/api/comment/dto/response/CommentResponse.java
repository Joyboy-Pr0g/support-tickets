package com.supportticket.api.comment.dto.response;

import java.time.Instant;

import com.supportticket.api.user.dto.response.UserSummary;

public record CommentResponse(
                Long id,
                String body,
                UserSummary author,
                boolean internal,
                Long version,
                boolean deleted,
                Instant createdAt) {

}
