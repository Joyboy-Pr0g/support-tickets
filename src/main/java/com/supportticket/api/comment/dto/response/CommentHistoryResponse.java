package com.supportticket.api.comment.dto.response;

import java.time.Instant;

import com.supportticket.api.comment.entity.CommentAction;
import com.supportticket.api.user.dto.response.UserSummary;

public record CommentHistoryResponse(
                Long id,
                CommentAction action,
                UserSummary actedBy,
                String oldBody,
                Instant createdAt) {

}
