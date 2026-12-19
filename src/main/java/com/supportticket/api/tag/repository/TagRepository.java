package com.supportticket.api.tag.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.supportticket.api.tag.entity.Tag;

public interface TagRepository extends JpaRepository<Tag, Long> {
    boolean existsByNameIgnoreCase(String name);

    Optional<Tag> findByName(String name);

    List<Tag> findAllByDeletedAtIsNullOrderByNameAsc();

    Optional<Tag> findByIdAndDeletedAtIsNull(Long id);
}