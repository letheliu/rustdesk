package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DirectoryTest extends ApiTestBase {

    static final String PW = "Str0ng-Pass!word";

    long aliceId;
    long rootId;
    String aliceToken;
    String rootToken;

    @BeforeEach
    void seed() throws Exception {
        aliceId = createEmployee("alice", PW, false, "Alice");
        rootId = createEmployee("root", PW, true, "Root");
        long d1 = createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");
        long d2 = createDevice("300333444", "dev-9", "Windows 11", "other", "运维机");
        grant(aliceId, d1);
        grant(rootId, d2);
        aliceToken = loginToken("alice", PW, "10.5.0.1");
        rootToken = loginToken("root", PW, "10.5.0.2");
    }

    @Test
    void deviceGroupsComeFromAuthorizedDevices() throws Exception {
        mvc.perform(get("/api/device-group/accessible").param("current", "1").param("pageSize", "100")
                        .header("Authorization", bearer(aliceToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].name").value("开发机"));
    }

    @Test
    void usersForNonAdminIsSelfOnlyAndNeverAdminRequired() throws Exception {
        mvc.perform(get("/api/users").param("current", "1").param("pageSize", "100")
                        .param("accessible", "").param("status", "1")
                        .header("Authorization", bearer(aliceToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].name").value("alice"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void adminSeesAllActiveEmployees() throws Exception {
        mvc.perform(get("/api/users").param("current", "1").param("pageSize", "100")
                        .header("Authorization", bearer(rootToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.data[*].name", containsInAnyOrder("alice", "root")));
    }

    @Test
    void peersListCarriesPeerPayloadShapeAndOnlyAuthorizedDevices() throws Exception {
        mvc.perform(get("/api/peers").param("current", "1").param("pageSize", "100")
                        .param("accessible", "").param("status", "1")
                        .header("Authorization", bearer(aliceToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value("100111222"))
                .andExpect(jsonPath("$.data[0].info.device_name").value("dev-1"))
                .andExpect(jsonPath("$.data[0].info.os").value("Windows 11"))
                .andExpect(jsonPath("$.data[0].info.username").value("devuser"))
                .andExpect(jsonPath("$.data[0].device_group_name").value("开发机"))
                .andExpect(jsonPath("$.data[0].status").value(1));
    }
}
