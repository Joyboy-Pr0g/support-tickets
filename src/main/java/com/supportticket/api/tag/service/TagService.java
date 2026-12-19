package com.supportticket.api.tag.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.tag.dto.request.CreateTagRequest;
import com.supportticket.api.tag.dto.response.TagResponse;
import com.supportticket.api.tag.entity.Tag;
import com.supportticket.api.tag.mapper.TagMapper;
import com.supportticket.api.tag.repository.TagRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TagService {
    private final Clock clock;
    private final TagRepository tagRepository;
    private final TagMapper tagMapper;

    @Transactional
    public TagResponse create(CreateTagRequest request) {
        String name = normalizeAndNameCheck(request.name());

        return tagMapper.toResponse(tagRepository.save(new Tag(name)));
    }

    @Transactional
    public TagResponse update(Long id, CreateTagRequest request) {
        Tag tag = findOrThrow(id);
        String name = normalizeAndNameCheck(request.name());
        tag.edit(name);

        tagRepository.flush();
        return tagMapper.toResponse(tag);
    }

    @Transactional
    public void delete(Long id) {
        Tag tag = findOrThrow(id);
        tag.delete(Instant.now(clock));

        tagRepository.flush();
    }

    @Transactional
    public void restore(Long id) {
        Tag tag = findOrThrow(id);
        tag.restore();

        tagRepository.flush();
    }

    public PageResponse<TagResponse> list() {
        List<TagResponse> content = tagRepository.findAllByDeletedAtIsNullOrderByNameAsc().stream()
                .map(tagMapper::toResponse).toList();

        return new PageResponse<>(content, null, false);
    }

    private Tag findOrThrow(Long id) {
        return tagRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Tag not found"));
    }

    private String normalizeAndNameCheck(String rawName) {
        String name = rawName.trim()
                .toLowerCase()
                .replaceAll("\\s+", "_")
                .replaceAll("^_+|_+$", "");

        Optional<Tag> existing = tagRepository.findByName(name);
        if (existing.isEmpty()) {
            return name;
        }

        Tag tag = existing.get();
        if (tag.getDeletedAt() != null) {
            throw new DuplicateResourceException(
                    "Tag '" + name + "' was deleted. Restore it instead (id " + tag.getId() + ")");
        }
        throw new DuplicateResourceException("Tag '" + name + "' already exists");
    }
}
