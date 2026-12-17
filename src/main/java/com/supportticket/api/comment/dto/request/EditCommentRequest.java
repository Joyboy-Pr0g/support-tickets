package com.supportticket.api.comment.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record EditCommentRequest(
                @NotBlank @Size(max = 2000) String body,
                @NotNull Long version) {

}
