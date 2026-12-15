package com.supportdesk.guide.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E7-S5 against the real database: the seeded IN_REVIEW guide, and a guide each test builds itself. */
@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class GuideReviewIntegrationTest
{
    // From the local seed: live v1, and v3 IN_REVIEW that rewords the first step and adds a "blocked" step.
    private static final String SEEDED = "Payment declined by issuer";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void queue_listsTheSeededVersionWithItsReasonAndChangeCount() throws Exception
    {
        String body = mockMvc.perform(get("/api/review/guides").header(HttpHeaders.AUTHORIZATION, bearer(Role.REVIEWER)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<Map<String, Object>> queue = JsonPath.read(body, "$");
        Map<String, Object> seeded = queue.stream().filter(item -> SEEDED.equals(item.get("title"))).findFirst()
                .orElseThrow(() -> new AssertionError("The review queue does not list the seeded guide."));
        assertThat(seeded.get("versionNumber")).isEqualTo(3);
        assertThat(seeded.get("liveVersion")).isEqualTo(1);
        assertThat((String) seeded.get("changeReason")).startsWith("Reword the first question");
        assertThat(seeded.get("changeCount")).isEqualTo(5);
        assertThat(seeded.get("checkThisCount")).isEqualTo(0);
    }

    @Test
    void diff_ofTheSeededVersion_listsTheTypedChangesInReadingOrder() throws Exception
    {
        long guideId = jdbc.queryForObject("SELECT id FROM guides WHERE title = ?", Long.class, SEEDED);

        diff(guideId, 3, "CHANGES", bearer(Role.REVIEWER)).andExpect(status().isOk())
                .andExpect(jsonPath("$.header.title").value(SEEDED))
                .andExpect(jsonPath("$.header.state").value("IN_REVIEW"))
                .andExpect(jsonPath("$.header.liveVersion").value(1))
                .andExpect(jsonPath("$.header.changeCount").value(5))
                .andExpect(jsonPath("$.header.changeReason").exists())
                .andExpect(jsonPath("$.header.unreachableSteps", hasSize(0)))
                .andExpect(jsonPath("$.header.scope.proposedMatchRules.categoryCode").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.header.scope.matchRulesChanged").value(false))
                .andExpect(jsonPath("$.changes[*].type",
                        contains("STEP_REWORDED", "ROUTE_REMOVED", "ROUTE_ADDED", "STEP_ADDED", "OUTCOME_ADDED")))
                .andExpect(jsonPath("$.changes[0].stepKey").value("declined"))
                .andExpect(jsonPath("$.changes[1].before").value("outcome 'escalate-payments' (ESCALATE)"))
                .andExpect(jsonPath("$.changes[2].after").value("step 'blocked'"))
                .andExpect(jsonPath("$.changes[3].stepKey").value("blocked"))
                .andExpect(jsonPath("$.changes[4].outcomeKey").value("unblock"))
                .andExpect(jsonPath("$.steps").value(nullValue()));
    }

    @Test
    void diff_wholeView_putsEveryStepAndOutcomeSideBySide() throws Exception
    {
        long guideId = jdbc.queryForObject("SELECT id FROM guides WHERE title = ?", Long.class, SEEDED);

        diff(guideId, 3, "WHOLE", bearer(Role.REVIEWER)).andExpect(status().isOk())
                .andExpect(jsonPath("$.view").value("WHOLE"))
                .andExpect(jsonPath("$.liveStart").value("declined"))
                .andExpect(jsonPath("$.proposedStart").value("declined"))
                .andExpect(jsonPath("$.steps[*].key", contains("declined", "balance", "blocked")))
                .andExpect(jsonPath("$.steps[*].status", contains("CHANGED", "CHANGED", "ADDED")))
                .andExpect(jsonPath("$.steps[2].live").value(nullValue()))
                .andExpect(jsonPath("$.steps[2].proposed.question").exists())
                .andExpect(jsonPath("$.outcomes[?(@.key == 'unblock')].status").value(hasItem("ADDED")))
                .andExpect(jsonPath("$.outcomes[?(@.key == 'retry')].status").value(hasItem("UNCHANGED")));
    }

    @Test
    void diff_flagsAnOutcomeTypeChangeWithItsRecentRuns_andMarksUnreachableSteps() throws Exception
    {
        User admin = user(Role.GUIDE_ADMIN);
        String adminToken = bearer(admin);
        long guideId = createGuide(adminToken);
        jdbc.update("UPDATE guide_versions SET state = 'LIVE', published_at = now() WHERE guide_id = ?", guideId);
        try {
            long liveVersionId = jdbc.queryForObject(
                    "SELECT id FROM guide_versions WHERE guide_id = ? AND version_number = 1", Long.class, guideId);
            run(liveVersionId, admin.getId(), "fixed", "RESOLVED", "now() - interval '2 days'");
            run(liveVersionId, admin.getId(), "fixed", "RESOLVED", "now() - interval '10 days'");
            run(liveVersionId, admin.getId(), "fixed", "RESOLVED", "now() - interval '40 days'");   // too old

            perform(post("/api/admin/guides/" + guideId + "/drafts"), adminToken, null).andExpect(status().isCreated());
            Map<String, Object> proposed = tree();
            ((Map<String, Object>) proposed.get("outcomes")).put("fixed",
                    Map.of("type", "ESCALATE", "result", "Restart fixed it", "customerScript", "Glad it works now."));
            ((Map<String, Object>) proposed.get("steps")).put("q9", Map.of("question", "Loose step?",
                    "answers", List.of(Map.of("key", "ok", "label", "OK", "outcome", "fixed"))));
            perform(put("/api/admin/guides/" + guideId + "/versions/2"), adminToken, Map.of("tree", proposed))
                    .andExpect(status().isOk());
            // Submit refuses an unreachable step; put the draft in review by hand to see how the diff marks it.
            jdbc.update("UPDATE guide_versions SET state = 'IN_REVIEW', submitted_at = now(), change_reason = 'test' "
                    + "WHERE guide_id = ? AND version_number = 2", guideId);

            diff(guideId, 2, "CHANGES", bearer(Role.REVIEWER)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.header.checkThisCount").value(1))
                    .andExpect(jsonPath("$.header.unreachableSteps", contains("q9")))
                    .andExpect(jsonPath("$.header.scope.runsLast30Days").value(2))
                    .andExpect(jsonPath("$.changes[?(@.type == 'STEP_ADDED')].stepKey").value(hasItem("q9")))
                    .andExpect(jsonPath("$.changes[?(@.type == 'STEP_ADDED')].unreachable").value(hasItem(true)))
                    .andExpect(jsonPath("$.changes[?(@.type == 'OUTCOME_CHANGED')].outcomeKey").value(hasItem("fixed")))
                    .andExpect(jsonPath("$.changes[?(@.type == 'OUTCOME_CHANGED')].checkThis").value(hasItem(true)))
                    .andExpect(jsonPath("$.changes[?(@.type == 'OUTCOME_CHANGED')].runsEndingHere").value(hasItem(2)));

            diff(guideId, 2, "WHOLE", bearer(Role.REVIEWER)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.steps[?(@.key == 'q9')].unreachable").value(hasItem(true)))
                    .andExpect(jsonPath("$.outcomes[?(@.key == 'fixed')].checkThis").value(hasItem(true)))
                    .andExpect(jsonPath("$.outcomes[?(@.key == 'fixed')].runsEndingHere").value(hasItem(2)));
        } finally {
            // Leave nothing that agents' recommendations or the review queue of other tests would pick up.
            jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ?", guideId);
        }
    }

    @Test
    void diff_ofAGuideNeverPublished_isAllNewStepsAndOutcomes() throws Exception
    {
        String adminToken = bearer(user(Role.GUIDE_ADMIN));
        long guideId = createGuide(adminToken);
        try {
            diff(guideId, 1, "CHANGES", bearer(Role.REVIEWER)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.header.liveVersion").value(nullValue()))
                    .andExpect(jsonPath("$.header.scope.liveMatchRules").value(nullValue()))
                    .andExpect(jsonPath("$.changes[*].type", contains("STEP_ADDED", "STEP_ADDED",
                            "OUTCOME_ADDED", "OUTCOME_ADDED", "OUTCOME_ADDED")));
        } finally {
            jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ?", guideId);
        }
    }

    @Test
    void reviewIsForReviewersOnly_andErrorsAreClear() throws Exception
    {
        long guideId = jdbc.queryForObject("SELECT id FROM guides WHERE title = ?", Long.class, SEEDED);

        mockMvc.perform(get("/api/review/guides").header(HttpHeaders.AUTHORIZATION, bearer(Role.GUIDE_ADMIN)))
                .andExpect(status().isForbidden());
        diff(guideId, 3, "CHANGES", bearer(Role.AGENT)).andExpect(status().isForbidden());
        diff(guideId, 99, "CHANGES", bearer(Role.REVIEWER)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GUIDE_VERSION_NOT_FOUND"));
        diff(guideId, 3, "SIDEWAYS", bearer(Role.REVIEWER)).andExpect(status().isBadRequest());
    }

    @Test
    void endToEnd_adminEditsAndSubmits_reviewerSeesEveryChangeAndPublishes() throws Exception
    {
        User admin = user(Role.GUIDE_ADMIN);
        String adminToken = bearer(admin);
        String reviewer = bearer(Role.REVIEWER);
        long guideId = createGuide(adminToken);
        jdbc.update("UPDATE guide_versions SET state = 'LIVE', published_at = now() WHERE guide_id = ?", guideId);
        try {
            // Member 2: a draft from the live version, edited and submitted through the API.
            perform(post("/api/admin/guides/" + guideId + "/drafts"), adminToken, null)
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(2));
            Map<String, Object> edited = tree();
            Map<String, Object> steps = (Map<String, Object>) edited.get("steps");
            ((Map<String, Object>) steps.get("q1")).put("question", "Which app version is installed?");
            ((Map<String, Object>) steps.get("q2")).put("answers", List.of(
                    Map.of("key", "yes", "label", "Yes", "outcome", "fixed"),
                    Map.of("key", "no", "label", "No", "next", "q3")));
            steps.put("q3", Map.of("question", "Does it fail on Wi-Fi and mobile data?",
                    "answers", List.of(Map.of("key", "both", "label", "Both", "outcome", "escalate"),
                            Map.of("key", "one", "label", "Only one", "outcome", "update"))));
            ((Map<String, Object>) edited.get("outcomes")).put("update",
                    Map.of("type", "RESOLVED", "result", "Asked to update", "customerScript", "Please update the app."));
            perform(put("/api/admin/guides/" + guideId + "/versions/2"), adminToken, Map.of("tree", edited))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.problems", hasSize(0)));
            perform(post("/api/admin/guides/" + guideId + "/versions/2/submit"), adminToken,
                    Map.of("reason", "Ask about the network before escalating."))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("IN_REVIEW"));

            // Member 3: the Reviewer finds it in the queue and reads every typed change.
            String queue = mockMvc.perform(get("/api/review/guides").header(HttpHeaders.AUTHORIZATION, reviewer))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            List<Map<String, Object>> mine = JsonPath.read(queue, "$[?(@.guideId == " + guideId + ")]");
            assertThat(mine).hasSize(1);
            assertThat(mine.get(0).get("author")).isEqualTo(admin.getUsername());
            assertThat(mine.get(0).get("changeCount")).isEqualTo(5);
            assertThat(mine.get(0).get("checkThisCount")).isEqualTo(1);

            diff(guideId, 2, "CHANGES", reviewer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.header.author").value(admin.getUsername()))
                    .andExpect(jsonPath("$.header.changeReason").value("Ask about the network before escalating."))
                    .andExpect(jsonPath("$.changes[*].type", contains(
                            "STEP_REWORDED", "ROUTE_REMOVED", "ROUTE_ADDED", "STEP_ADDED", "OUTCOME_CHANGED")))
                    .andExpect(jsonPath("$.changes[2].message").value(
                            "New route: answer 'no' on step 'q2' now leads to step 'q3'."))
                    .andExpect(jsonPath("$.changes[4].outcomeKey").value("update"))
                    .andExpect(jsonPath("$.changes[4].checkThis").value(true))
                    .andExpect(jsonPath("$.changes[4].message", org.hamcrest.Matchers.containsString("Check this one")));

            // Preview (Member 2) works on the version under review, for the Reviewer too.
            perform(post("/api/library/guides/" + guideId + "/versions/2/preview"), reviewer,
                    Map.of("answers", List.of("yes", "no")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.step.key").value("q3"));

            // Member 4: the Reviewer approves; v2 goes live, v1 is retired, and the queue no longer lists it.
            perform(post("/api/review/guides/" + guideId + "/versions/2/decision"), reviewer,
                    Map.of("decision", "APPROVE_NOW"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("LIVE"))
                    .andExpect(jsonPath("$.retiredVersion").value(1));
            assertThat(jdbc.queryForList("SELECT state FROM guide_versions WHERE guide_id = ? ORDER BY version_number",
                    String.class, guideId)).containsExactly("RETIRED", "LIVE");
            String after = mockMvc.perform(get("/api/review/guides").header(HttpHeaders.AUTHORIZATION, reviewer))
                    .andReturn().getResponse().getContentAsString();
            assertThat((List<?>) JsonPath.read(after, "$[?(@.guideId == " + guideId + ")]")).isEmpty();
        } finally {
            jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ?", guideId);
        }
    }

    // ---- helpers ----

    private ResultActions diff(long guideId, int version, String view, String token) throws Exception
    {
        return mockMvc.perform(get("/api/review/guides/" + guideId + "/versions/" + version + "/diff")
                .param("view", view).header(HttpHeaders.AUTHORIZATION, token));
    }

    private long createGuide(String adminToken) throws Exception
    {
        String body = perform(post("/api/admin/guides"), adminToken, Map.of(
                "title", "Review test " + UUID.randomUUID(),
                "matchRules", Map.of("categoryCode", "LOGIN_FAILED", "platforms", List.of("MOBILE"),
                        "errorCodes", List.of("ERR_REVIEW_TEST")),
                "tree", tree()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.guideId")).longValue();
    }

    /** A completed run of the given version that ended at an outcome at the given time. */
    private void run(long versionId, long userId, String outcomeKey, String outcomeType, String whenSql)
    {
        long ticketId = jdbc.queryForObject("SELECT min(id) FROM tickets", Long.class);
        jdbc.update("INSERT INTO troubleshooting_sessions (ticket_id, guide_version_id, started_by_id, started_at, "
                + "completed_at, outcome_key, outcome_type, created_at, updated_at) "
                + "VALUES (?, ?, ?, " + whenSql + ", " + whenSql + ", ?, ?, now(), now())",
                ticketId, versionId, userId, outcomeKey, outcomeType);
    }

    private ResultActions perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                                  String token, Object body) throws Exception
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
        Map<String, Object> outcomes = new LinkedHashMap<>();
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
        String mobile = String.format("+2096%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "Guide Review Test",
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
