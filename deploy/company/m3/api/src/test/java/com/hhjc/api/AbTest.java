package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AbTest extends ApiTestBase {

    static final String EMP_PW = "Str0ng-Pass!word";
    static final String DEV_PW = "Dev-Pass!word-1234";

    long aliceId;
    String token;
    String personalGuid;

    @BeforeEach
    void seed() throws Exception {
        aliceId = createEmployee("alice", EMP_PW, false, "Alice");
        long deviceId = createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");
        long otherDeviceId = createDevice("300333444", "dev-9", "Windows 11", "other", "开发机");
        grant(aliceId, deviceId);
        putCredential(deviceId, DEV_PW);
        putCredential(otherDeviceId, "Other-Pass!word-99");
        token = loginToken("alice", EMP_PW, "10.4.0.1");
        personalGuid = "personal-" + aliceId;
    }

    @Test
    void personalGuidIsReturned() throws Exception {
        mvc.perform(post("/api/ab/personal").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guid").value(personalGuid));
    }

    @Test
    void settingsAllowUnlimitedPeers() throws Exception {
        mvc.perform(post("/api/ab/settings").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.max_peer_one_ab").value(0));
    }

    @Test
    void sharedProfileIsReadOnlyWithoutPasswordInInfo() throws Exception {
        mvc.perform(post("/api/ab/shared/profiles").param("current", "1").param("pageSize", "100")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].guid").value("shared-development"))
                .andExpect(jsonPath("$.data[0].rule").value(1))
                .andExpect(jsonPath("$.data[0].info").isMap())
                .andExpect(jsonPath("$.data[0].info.password").doesNotExist());
    }

    @Test
    void peersOnlyReturnAuthorizedDevicesWithPassword() throws Exception {
        mvc.perform(post("/api/ab/peers").param("current", "1").param("pageSize", "100")
                        .param("ab", "shared-development").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value("100111222"))
                .andExpect(jsonPath("$.data[0].password").value(DEV_PW))
                .andExpect(jsonPath("$.data[0].hostname").value("dev-1"))
                .andExpect(jsonPath("$.data[0].tags").isArray())
                .andExpect(jsonPath("$.data[0].device_group_name").value("开发机"));
        long issued = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'password_issued'")
                .query(Long.class).single();
        assertEquals(1L, issued);
        long reads = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'ab_peers'")
                .query(Long.class).single();
        assertEquals(1L, reads);
    }

    @Test
    void personalPeersAreEmpty() throws Exception {
        mvc.perform(post("/api/ab/peers").param("ab", personalGuid).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void tagsAreJsonArrayWithIntColor() throws Exception {
        jdbc.sql("INSERT INTO address_book_tag(profile_guid, name, color) VALUES ('shared-development','开发',16777215)")
                .update();
        mvc.perform(post("/api/ab/tags/shared-development").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("开发"))
                .andExpect(jsonPath("$[0].color").value(16777215));
    }

    @Test
    void writeEndpointsOnSharedBookAreRejectedReadOnly() throws Exception {
        String body = "{\"id\":\"100111222\"}";
        mvc.perform(post("/api/ab/peer/add/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("地址簿为只读"));
        mvc.perform(put("/api/ab/peer/update/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("地址簿为只读"));
        mvc.perform(delete("/api/ab/peer/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("[\"100111222\"]"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ab/tag/add/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"color\":1}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/ab/tag/rename/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"old\":\"a\",\"new\":\"b\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/ab/tag/update/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"color\":1}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/ab/tag/shared-development").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("[\"x\"]"))
                .andExpect(status().isForbidden());
    }

    @Test
    void personalBookWritesAreRejected() throws Exception {
        mvc.perform(post("/api/ab/peer/add/" + personalGuid).header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("个人地址簿未启用"));
    }

    @Test
    void passwordInsideProfileInfoIsNeverReturned() throws Exception {
        jdbc.sql("UPDATE address_book_profile SET info_json = '{\"note\":\"x\",\"password\":\"leak-me\"}'"
                        + " WHERE guid = 'shared-development'")
                .update();
        try {
            mvc.perform(post("/api/ab/shared/profiles").param("current", "1").param("pageSize", "100")
                            .header("Authorization", bearer(token)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].info.note").value("x"))
                    .andExpect(jsonPath("$.data[0].info.password").doesNotExist());
        } finally {
            jdbc.sql("UPDATE address_book_profile SET info_json = '{}' WHERE guid = 'shared-development'")
                    .update();
        }
    }

    @Test
    void addressBookReadsAreAudited() throws Exception {
        jdbc.sql("INSERT INTO address_book_tag(profile_guid, name, color) VALUES ('shared-development','开发',16777215)")
                .update();
        mvc.perform(post("/api/ab/shared/profiles").header("Authorization", bearer(token)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/ab/tags/shared-development").header("Authorization", bearer(token)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/ab/peers").param("ab", personalGuid).header("Authorization", bearer(token)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/ab/personal").header("Authorization", bearer(token)))
                .andExpect(status().isOk());

        assertEquals(1L, auditCount("ab_profiles"));
        assertEquals(1L, auditCount("ab_tags"));
        assertEquals(1L, auditCount("ab_peers"));
        assertEquals(1L, auditCount("ab_personal"));
        String detail = jdbc.sql("SELECT detail FROM audit_log WHERE action = 'ab_peers' ORDER BY id DESC LIMIT 1")
                .query(String.class).single();
        assertTrue(detail.contains("count=0"));
    }

    private long auditCount(String action) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :a").param("a", action)
                .query(Long.class).single();
    }
}
