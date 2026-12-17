package com.supportticket.api.comment.entity;

import java.time.Duration;
import java.time.Instant;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.user.entity.User;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import com.supportticket.api.common.utils.CursorUtils;

@Entity
@Table(name = "comments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EntityListeners(AuditingEntityListener.class)
public class Comment implements CursorUtils.cursorable {
    private final static Duration CHANGE_WINDOW = Duration.ofMinutes(5);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_id", nullable = false)
    private Ticket ticket;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private User author;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(nullable = false)
    private boolean internal = false;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = true)
    private Instant deletedAt;

    @Column(nullable = true)
    private Instant redactedAt;

    public Comment(Ticket ticket, User author, String body, boolean internal) {
        this.ticket = ticket;
        this.author = author;
        this.body = body;
        this.internal = internal;
    }

    public void edit(String newBody, Instant now) {
        checkNotDeletedOrRedacted();
        checkWithinWindow(now, "Comment Can not be edited after 5 minutes");
        if (this.body.equals(newBody)) {
            throw new BusinessRuleException("Comment body has not changed");
        }
        this.body = newBody;
    }

    public void delete(Instant now) {
        checkNotDeletedOrRedacted();
        checkWithinWindow(now, "Comment Can not be deleted after 5 minutes");
        this.body = "Comment has been deleted";
        this.deletedAt = now;
    }

    public void redacted(Instant now) {
        if (this.redactedAt != null) {
            throw new BusinessRuleException("Comment is redacted");
        }
        this.deletedAt = this.deletedAt == null ? now : this.deletedAt;
        this.redactedAt = now;
        this.body = "";
    }

    private void checkNotDeletedOrRedacted() {
        if (this.deletedAt != null || this.redactedAt != null) {
            throw new BusinessRuleException("Comment is deleted");
        }
    }

    private void checkWithinWindow(Instant now, String message) {
        if (!now.isBefore(this.createdAt.plus(CHANGE_WINDOW))) {
            throw new BusinessRuleException(message);
        }
    }
}
