package com.supportticket.api.ticket.exception;

import com.supportticket.api.common.exception.ConflictException;

public class TicketConflictException extends ConflictException {
    public TicketConflictException(String message) {
        super(message);
    }
}
