package com.supportticket.api.tag.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTagRequest(
                @NotBlank @Size(max = 50) String name) {
        public CreateTagRequest {
                name = name == null ? null : name.trim();
        }
}
