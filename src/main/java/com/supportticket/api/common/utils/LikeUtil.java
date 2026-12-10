package com.supportticket.api.common.utils;

public final class LikeUtil {
    private LikeUtil() {
    }

    public static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
