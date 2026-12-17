package com.supportticket.api.comment.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.supportticket.api.comment.entity.Comment;

public interface CommentRepository extends JpaRepository<Comment, Long>, JpaSpecificationExecutor<Comment> {

    Optional<Comment> findByIdAndTicketIdAndAuthorId(Long id, Long ticketId, Long authorId);

    Optional<Comment> findByIdAndTicketId(Long id, Long ticketId);
}
