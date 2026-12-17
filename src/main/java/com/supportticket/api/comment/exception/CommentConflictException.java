package com.supportticket.api.comment.exception;

import com.supportticket.api.common.exception.ConflictException;

public class CommentConflictException extends ConflictException {
    public CommentConflictException(String message) {
        super(message);
    }
}
