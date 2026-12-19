package com.supportticket.api.ticket.entity;

import java.time.Instant;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.common.utils.CursorUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

@Entity
@Table(name = "tickets")
@Getter
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Ticket implements CursorUtils.cursorable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_id", nullable = false)
    private User reporter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assignee_id")
    private User assignee;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TicketStatus status = TicketStatus.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(nullable = true, length = 30)
    private TicketPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = true, length = 30)
    private TicketCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AiStatus aiStatus = AiStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = true, length = 30)
    private TicketPriority aiSuggestedPriority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = true, length = 30)
    private TicketCategory aiSuggestedCategory;

    @Column(nullable = true, columnDefinition = "TEXT")
    private String aiSummary;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(nullable = false)
    private Instant updatedAt;

    public Ticket(String title, String description, User reporter) {
        this.title = title;
        this.description = description;
        this.reporter = reporter;
    }

    public Ticket(String title, String description, TicketPriority priority,
            TicketCategory category, User reporter) {
        this.title = title;
        this.description = description;
        this.priority = priority;
        this.category = category;
        this.reporter = reporter;
    }

    public void assign(User newAssignee) {

        if (assignee != null && assignee.getId().equals(newAssignee.getId())) {
            throw new BusinessRuleException("Ticket is already assigned to this user");
        }

        if (status != TicketStatus.OPEN && status != TicketStatus.ASSIGNED) {
            throw new BusinessRuleException("Only open or assigned tickets can be assigned");
        }

        this.assignee = newAssignee;
        this.status = TicketStatus.ASSIGNED;
    }

    public void resolve() {
        if (status != TicketStatus.ASSIGNED) {
            throw new BusinessRuleException("Only assigned tickets can be resolved");
        }
        this.status = TicketStatus.RESOLVED;
    }

    public void close() {
        if (status == TicketStatus.CLOSED) {
            throw new BusinessRuleException("Ticket is already closed");
        }
        this.status = TicketStatus.CLOSED;
    }

    public void reOpen() {
        if (status != TicketStatus.CLOSED) {
            throw new BusinessRuleException("Only closed tickets can be reopened");
        }
        if (assignee == null || !assignee.isEnabled()) {
            this.assignee = null;
            status = TicketStatus.OPEN;
        } else {
            this.status = TicketStatus.ASSIGNED;
        }
    }

    public void rejectResolution() {
        if (status != TicketStatus.RESOLVED) {
            throw new BusinessRuleException("Only resolved tickets can be rejected");
        }

        if (assignee == null || !assignee.isEnabled()) {
            this.status = TicketStatus.OPEN;
            this.assignee = null;
        } else {
            this.status = TicketStatus.ASSIGNED;
        }
    }

    public void changePriority(TicketPriority newPriority) {
        if (this.priority == newPriority) {
            throw new BusinessRuleException("Ticket priority is already: " + this.priority);
        }

        if (this.status == TicketStatus.CLOSED || this.status == TicketStatus.RESOLVED) {
            throw new BusinessRuleException("Can not change ClOSED or RESOLVED Ticket priority");
        }

        this.priority = newPriority;
    }

    public void changeCategory(TicketCategory newCategory) {
        if (this.category == newCategory) {
            throw new BusinessRuleException("Ticket category is already: " + this.category);
        }

        if (this.status == TicketStatus.CLOSED || this.status == TicketStatus.RESOLVED) {
            throw new BusinessRuleException("Can not change ClOSED or RESOLVED Ticket category");
        }

        this.category = newCategory;
    }
}
