package com.supportticket.api.comment.mapper;

import org.springframework.stereotype.Component;

import com.supportticket.api.comment.dto.response.CommentHistoryResponse;
import com.supportticket.api.comment.dto.response.CommentResponse;
import com.supportticket.api.comment.entity.Comment;
import com.supportticket.api.comment.entity.CommentHistory;
import com.supportticket.api.user.mapper.UserMapper;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Component
public class CommentMapper {
    private final UserMapper userMapper;

    public CommentResponse toResponse(Comment comment) {
        return new CommentResponse(
                comment.getId(),
                comment.getBody(),
                userMapper.toSummary(comment.getAuthor()),
                comment.isInternal(),
                comment.getVersion(),
                comment.getDeletedAt() != null,
                comment.getCreatedAt());
    }

    public CommentHistoryResponse history(CommentHistory ch) {
        return new CommentHistoryResponse(
                ch.getId(),
                ch.getAction(),
                userMapper.toSummary(ch.getActedBy()),
                ch.getOldBody(),
                ch.getCreatedAt());
    }
}
