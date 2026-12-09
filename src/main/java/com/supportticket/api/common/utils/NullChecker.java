package com.supportticket.api.common.utils;

public final class NullChecker {
    private NullChecker() {
    }

    public static String namegOrNull(Enum<?> value) {
        return value != null ? value.name() : null;
    }
}
