package com.supportticket.api.comment.dto.request;

import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;

public record CreateCommentRequest(
        @NotBlank @Size(max = 2000) String body,
        Boolean internal) {

}
