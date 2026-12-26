package com.metatrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:metatrace_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class MetaTraceServerIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private JsonNode login(String username, String password, String clientType) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", username,
                    "password", password,
                    "clientType", clientType
                ))))
            .andExpect(status().isOk())
            .andReturn();
        return om.readTree(res.getResponse().getContentAsString());
    }

    @Test
    void s03PartialCleanupAndUnreadableFileUseDistinctDenominators() throws Exception {
        String auth = "Bearer " + login("alice", "Meta@123456", "DESKTOP").get("accessToken").asText();
        Instant at = Instant.parse("2024-02-11T03:00:00Z");
        mvc.perform(post("/api/v1/tasks").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "taskUuid", UUID.randomUUID().toString(), "ruleVersionNumber", 1,
                    "startedAt", at.minusSeconds(10), "completedAt", at,
                    "summaryItems", List.of(
                        group("SCANNED", "PARTIAL", "HIGH", "MEDIUM"),
                        group("SCANNED", "CLEANED", "MEDIUM", "NONE"),
                        group("SCANNED", "UNTOUCHED", "HIGH", "HIGH"),
                        group("SCANNED", "NO_HIT", "NONE", "NONE"),
                        group("FAILED", "FAILED", "NONE", "NONE")
                    )
                )))).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/stats").header("Authorization", auth)
                .param("from", at.minusSeconds(1).toString()).param("to", at.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.scannedFiles").value(4))
            .andExpect(jsonPath("$.hitFiles").value(3)).andExpect(jsonPath("$.highRiskBefore").value(2))
            .andExpect(jsonPath("$.highRiskAfter").value(1)).andExpect(jsonPath("$.cleanRate").value(33.3))
            .andExpect(jsonPath("$.failedFiles").value(1));
    }

    private Map<String, Object> group(String detect, String outcome, String before, String after) {
        return Map.of("fileFormat", "DOCX", "detectStatus", detect, "cleanOutcome", outcome,
            "riskBefore", before, "riskAfter", after, "fileCount", 1);
    }

    @Test
    void overviewDrillDownUsesResidualCountsDateAndUserScope() throws Exception {
        String admin = "Bearer " + login("admin", "Admin@123456", "WEB").get("accessToken").asText();
        String alice = "Bearer " + login("alice", "Meta@123456", "WEB").get("accessToken").asText();
        // Seeded Bob has residual high risk; Alice has a partial task with only LOW residual risk.
        mvc.perform(get("/api/v1/tasks").param("q", "seed-").param("metric", "HIGH_AFTER")
                .header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].taskUuid").value("seed-bob-001"));
        mvc.perform(get("/api/v1/tasks").param("q", "seed-").param("metric", "HIGH_AFTER")
                .header("Authorization", alice))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/tasks").param("metric", "HIGH_AFTER")
                .param("to", "2000-01-01T00:00:00Z").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/stats").param("from", "2025-01-01T16:00:00Z")
                .param("to", "2025-01-02T15:59:59Z").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.trend.length()").value(1))
            .andExpect(jsonPath("$.trend[0].date").value("01/02"));
        mvc.perform(get("/api/v1/stats").param("from", "2025-01-02T00:00:00Z")
                .param("to", "2025-01-01T00:00:00Z").header("Authorization", admin))
            .andExpect(status().isBadRequest());
    }

    @Test
    void p01_p02_p03_authLockoutRefreshRotationAndMustChangePassword() throws Exception {
        JsonNode adminAuth = login("admin", "Admin@123456", "DESKTOP");
        String adminToken = adminAuth.get("accessToken").asText();

        // P01: Create new user -> mustChangePassword = true, blocks /tasks until password changed
        MvcResult createRes = mvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", "charlie",
                    "displayName", "陈默",
                    "roleCode", "USER",
                    "department", "测试部",
                    "reason", "新员工入职开通"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        JsonNode created = om.readTree(createRes.getResponse().getContentAsString());
        String initPwd = created.get("initialPassword").asText();
        long charlieId = created.get("user").get("id").asLong();

        // P02: 5 wrong password attempts -> lockout
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsString(Map.of("username", "charlie", "password", "WrongPwd999", "clientType", "WEB"))))
                .andExpect(status().isUnauthorized());
        }
        // Correct password now blocked by lockout (423)
        mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("username", "charlie", "password", initPwd, "clientType", "WEB"))))
            .andExpect(status().isLocked());

        // Admin unlocks charlie
        mvc.perform(patch("/api/v1/users/" + charlieId + "/status")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("action", "UNLOCK", "reason", "核实误输解锁"))))
            .andExpect(status().isOk());

        // Login with temp password succeeds, mustChangePassword=true -> /tasks returns 403
        JsonNode charlieAuth = login("charlie", initPwd, "DESKTOP");
        String tempToken = charlieAuth.get("accessToken").asText();
        assertThat(charlieAuth.get("user").get("mustChangePassword").asBoolean()).isTrue();
        mvc.perform(get("/api/v1/tasks").header("Authorization", "Bearer " + tempToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("MUST_CHANGE_PASSWORD"));

        // Change password -> old token immediately invalidated
        mvc.perform(post("/api/v1/auth/password")
                .header("Authorization", "Bearer " + tempToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", initPwd, "newPassword", "NewSecure@2026"))))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + tempToken))
            .andExpect(status().isUnauthorized());

        // P03: Login with new password, refresh rotates token, reusing old refresh revokes session
        JsonNode freshAuth = login("charlie", "NewSecure@2026", "DESKTOP");
        String oldRefresh = freshAuth.get("refreshToken").asText();
        MvcResult refRes = mvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("refreshToken", oldRefresh))))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode rotated = om.readTree(refRes.getResponse().getContentAsString());
        String newAccess = rotated.get("accessToken").asText();

        // Reuse old refresh -> 401 and revokes session
        mvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("refreshToken", oldRefresh))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("TOKEN_REUSE"));

        // Revoked session's access token immediately fails
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + newAccess))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void p04_p05_p06_p07_p08_rbacIsolationAndSeparationOfDuties() throws Exception {
        String aliceToken = login("alice", "Meta@123456", "DESKTOP").get("accessToken").asText();
        String bobToken = login("bob", "Meta@123456", "DESKTOP").get("accessToken").asText();
        String adminToken = login("admin", "Admin@123456", "WEB").get("accessToken").asText();
        String auditorToken = login("auditor", "Meta@123456", "WEB").get("accessToken").asText();

        // Auditor cannot login to desktop client
        mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("username", "auditor", "password", "Meta@123456", "clientType", "DESKTOP"))))
            .andExpect(status().isForbidden());

        // Bob submits a task
        String bobUuid = UUID.randomUUID().toString();
        Instant now = Instant.now();
        MvcResult bobSubmit = mvc.perform(post("/api/v1/tasks")
                .header("Authorization", "Bearer " + bobToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "taskUuid", bobUuid,
                    "ruleVersionNumber", 1,
                    "startedAt", now.minusSeconds(30).toString(),
                    "completedAt", now.toString(),
                    "summaryItems", List.of(Map.of(
                        "fileFormat", "JPEG", "detectStatus", "SCANNED", "cleanOutcome", "CLEANED",
                        "riskBefore", "HIGH", "riskAfter", "NONE", "fileCount", 2
                    )),
                    "fieldStats", List.of(Map.of(
                        "fieldKey", "gps", "fieldLabel", "GPS 坐标", "hitCount", 2, "cleanedCount", 2, "residualCount", 0
                    ))
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        long bobTaskId = om.readTree(bobSubmit.getResponse().getContentAsString()).get("summary").get("id").asLong();

        mvc.perform(get("/api/v1/audit/events").param("taskId", String.valueOf(bobTaskId))
                .header("Authorization", "Bearer " + auditorToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].action").value("TASK_SUBMITTED"));
        mvc.perform(get("/api/v1/audit/events").param("taskId", String.valueOf(bobTaskId))
                .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());

        // P04: Alice accessing Bob's task -> 404; Alice filtering by bob -> 403; Alice exporting audit -> 403
        mvc.perform(get("/api/v1/tasks/" + bobTaskId).header("Authorization", "Bearer " + aliceToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/tasks?username=bob").header("Authorization", "Bearer " + aliceToken))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/audit/exports").header("Authorization", "Bearer " + aliceToken))
            .andExpect(status().isForbidden());

        // P05: Alice injecting unknown field userId -> 400; Auditor submitting task -> 403
        mvc.perform(post("/api/v1/tasks")
                .header("Authorization", "Bearer " + aliceToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"taskUuid":"extra-field-001","userId":999,"ruleVersionNumber":1,
                     "startedAt":"2026-12-14T00:00:00Z","completedAt":"2026-12-14T00:01:00Z",
                     "summaryItems":[{"fileFormat":"PDF","detectStatus":"SCANNED","cleanOutcome":"CLEANED","riskBefore":"MEDIUM","riskAfter":"NONE","fileCount":1}]}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("UNKNOWN_FIELD"));

        mvc.perform(post("/api/v1/tasks")
                .header("Authorization", "Bearer " + auditorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "taskUuid", UUID.randomUUID().toString(),
                    "ruleVersionNumber", 1,
                    "startedAt", now.minusSeconds(10).toString(),
                    "completedAt", now.toString(),
                    "summaryItems", List.of(Map.of(
                        "fileFormat", "PDF", "detectStatus", "SCANNED", "cleanOutcome", "NO_HIT",
                        "riskBefore", "NONE", "riskAfter", "NONE", "fileCount", 1
                    ))
                ))))
            .andExpect(status().isForbidden());

        // P07: Admin cannot read audit logs (403), cannot disable self (400)
        mvc.perform(get("/api/v1/audit/events").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        long adminId = om.readTree(mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + adminToken))
            .andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(patch("/api/v1/users/" + adminId + "/status")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("action", "DISABLE", "reason", "测试停用自身"))))
            .andExpect(status().isBadRequest());

        // P08: Auditor reads audit events & exports CSV (records export audit event)
        mvc.perform(get("/api/v1/audit/events").header("Authorization", "Bearer " + auditorToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").isNumber());
        MvcResult csvRes = mvc.perform(post("/api/v1/audit/exports")
                .header("Authorization", "Bearer " + auditorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk())
            .andReturn();
        assertThat(csvRes.getResponse().getContentAsString()).contains("日志编号");
    }

    @Test
    void r01_r02_s02_s03_ruleConcurrencyIdempotencyAndStatsAccuracy() throws Exception {
        String adminToken = login("admin", "Admin@123456", "WEB").get("accessToken").asText();
        String aliceToken = login("alice", "Meta@123456", "DESKTOP").get("accessToken").asText();

        int activeVer = om.readTree(mvc.perform(get("/api/v1/rules/active").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("versionNumber").asInt();

        // R02: Concurrent publish conflict -> second draft based on current active version fails with 409
        var items = List.of(
            Map.of("fieldKey", "gps", "fieldLabel", "GPS 坐标", "formats", "JPEG", "riskLevel", "HIGH", "enabled", true, "defaultClean", true, "sortOrder", 1),
            Map.of("fieldKey", "author", "fieldLabel", "作者", "formats", "DOCX,PDF", "riskLevel", "HIGH", "enabled", true, "defaultClean", true, "sortOrder", 2)
        );
        long draft1 = om.readTree(mvc.perform(post("/api/v1/rules/drafts")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("baseVersionNumber", activeVer, "items", items))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        long draft2 = om.readTree(mvc.perform(post("/api/v1/rules/drafts")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("baseVersionNumber", activeVer, "items", items))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        int publishedVer = activeVer + 1;
        mvc.perform(post("/api/v1/rules/drafts/" + draft1 + "/publish")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("reason", "提升作者为高风险"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.versionNumber").value(publishedVer));

        mvc.perform(post("/api/v1/rules/drafts/" + draft2 + "/publish")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("reason", "并发发布测试"))))
            .andExpect(status().isConflict());

        // S02: Idempotent re-submit returns 200; altered payload with same UUID returns 409
        String uuid = "idempotent-" + UUID.randomUUID();
        Instant now = Instant.now();
        String payload1 = om.writeValueAsString(Map.of(
            "taskUuid", uuid,
            "ruleVersionNumber", publishedVer,
            "startedAt", now.minusSeconds(20).toString(),
            "completedAt", now.toString(),
            "summaryItems", List.of(Map.of(
                "fileFormat", "DOCX", "detectStatus", "SCANNED", "cleanOutcome", "CLEANED",
                "riskBefore", "MEDIUM", "riskAfter", "NONE", "fileCount", 1
            ))
        ));
        mvc.perform(post("/api/v1/tasks").header("Authorization", "Bearer " + aliceToken)
                .contentType(MediaType.APPLICATION_JSON).content(payload1))
            .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/tasks").header("Authorization", "Bearer " + aliceToken)
                .contentType(MediaType.APPLICATION_JSON).content(payload1))
            .andExpect(status().isOk());

        String alteredPayload = om.writeValueAsString(Map.of(
            "taskUuid", uuid,
            "ruleVersionNumber", publishedVer,
            "startedAt", now.minusSeconds(20).toString(),
            "completedAt", now.toString(),
            "summaryItems", List.of(Map.of(
                "fileFormat", "DOCX", "detectStatus", "SCANNED", "cleanOutcome", "CLEANED",
                "riskBefore", "MEDIUM", "riskAfter", "NONE", "fileCount", 5
            ))
        ));
        mvc.perform(post("/api/v1/tasks").header("Authorization", "Bearer " + aliceToken)
                .contentType(MediaType.APPLICATION_JSON).content(alteredPayload))
            .andExpect(status().isConflict());
    }

    @Test
    void newlyCreatedUserWebAndDesktopCleanUpdatesTaskListStatsAndAudit() throws Exception {
        String adminToken = login("admin", "Admin@123456", "WEB").get("accessToken").asText();
        String auditorToken = login("auditor", "Meta@123456", "WEB").get("accessToken").asText();

        // 1. Admin creates a brand new user
        MvcResult createRes = mvc.perform(post("/api/v1/users")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", "newuser01",
                    "displayName", "新员工一号",
                    "roleCode", "USER",
                    "department", "研发部",
                    "reason", "回归测试新建用户清理记录"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String initPwd = om.readTree(createRes.getResponse().getContentAsString()).get("initialPassword").asText();

        // 2. New user logs in, changes initial password, and logs in again on WEB
        String tempToken = login("newuser01", initPwd, "WEB").get("accessToken").asText();
        mvc.perform(post("/api/v1/auth/password")
                .header("Authorization", "Bearer " + tempToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", initPwd, "newPassword", "NewUser@2026"))))
            .andExpect(status().isOk());

        String webToken = login("newuser01", "NewUser@2026", "WEB").get("accessToken").asText();
        Instant now = Instant.now();

        // 3. New user submits desensitized summary from Web Workspace (X-MetaTrace-Client: WEB)
        MvcResult subRes = mvc.perform(post("/api/v1/tasks")
                .header("Authorization", "Bearer " + webToken)
                .header("X-MetaTrace-Client", "WEB")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "taskUuid", UUID.randomUUID().toString(),
                    "ruleVersionNumber", 1,
                    "startedAt", now.minusSeconds(5).toString(),
                    "completedAt", now.toString(),
                    "summaryItems", List.of(Map.of(
                        "fileFormat", "DOCX", "detectStatus", "SCANNED", "cleanOutcome", "CLEANED",
                        "riskBefore", "MEDIUM", "riskAfter", "NONE", "fileCount", 1
                    )),
                    "fieldStats", List.of(Map.of(
                        "fieldKey", "author", "fieldLabel", "作者", "hitCount", 1, "cleanedCount", 1, "residualCount", 0
                    ))
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.summary.username").value("newuser01"))
            .andExpect(jsonPath("$.summary.cleanedFiles").value(1))
            .andReturn();
        long taskId = om.readTree(subRes.getResponse().getContentAsString()).get("summary").get("id").asLong();

        // 4. New user sees record in "我的任务" & updated stats in "风险概览"
        mvc.perform(get("/api/v1/tasks").header("Authorization", "Bearer " + webToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].id").value(taskId));

        mvc.perform(get("/api/v1/stats").param("days", "7").header("Authorization", "Bearer " + webToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalTasks").value(1))
            .andExpect(jsonPath("$.scannedFiles").value(1))
            .andExpect(jsonPath("$.hitFiles").value(1))
            .andExpect(jsonPath("$.cleanedFiles").value(1))
            .andExpect(jsonPath("$.cleanRate").value(100.0));

        // 5. Admin sees the new user's cleaning record, and Auditor sees TASK_SUBMITTED audit event
        mvc.perform(get("/api/v1/tasks").param("username", "newuser01").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].id").value(taskId));

        mvc.perform(get("/api/v1/audit/events").param("taskId", String.valueOf(taskId)).header("Authorization", "Bearer " + auditorToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].actorUsername").value("newuser01"))
            .andExpect(jsonPath("$.items[0].action").value("TASK_SUBMITTED"));
    }

    @Test
    void p06_p11_p13_p14_p15_r01_userLifecycleBoundariesDualSessionAndRuleRollback() throws Exception {
        String adminToken = login("admin", "Admin@123456", "WEB").get("accessToken").asText();

        // P13: Username length boundaries (2 & 33 rejected; 3 & 32 accepted)
        mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", "ab", "displayName", "短名", "roleCode", "USER", "reason", "边界测试"))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", "a".repeat(33), "displayName", "超长名", "roleCode", "USER", "reason", "边界测试"))))
            .andExpect(status().isBadRequest());

        String name3 = "u03";
        String name32 = "user_" + "x".repeat(27);
        MvcResult u3Res = mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", name3, "displayName", "三位账号", "roleCode", "USER", "reason", "P13边界"))))
            .andExpect(status().isCreated()).andReturn();
        long u3Id = om.readTree(u3Res.getResponse().getContentAsString()).get("user").get("id").asLong();
        String u3InitPwd = om.readTree(u3Res.getResponse().getContentAsString()).get("initialPassword").asText();

        mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", name32, "displayName", "三十二位账号", "roleCode", "USER", "reason", "P13边界"))))
            .andExpect(status().isCreated());

        // P15: Password change length boundaries (7 & 65 rejected; 8 & 64 accepted; same password rejected)
        String u3TempTok = login(name3, u3InitPwd, "WEB").get("accessToken").asText();
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + u3TempTok)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", u3InitPwd, "newPassword", "Abc1234"))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + u3TempTok)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", u3InitPwd, "newPassword", "A1" + "x".repeat(63)))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + u3TempTok)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", u3InitPwd, "newPassword", u3InitPwd))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + u3TempTok)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", u3InitPwd, "newPassword", "Pass1234"))))
            .andExpect(status().isOk());

        // P11: Dual-client session isolation (logout WEB keeps DESKTOP active)
        String u3Web = login(name3, "Pass1234", "WEB").get("accessToken").asText();
        String u3Desktop = login(name3, "Pass1234", "DESKTOP").get("accessToken").asText();
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + u3Web))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + u3Web))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + u3Desktop))
            .andExpect(status().isOk());

        // P06 + P13: Disable user revokes remaining DESKTOP session; disabled user cannot be unlocked or reused
        mvc.perform(patch("/api/v1/users/" + u3Id + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("action", "DISABLE", "reason", "离职停用"))))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + u3Desktop))
            .andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/v1/users/" + u3Id + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("action", "UNLOCK", "reason", "尝试误解锁已停用账号"))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "username", name3, "displayName", "重复账号", "roleCode", "USER", "reason", "测试不可复用"))))
            .andExpect(status().isConflict());

        // P15: Admin resets password -> revokes old session & sets mustChangePassword
        mvc.perform(patch("/api/v1/users/" + u3Id + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("action", "ENABLE", "reason", "重新启用"))))
            .andExpect(status().isOk());
        String u3BeforeReset = login(name3, "Pass1234", "DESKTOP").get("accessToken").asText();
        MvcResult resetRes = mvc.perform(post("/api/v1/users/" + u3Id + "/reset-password").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("reason", "忘记密码申请重置"))))
            .andExpect(status().isOk()).andReturn();
        String resetPwd = om.readTree(resetRes.getResponse().getContentAsString()).get("initialPassword").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + u3BeforeReset))
            .andExpect(status().isUnauthorized());
        String u3AfterReset = login(name3, resetPwd, "WEB").get("accessToken").asText();
        mvc.perform(post("/api/v1/auth/password").header("Authorization", "Bearer " + u3AfterReset)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("currentPassword", resetPwd, "newPassword", "A1" + "z".repeat(62)))))
            .andExpect(status().isOk());

        // P06: Role change revokes active session immediately
        String u3RoleSess = login(name3, "A1" + "z".repeat(62), "DESKTOP").get("accessToken").asText();
        mvc.perform(patch("/api/v1/users/" + u3Id + "/role").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("roleCode", "AUDITOR", "reason", "转岗审计员"))))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + u3RoleSess))
            .andExpect(status().isUnauthorized());

        // R01: Rollback creates a new higher version number without altering historical versions
        JsonNode versionsBefore = om.readTree(mvc.perform(get("/api/v1/rules/versions").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long v1Id = -1;
        int maxVer = 0;
        for (JsonNode v : versionsBefore) {
            maxVer = Math.max(maxVer, v.get("versionNumber").asInt());
            if (v.get("versionNumber").asInt() == 1) v1Id = v.get("id").asLong();
        }
        assertThat(v1Id).isGreaterThan(0);
        mvc.perform(post("/api/v1/rules/versions/" + v1Id + "/rollback").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("reason", "回滚至初始基线 v1"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.versionNumber").value(maxVer + 1))
            .andExpect(jsonPath("$.sourceVersionNumber").value(1));
    }

    @Test
    void extendedFeatures_sessionManagementAuditOverviewAndPngTaskSubmission() throws Exception {
        String aliceWeb = login("alice", "Meta@123456", "WEB").get("accessToken").asText();
        String aliceDesktop = login("alice", "Meta@123456", "DESKTOP").get("accessToken").asText();
        String bobWeb = login("bob", "Meta@123456", "WEB").get("accessToken").asText();
        String adminWeb = login("admin", "Admin@123456", "WEB").get("accessToken").asText();
        String auditorWeb = login("auditor", "Meta@123456", "WEB").get("accessToken").asText();

        // 1. Active sessions list shows >= 2 sessions for alice and marks current
        JsonNode sessions = om.readTree(mvc.perform(get("/api/v1/auth/sessions").header("Authorization", "Bearer " + aliceWeb))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sessions.size()).isGreaterThanOrEqualTo(2);
        String aliceOtherSid = null;
        for (JsonNode s : sessions) {
            if (!s.get("current").asBoolean()) {
                aliceOtherSid = s.get("id").asText();
                break;
            }
        }
        assertThat(aliceOtherSid).isNotBlank();

        // Bob cannot revoke Alice's session -> 404
        mvc.perform(delete("/api/v1/auth/sessions/" + aliceOtherSid).header("Authorization", "Bearer " + bobWeb))
            .andExpect(status().isNotFound());

        // Alice revokes other sessions -> desktop token immediately 401, web token stays 200
        mvc.perform(delete("/api/v1/auth/sessions/others").header("Authorization", "Bearer " + aliceWeb))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.revokedCount").isNumber());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + aliceDesktop))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + aliceWeb))
            .andExpect(status().isOk());

        // 2. Audit security overview strictly auditor-only
        mvc.perform(get("/api/v1/audit/overview").header("Authorization", "Bearer " + adminWeb))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit/overview").header("Authorization", "Bearer " + aliceWeb))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit/overview").header("Authorization", "Bearer " + auditorWeb))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalEvents").isNumber())
            .andExpect(jsonPath("$.authDeniedCount").isNumber());

        // 3. PNG task submission accepted by strict whitelist
        Instant now = Instant.now();
        mvc.perform(post("/api/v1/tasks").header("Authorization", "Bearer " + aliceWeb)
                .header("X-MetaTrace-Client", "WEB")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                    "taskUuid", UUID.randomUUID().toString(),
                    "ruleVersionNumber", 1,
                    "startedAt", now.minusSeconds(5).toString(),
                    "completedAt", now.toString(),
                    "summaryItems", List.of(Map.of(
                        "fileFormat", "PNG", "detectStatus", "SCANNED", "cleanOutcome", "CLEANED",
                        "riskBefore", "MEDIUM", "riskAfter", "NONE", "fileCount", 1
                    )),
                    "fieldStats", List.of(Map.of(
                        "fieldKey", "author", "fieldLabel", "作者", "hitCount", 1, "cleanedCount", 1, "residualCount", 0
                    ))
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.summary.primaryFormat").value("PNG"));
    }
}
