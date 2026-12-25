package com.supportdesk.guide.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.guide.service.ScheduledPublishJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E7-S6 and S7 against the real database: decisions, publish, the scheduled job, live updates and rollback. */
@SpringBootTest
@AutoConfigureMockMvc
class GuideDecisionIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ScheduledPublishJob publishJob;

    @Test
    void approveNow_publishesRetiresTheOldLiveVersionAndMovesTheRules_runsStayOnTheirVersion() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        String reviewer = bearer(Role.REVIEWER);
        long guideId = createGuide(admin, "ERR_DECISION_OLD");
        try {
            submit(guideId, 1, admin);
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_NOW"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("LIVE"))
                    .andExpect(jsonPath("$.retiredVersion").doesNotExist())
                    .andExpect(jsonPath("$.publishedAt").exists());

            // An agent's run on v1, from before v2 goes live.
            long v1 = versionId(guideId, 1);
            long runId = startRun(v1);

            perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null).andExpect(status().isCreated());
            perform(put("/api/admin/guides/" + guideId + "/versions/2"), admin, Map.of("tree", tree(),
                    "matchRules", rules("ERR_DECISION_NEW"))).andExpect(status().isOk());
            submit(guideId, 2, admin);
            decide(guideId, 2, reviewer, Map.of("decision", "APPROVE_NOW", "note", "Looks right."))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("LIVE"))
                    .andExpect(jsonPath("$.retiredVersion").value(1))
                    .andExpect(jsonPath("$.reviewNote").value("Looks right."));

            assertThat(state(guideId, 1)).isEqualTo("RETIRED");
            assertThat(state(guideId, 2)).isEqualTo("LIVE");
            // Agents are matched by v2's rules now; v1 keeps its own for a rollback.
            assertThat(jdbc.queryForList("SELECT error_code FROM guide_error_codes WHERE guide_id = ?", String.class,
                    guideId)).containsExactly("ERR_DECISION_NEW");
            assertThat(jdbc.queryForObject("SELECT match_rules::text FROM guide_versions WHERE guide_id = ? "
                    + "AND version_number = 1", String.class, guideId)).contains("ERR_DECISION_OLD");
            assertThat(jdbc.queryForObject("SELECT guide_version_id FROM troubleshooting_sessions WHERE id = ?",
                    Long.class, runId)).isEqualTo(v1);
            assertThat(audits("GUIDE_PUBLISHED", guideId)).isEqualTo(2);
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void sendBack_needsANote_andReturnsTheVersionToTheAuthorAsADraft() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        String reviewer = bearer(Role.REVIEWER);
        long guideId = createGuide(admin, "ERR_DECISION_BACK");
        try {
            submit(guideId, 1, admin);
            decide(guideId, 1, reviewer, Map.of("decision", "SEND_BACK", "note", "  "))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REVIEW_NOTE_REQUIRED"));

            decide(guideId, 1, reviewer, Map.of("decision", "SEND_BACK", "note", "Ask about Wi-Fi first."))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("DRAFT"))
                    .andExpect(jsonPath("$.reviewNote").value("Ask about Wi-Fi first."));
            assertThat(audits("GUIDE_SENT_BACK", guideId)).isEqualTo(1);

            // The author reads the note, can edit and submit it again; a decision on a DRAFT is refused.
            perform(put("/api/admin/guides/" + guideId + "/versions/1"), admin, Map.of("tree", tree()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reviewNote").value("Ask about Wi-Fi first."))
                    .andExpect(jsonPath("$.reviewedBy").isNotEmpty());
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_NOW"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("GUIDE_NOT_IN_REVIEW"));
        } finally {
            retireAll(guideId);
        }
    }

    /** Reviewer A reads v1, Reviewer B sends it back, the author changes and resubmits it: A must not approve it unseen. */
    @Test
    void approvingAVersionThatWasResubmittedSinceItWasRead_isRefused() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        String reviewer = bearer(Role.REVIEWER);
        long guideId = createGuide(admin, "ERR_DECISION_STALE");
        try {
            submit(guideId, 1, admin);
            String read = submittedAt(guideId, reviewer);
            decide(guideId, 1, reviewer, Map.of("decision", "SEND_BACK", "note", "Change it.")).andExpect(status().isOk());
            submit(guideId, 1, admin);

            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_NOW", "submittedAt", read))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DATA_CONFLICT"));
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_NOW", "submittedAt", submittedAt(guideId, reviewer)))
                    .andExpect(status().isOk());
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void approveScheduled_needsAFutureTime_canBeSentBack_andTheJobPublishesItOnlyWhenDue() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        User reviewerUser = user(Role.REVIEWER);
        String reviewer = bearer(reviewerUser);
        long guideId = createGuide(admin, "ERR_DECISION_LATER");
        try {
            submit(guideId, 1, admin);
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_SCHEDULED"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_SCHEDULED",
                    "publishAt", Instant.now().minus(1, ChronoUnit.MINUTES).toString()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

            String at = Instant.now().plus(1, ChronoUnit.HOURS).toString();
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_SCHEDULED", "publishAt", at,
                    "note", "After the morning peak."))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("SCHEDULED"))
                    .andExpect(jsonPath("$.publishAt").exists());
            assertThat(audits("GUIDE_SCHEDULED", guideId)).isEqualTo(1);

            publishJob.runOnce();
            assertThat(state(guideId, 1)).isEqualTo("SCHEDULED");   // not due yet

            // A Reviewer can pull a scheduled version back before it goes live; the job then leaves it alone.
            decide(guideId, 1, reviewer, Map.of("decision", "SEND_BACK", "note", "Wrong day."))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DRAFT"));
            assertThat(jdbc.queryForObject("SELECT publish_at FROM guide_versions WHERE guide_id = ? "
                    + "AND version_number = 1", Instant.class, guideId)).isNull();
            publishJob.runOnce();
            assertThat(state(guideId, 1)).isEqualTo("DRAFT");
            submit(guideId, 1, admin);
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_SCHEDULED", "publishAt", at,
                    "note", "After the morning peak.")).andExpect(status().isOk());

            jdbc.update("UPDATE guide_versions SET publish_at = now() - interval '1 minute' WHERE guide_id = ?", guideId);
            publishJob.runOnce();
            assertThat(state(guideId, 1)).isEqualTo("LIVE");
            assertThat(audits("GUIDE_PUBLISHED", guideId)).isEqualTo(1);
            // The job publishes with no user: the audit row still names who approved it and why.
            assertThat(jdbc.queryForObject("SELECT after_state FROM audit_logs WHERE action = 'GUIDE_PUBLISHED' "
                    + "AND entity_id = ?", String.class, String.valueOf(guideId)))
                    .contains("\"approvedBy\":\"" + reviewerUser.getUsername() + "\"")
                    .contains("After the morning peak.");
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void approvingYourOwnVersion_isRefusedAndTheAttemptStaysInTheAuditLog() throws Exception
    {
        User author = user(Role.GUIDE_ADMIN);
        long guideId = createGuide(bearer(author), "ERR_DECISION_SELF");
        try {
            submit(guideId, 1, bearer(author));
            // Roles are one per user: the author has since become a Reviewer.
            jdbc.update("UPDATE users SET role = 'REVIEWER' WHERE id = ?", author.getId());
            String sameUser = bearer(userRepository.findById(author.getId()).orElseThrow());

            decide(guideId, 1, sameUser, Map.of("decision", "APPROVE_NOW"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("SELF_APPROVAL_BLOCKED"));
            assertThat(state(guideId, 1)).isEqualTo("IN_REVIEW");
            assertThat(audits("GUIDE_SELF_APPROVAL_BLOCKED", guideId)).isEqualTo(1);

            // Another Reviewer can.
            decide(guideId, 1, bearer(Role.REVIEWER), Map.of("decision", "APPROVE_NOW")).andExpect(status().isOk());
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void approve_isRefusedWhileTheVersionHasProblems() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        long guideId = createGuide(admin, "ERR_DECISION_BROKEN");
        try {
            submit(guideId, 1, admin);
            // A step nothing leads to, slipped in after submit.
            jdbc.update("UPDATE guide_versions SET tree = jsonb_set(tree, '{steps,orphan}', "
                    + "'{\"question\": \"Orphan?\", \"answers\": [{\"key\": \"a\", \"label\": \"A\", \"outcome\": \"fixed\"}]}') "
                    + "WHERE guide_id = ?", guideId);

            decide(guideId, 1, bearer(Role.REVIEWER), Map.of("decision", "APPROVE_NOW"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("GUIDE_HAS_PROBLEMS"))
                    .andExpect(jsonPath("$.problems[0].type").value("UNREACHABLE"));
            decide(guideId, 1, bearer(Role.REVIEWER), Map.of("decision", "APPROVE_SCHEDULED",
                    "publishAt", Instant.now().plus(1, ChronoUnit.HOURS).toString()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("GUIDE_HAS_PROBLEMS"));
            assertThat(state(guideId, 1)).isEqualTo("IN_REVIEW");
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void theJob_publishesTheOtherDueVersions_whenOneFails() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        String reviewer = bearer(Role.REVIEWER);
        long broken = createGuide(admin, "ERR_DECISION_JOB_A");
        long fine = createGuide(admin, "ERR_DECISION_JOB_B");
        try {
            String at = Instant.now().plus(1, ChronoUnit.HOURS).toString();
            for (long guideId : new long[] {broken, fine}) {
                submit(guideId, 1, admin);
                decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_SCHEDULED", "publishAt", at))
                        .andExpect(status().isOk());
            }
            // The broken one is due first and names a category that does not exist, so its publish fails.
            jdbc.update("UPDATE guide_versions SET match_rules = jsonb_set(match_rules, '{categoryCode}', "
                    + "'\"NO_SUCH_CATEGORY\"'), publish_at = now() - interval '2 minutes' WHERE guide_id = ?", broken);
            jdbc.update("UPDATE guide_versions SET publish_at = now() - interval '1 minute' WHERE guide_id = ?", fine);

            publishJob.runOnce();
            assertThat(state(broken, 1)).isEqualTo("SCHEDULED");   // left for the next run
            assertThat(state(fine, 1)).isEqualTo("LIVE");
        } finally {
            retireAll(broken);
            retireAll(fine);
        }
    }

    @Test
    void rollback_copiesARetiredVersionIntoANewDraftWithItsRules() throws Exception
    {
        String admin = bearer(Role.GUIDE_ADMIN);
        String reviewer = bearer(Role.REVIEWER);
        long guideId = createGuide(admin, "ERR_ROLLBACK_OLD");
        try {
            submit(guideId, 1, admin);
            decide(guideId, 1, reviewer, Map.of("decision", "APPROVE_NOW")).andExpect(status().isOk());
            perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null).andExpect(status().isCreated());
            perform(put("/api/admin/guides/" + guideId + "/versions/2"), admin, Map.of("tree", tree(),
                    "matchRules", rules("ERR_ROLLBACK_NEW"))).andExpect(status().isOk());
            submit(guideId, 2, admin);
            decide(guideId, 2, reviewer, Map.of("decision", "APPROVE_NOW")).andExpect(status().isOk());

            perform(post("/api/admin/guides/" + guideId + "/versions/2/rollback"), admin, null)
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_NOT_RETIRED"));

            perform(post("/api/admin/guides/" + guideId + "/versions/1/rollback"), admin, null)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.versionNumber").value(3))
                    .andExpect(jsonPath("$.state").value("DRAFT"))
                    .andExpect(jsonPath("$.basedOnVersion").value(1))
                    .andExpect(jsonPath("$.matchRules.errorCodes[0]").value("ERR_ROLLBACK_OLD"));
            assertThat(audits("GUIDE_ROLLED_BACK", guideId)).isEqualTo(1);
            assertThat(state(guideId, 2)).isEqualTo("LIVE");   // agents see nothing until v3 is reviewed

            perform(post("/api/admin/guides/" + guideId + "/versions/1/rollback"), admin, null)
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_DRAFT_ALREADY_OPEN"));
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void agentsScreens_hearAboutAPublishOnTheNotificationStream() throws Exception
    {
        MvcResult stream = mockMvc.perform(get("/api/notifications/stream")
                        .header(HttpHeaders.AUTHORIZATION, bearer(Role.AGENT)))
                .andExpect(request().asyncStarted())
                .andReturn();

        String admin = bearer(Role.GUIDE_ADMIN);
        long guideId = createGuide(admin, "ERR_DECISION_SSE");
        try {
            submit(guideId, 1, admin);
            decide(guideId, 1, bearer(Role.REVIEWER), Map.of("decision", "APPROVE_NOW")).andExpect(status().isOk());

            String events = stream.getResponse().getContentAsString();
            assertThat(events).contains("event:guide-updated").contains("\"guideId\":" + guideId)
                    .contains("\"versionNumber\":1");
        } finally {
            retireAll(guideId);
        }
    }

    @Test
    void roles_onlyAReviewerDecides_onlyAGuideAdminRollsBack() throws Exception
    {
        decide(1L, 1, bearer(Role.GUIDE_ADMIN), Map.of("decision", "APPROVE_NOW")).andExpect(status().isForbidden());
        decide(1L, 1, bearer(Role.AGENT), Map.of("decision", "APPROVE_NOW")).andExpect(status().isForbidden());
        perform(post("/api/admin/guides/1/versions/1/rollback"), bearer(Role.REVIEWER), null)
                .andExpect(status().isForbidden());
    }

    // ---- helpers ----

    /** The submittedAt the diff screen shows. */
    private String submittedAt(long guideId, String reviewer) throws Exception
    {
        String diff = perform(get("/api/review/guides/" + guideId + "/versions/1/diff"), reviewer, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.<List<String>>read(diff, "$..submittedAt").get(0);
    }

    private ResultActions decide(long guideId, int version, String token, Map<String, Object> body) throws Exception
    {
        return perform(post("/api/review/guides/" + guideId + "/versions/" + version + "/decision"), token, body);
    }

    private void submit(long guideId, int version, String adminToken) throws Exception
    {
        perform(post("/api/admin/guides/" + guideId + "/versions/" + version + "/submit"), adminToken,
                Map.of("reason", "Decision test.")).andExpect(status().isOk());
    }

    private long createGuide(String adminToken, String errorCode) throws Exception
    {
        String body = perform(post("/api/admin/guides"), adminToken, Map.of(
                "title", "Decision test " + UUID.randomUUID(),
                "matchRules", rules(errorCode),
                "tree", tree()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.guideId")).longValue();
    }

    private static Map<String, Object> rules(String errorCode)
    {
        return Map.of("categoryCode", "LOGIN_FAILED", "platforms", List.of("MOBILE"), "errorCodes", List.of(errorCode));
    }

    private long startRun(long versionId)
    {
        long ticketId = jdbc.queryForObject("SELECT min(id) FROM tickets", Long.class);
        long userId = user(Role.AGENT).getId();
        return jdbc.queryForObject("INSERT INTO troubleshooting_sessions (ticket_id, guide_version_id, started_by_id, "
                + "started_at, completed_at, outcome_key, outcome_type, created_at, updated_at) "
                + "VALUES (?, ?, ?, now(), now(), 'fixed', 'RESOLVED', now(), now()) RETURNING id",
                Long.class, ticketId, versionId, userId);
    }

    private long versionId(long guideId, int version)
    {
        return jdbc.queryForObject("SELECT id FROM guide_versions WHERE guide_id = ? AND version_number = ?",
                Long.class, guideId, version);
    }

    private String state(long guideId, int version)
    {
        return jdbc.queryForObject("SELECT state FROM guide_versions WHERE guide_id = ? AND version_number = ?",
                String.class, guideId, version);
    }

    private int audits(String action, long guideId)
    {
        return jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = ? AND entity = 'GUIDE' "
                + "AND entity_id = ?", Integer.class, action, String.valueOf(guideId));
    }

    /** A LIVE test guide would be recommended to other tests' tickets. */
    private void retireAll(long guideId)
    {
        jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ?", guideId);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, Object body) throws Exception
    {
        request.header(HttpHeaders.AUTHORIZATION, token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        return mockMvc.perform(request);
    }

    /** q1 → (yes) q2 → fixed / escalate; q1 → (no) update. */
    private static Map<String, Object> tree()
    {
        Map<String, Object> q1 = new LinkedHashMap<>();
        q1.put("question", "Is the app on the latest version?");
        q1.put("answers", new ArrayList<>(List.of(
                Map.of("key", "yes", "label", "Yes", "next", "q2"),
                Map.of("key", "no", "label", "No", "outcome", "update"))));
        Map<String, Object> q2 = new LinkedHashMap<>();
        q2.put("question", "Did restarting the app help?");
        q2.put("answers", new ArrayList<>(List.of(
                Map.of("key", "yes", "label", "Yes", "outcome", "fixed"),
                Map.of("key", "no", "label", "No", "outcome", "escalate"))));
        Map<String, Object> steps = new LinkedHashMap<>();
        steps.put("q1", q1);
        steps.put("q2", q2);
        Map<String, Object> outcomes = new HashMap<>();
        outcomes.put("update", Map.of("type", "FOLLOW_UP", "result", "Asked to update", "customerScript", "Please update the app."));
        outcomes.put("fixed", Map.of("type", "RESOLVED", "result", "Restart fixed it", "customerScript", "Glad it works now."));
        outcomes.put("escalate", Map.of("type", "ESCALATE", "result", "Still failing", "customerScript", "We are passing this on."));
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("start", "q1");
        tree.put("steps", steps);
        tree.put("outcomes", outcomes);
        return tree;
    }

    private User user(Role role)
    {
        String username = TestUsernames.unique(role.name().toLowerCase().replace("_", ""));
        String mobile = String.format("+2097%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "Guide Decision Test",
                username + "@test.local", mobile, role));
    }

    private String bearer(Role role)
    {
        return bearer(user(role));
    }

    private String bearer(User user)
    {
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
