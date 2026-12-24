package com.hhjc.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
    void wrongMethodReturns405WithJsonError() throws Exception {
        mvc.perform(get("/api/login"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("POST")))
                .andExpect(jsonPath("$.error").value("请求方法不支持"));
        mvc.perform(post("/api/ping"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("GET")))
                .andExpect(jsonPath("$.error").value("请求方法不支持"));
    }

    @Test
    void unsupportedMediaTypeReturns415WithJsonError() throws Exception {
        mvc.perform(post("/api/audit/conn").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("请求格式不支持"));
    }

    @Test
    void schemaHasSeededSharedProfileAndTables() {
        String guid = jdbc.sql("SELECT guid FROM address_book_profile WHERE rule = 1").query(String.class).single();
        assertEquals("shared-development", guid);
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM employee").query(Long.class).single());
    }
}
