package com.supportticket.api.common.exception;

public class TicketConflictException extends RuntimeException {
    public TicketConflictException(String messgae) {
        super(messgae);
    }
}
