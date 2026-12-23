package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;

public final class Jsons {
    private Jsons() {}

    public static String write(ObjectMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return "";
        }
    }
}
