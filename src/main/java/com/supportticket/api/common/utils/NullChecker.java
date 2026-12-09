package com.supportticket.api.common.utils;

public final class NullChecker {
    private NullChecker() {
    }

    public static String nameOrNull(Enum<?> value) {
        return value != null ? value.name() : null;
    }
}
