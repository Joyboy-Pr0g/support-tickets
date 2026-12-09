package com.supportticket.api.ticket.exception;

import com.supportticket.api.common.exception.ConflictException;

public class TicketLimitExceededException extends ConflictException {
    public TicketLimitExceededException(String message) {
        super(message);
    }
}
