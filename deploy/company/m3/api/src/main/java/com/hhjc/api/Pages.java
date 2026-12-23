package com.hhjc.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Pages {
    private Pages() {}

    public static <T> Map<String, Object> of(List<T> all, int current, int pageSize) {
        int size = Math.max(1, Math.min(pageSize, 500));
        int page = Math.max(1, current);
        int from = Math.min(all.size(), (page - 1) * size);
        int to = Math.min(all.size(), from + size);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("data", all.subList(from, to));
        return m;
    }
}
