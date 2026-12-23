package com.hhjc.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PingTest extends ApiTestBase {

    @Test
    void pingReturnsOk() throws Exception {
        mvc.perform(get("/api/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
    }

    @Test
    void schemaHasSeededSharedProfileAndTables() {
        String guid = jdbc.sql("SELECT guid FROM address_book_profile WHERE rule = 1").query(String.class).single();
        assertEquals("shared-development", guid);
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM employee").query(Long.class).single());
    }
}
