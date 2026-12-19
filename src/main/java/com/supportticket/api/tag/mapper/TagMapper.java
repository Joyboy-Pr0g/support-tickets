package com.supportticket.api.tag.mapper;

import org.springframework.stereotype.Component;

import com.supportticket.api.tag.dto.response.TagResponse;
import com.supportticket.api.tag.entity.Tag;

@Component
public class TagMapper {
    public TagResponse toResponse(Tag tag) {
        return new TagResponse(
                tag.getId(),
                tag.getName(),
                tag.getCreatedAt(),
                tag.getUpdatedAt(),
                tag.getDeletedAt(),
                tag.getDeletedAt() != null);
    }
}
