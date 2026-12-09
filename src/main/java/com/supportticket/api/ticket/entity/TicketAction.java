package com.supportticket.api.ticket.entity;

import java.time.Instant;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import com.supportticket.api.user.entity.User;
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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ticket_actions")
@Getter
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TicketAction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_id", nullable = false)
    private Ticket ticket;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TicketActionType action;

    @Column(nullable = true, length = 100)
    private String oldValue;

    @Column(nullable = true, length = 100)
    private String newValue;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "acted_by", nullable = false)
    private User actedBy;

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public TicketAction(Ticket ticket, TicketActionType action, User actedBy) {
        this.ticket = ticket;
        this.action = action;
        this.actedBy = actedBy;
    }

    public TicketAction(Ticket ticket, TicketActionType action, User actedBy, String oldValue, String newValue) {
        this.ticket = ticket;
        this.action = action;
        this.actedBy = actedBy;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

}
