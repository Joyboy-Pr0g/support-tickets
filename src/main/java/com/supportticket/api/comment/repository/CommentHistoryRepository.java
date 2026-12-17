package com.supportticket.api.comment.repository;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.supportticket.api.comment.entity.CommentHistory;

public interface CommentHistoryRepository
        extends JpaRepository<CommentHistory, Long> {

    @EntityGraph(attributePaths = "actedBy")
    List<CommentHistory> findByCommentIdOrderByCreatedAtDescIdDesc(Long commentId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
                UPDATE CommentHistory ch
                SET ch.oldBody = null
                WHERE ch.comment.id = :commentId
                AND ch.action IN (
                    com.supportticket.api.comment.entity.CommentAction.EDITED,
                    com.supportticket.api.comment.entity.CommentAction.DELETED
                )
            """)
    void clearOldBodyById(@Param("commentId") Long commentId);
}
