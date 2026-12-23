package com.hhjc.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record UserPayload(
        String name,
        @JsonProperty("display_name") String displayName,
        String avatar,
        String email,
        String note,
        String verifier,
        int status,
        @JsonProperty("is_admin") boolean isAdmin) {
}
