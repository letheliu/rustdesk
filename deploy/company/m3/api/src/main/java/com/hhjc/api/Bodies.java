package com.hhjc.api;

import java.util.Map;

public final class Bodies {
    private Bodies() {}

    public static String str(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        return v == null ? "" : String.valueOf(v);
    }
}
