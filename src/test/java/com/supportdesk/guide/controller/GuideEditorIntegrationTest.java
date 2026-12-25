package com.supportdesk.guide.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E7-S2 (editor) and E7-S4 (preview) against the real database. Each test makes its own guide. */
@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class GuideEditorIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private String admin;
    private String adminName;

    @BeforeEach
    void signIn()
    {
        User user = user(Role.GUIDE_ADMIN);
        adminName = user.getUsername();
        admin = bearer(user);
    }

    // ---- S2: new guide, save, submit ----

    @Test
    void newGuide_startsAsDraftV1_withItsRulesAndAnAuditRow() throws Exception
    {
        String title = title();
        String body = createGuide(title, tree()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionNumber").value(1))
                .andExpect(jsonPath("$.state").value("DRAFT"))
                .andExpect(jsonPath("$.basedOnVersion").doesNotExist())
                .andExpect(jsonPath("$.author").value(adminName))
                .andExpect(jsonPath("$.matchRules.categoryCode").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.matchRules.errorCodes[0]").value("ERR_AUTH_503"))
                .andExpect(jsonPath("$.tree.start").value("q1"))
                .andExpect(jsonPath("$.problems", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        long guideId = ((Number) JsonPath.read(body, "$.guideId")).longValue();

        assertThat(audits("GUIDE_DRAFT_CREATED", guideId)).isEqualTo(1);
        // Agents never see a guide that has only a draft.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM guide_versions WHERE guide_id = ? AND state = 'LIVE'",
                Long.class, guideId)).isZero();
    }

    @Test
    void newGuide_refusesATakenTitleAnUnknownCategoryAndABrokenTree() throws Exception
    {
        String title = title();
        createGuide(title, tree()).andExpect(status().isCreated());

        createGuide(title.toUpperCase(), tree()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GUIDE_TITLE_TAKEN"));
        perform(post("/api/admin/guides"), admin, Map.of("title", title(),
                "matchRules", Map.of("categoryCode", "NO_SUCH_CATEGORY", "platforms", List.of("MOBILE")),
                "tree", tree()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CATEGORY_NOT_FOUND"));
        Map<String, Object> noStart = tree();
        noStart.put("start", "nowhere");
        createGuide(title(), noStart).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("GUIDE_HAS_PROBLEMS"))
                .andExpect(jsonPath("$.problems[*].type", hasItem("MISSING_START")));
    }

    @Test
    void save_refusesALoopWithTheProblemList_andKeepsTheStoredTree() throws Exception
    {
        long guideId = newGuide();
        Map<String, Object> loop = tree();
        answers(loop, "q2").set(1, Map.of("key", "no", "label", "No", "next", "q1"));

        save(guideId, 1, loop).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("GUIDE_HAS_PROBLEMS"))
                .andExpect(jsonPath("$.problems[*].type", hasItem("LOOP")));

        perform(get("/api/admin/guides/" + guideId + "/versions/1"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tree.steps.q2.answers[1].outcome").value("escalate"));
    }

    @Test
    void save_storesAnUnreachableStep_butSubmitIsBlockedUntilItIsWiredIn() throws Exception
    {
        long guideId = newGuide();
        Map<String, Object> withLoose = tree();
        steps(withLoose).put("q3", step("Is the phone rooted?", "fixed"));

        save(guideId, 1, withLoose).andExpect(status().isOk())
                .andExpect(jsonPath("$.tree.steps.q3.question").value("Is the phone rooted?"))
                .andExpect(jsonPath("$.problems", hasSize(1)))
                .andExpect(jsonPath("$.problems[0].type").value("UNREACHABLE"))
                .andExpect(jsonPath("$.problems[0].stepKey").value("q3"));

        submit(guideId, 1, "New rooted-phone step").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("GUIDE_HAS_PROBLEMS"))
                .andExpect(jsonPath("$.problems[0].type").value("UNREACHABLE"));

        answers(withLoose, "q2").set(1, Map.of("key", "no", "label", "No", "next", "q3"));
        save(guideId, 1, withLoose).andExpect(status().isOk()).andExpect(jsonPath("$.problems", hasSize(0)));

        submit(guideId, 1, "  New rooted-phone step  ").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("IN_REVIEW"))
                .andExpect(jsonPath("$.changeReason").value("New rooted-phone step"))
                .andExpect(jsonPath("$.submittedAt").exists());
        assertThat(audits("GUIDE_SUBMITTED", guideId)).isEqualTo(1);

        // In review: no more edits, no second submit, no second draft.
        save(guideId, 1, withLoose).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_NOT_DRAFT"));
        submit(guideId, 1, "again").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_NOT_DRAFT"));
        perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_DRAFT_ALREADY_OPEN"));
    }

    @Test
    void submit_needsAReason() throws Exception
    {
        long guideId = newGuide();
        submit(guideId, 1, " ").andExpect(status().isBadRequest());
    }

    @Test
    void save_changesTheDraftsRulesButNeverTheGuidesOwn() throws Exception
    {
        long guideId = newGuide();
        perform(put("/api/admin/guides/" + guideId + "/versions/1"), admin, Map.of("tree", tree(),
                "matchRules", Map.of("categoryCode", "login_failed", "platforms", List.of("WEB"),
                        "errorCodes", List.of(" err_new_1 "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchRules.platforms[0]").value("WEB"))
                .andExpect(jsonPath("$.matchRules.errorCodes[0]").value("ERR_NEW_1"));

        // The guide row keeps the rules it was created with until Member 4 publishes the draft.
        assertThat(jdbc.queryForList("SELECT error_code FROM guide_error_codes WHERE guide_id = ?", String.class, guideId))
                .containsExactly("ERR_AUTH_503");
    }

    // ---- S2: new draft from LIVE ----

    @Test
    void newDraft_copiesLive_andLiveNeverChanges() throws Exception
    {
        long guideId = newGuide();
        publishByHand(guideId, 1);
        try {
            perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.versionNumber").value(2))
                    .andExpect(jsonPath("$.state").value("DRAFT"))
                    .andExpect(jsonPath("$.basedOnVersion").value(1))
                    .andExpect(jsonPath("$.tree.steps.q1.question").value("Is the app on the latest version?"))
                    .andExpect(jsonPath("$.matchRules.errorCodes[0]").value("ERR_AUTH_503"));

            Map<String, Object> edited = tree();
            ((Map<String, Object>) steps(edited).get("q1")).put("question", "Which app version is installed?");
            save(guideId, 2, edited).andExpect(status().isOk());

            perform(get("/api/admin/guides/" + guideId + "/versions/1"), admin, null)
                    .andExpect(jsonPath("$.state").value("LIVE"))
                    .andExpect(jsonPath("$.tree.steps.q1.question").value("Is the app on the latest version?"));
            save(guideId, 1, edited).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_NOT_DRAFT"));
            perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null)
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDE_DRAFT_ALREADY_OPEN"));
        } finally {
            // A LIVE test guide would be recommended to other tests' LOGIN_FAILED tickets; retire it.
            jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ? AND state = 'LIVE'", guideId);
        }
    }

    @Test
    void newDraft_needsALiveVersionAndAGuide() throws Exception
    {
        long guideId = newGuide();
        jdbc.update("UPDATE guide_versions SET state = 'RETIRED' WHERE guide_id = ?", guideId);

        perform(post("/api/admin/guides/" + guideId + "/drafts"), admin, null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("GUIDE_HAS_NO_LIVE_VERSION"));
        perform(post("/api/admin/guides/999999999/drafts"), admin, null).andExpect(status().isNotFound());
        perform(get("/api/admin/guides/" + guideId + "/versions/9"), admin, null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GUIDE_VERSION_NOT_FOUND"));
    }

    // ---- S2: match count ----

    @Test
    void matchCount_countsOpenTicketsByErrorCodeThenByCategory() throws Exception
    {
        long guideId = newGuide();   // LOGIN_FAILED on MOBILE, ERR_AUTH_503

        long byCode = jdbc.queryForObject("""
                SELECT count(*) FROM tickets t
                WHERE t.status NOT IN ('RESOLVED', 'CLOSED') AND t.platform = 'MOBILE'
                  AND t.error_code_from_category = false AND t.error_code = 'ERR_AUTH_503'""", Long.class);
        long byCategory = jdbc.queryForObject("""
                SELECT count(*) FROM tickets t JOIN ticket_categories c ON c.id = t.category_id
                WHERE t.status NOT IN ('RESOLVED', 'CLOSED') AND t.platform = 'MOBILE' AND c.code = 'LOGIN_FAILED'
                  AND NOT (t.error_code_from_category = false AND t.error_code IS NOT DISTINCT FROM 'ERR_AUTH_503')""", Long.class);

        perform(get("/api/admin/guides/" + guideId + "/versions/1/match-count"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.byErrorCode").value(byCode))
                .andExpect(jsonPath("$.byCategoryOnly").value(byCategory))
                .andExpect(jsonPath("$.openTickets").value(byCode + byCategory))
                .andExpect(jsonPath("$.matchRules.categoryName").exists());
    }

    @Test
    void matchCount_worksForAVersionWithNoErrorCodes() throws Exception
    {
        long guideId = newGuide();
        perform(put("/api/admin/guides/" + guideId + "/versions/1"), admin, Map.of("tree", tree(), "matchRules",
                Map.of("categoryCode", "LOGIN_FAILED", "platforms", List.of("MOBILE"), "errorCodes", List.of())))
                .andExpect(status().isOk());

        perform(get("/api/admin/guides/" + guideId + "/versions/1/match-count"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.byErrorCode").value(0));
    }

    // ---- S4: preview ----

    @Test
    void preview_walksADraftFromTheStartToAnOutcome_andSavesNothing() throws Exception
    {
        long guideId = newGuide();
        String reviewer = bearer(user(Role.REVIEWER));
        long runsBefore = jdbc.queryForObject("SELECT count(*) FROM troubleshooting_sessions", Long.class);

        preview(guideId, admin, List.of(), "ERR_AUTH_503").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DRAFT"))
                .andExpect(jsonPath("$.finished").value(false))
                .andExpect(jsonPath("$.step.key").value("q1"))
                .andExpect(jsonPath("$.step.answers", hasSize(2)))
                .andExpect(jsonPath("$.step.hint").value("Old app versions get ERR_AUTH_503."));

        preview(guideId, reviewer, List.of("yes"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.step.key").value("q2"))
                .andExpect(jsonPath("$.step.hint").doesNotExist())
                .andExpect(jsonPath("$.taken[0].answerLabel").value("Yes"));

        preview(guideId, reviewer, List.of("yes", "yes"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.finished").value(true))
                .andExpect(jsonPath("$.step").doesNotExist())
                .andExpect(jsonPath("$.outcome.key").value("fixed"))
                .andExpect(jsonPath("$.outcome.type").value("RESOLVED"))
                .andExpect(jsonPath("$.taken", hasSize(2)));

        preview(guideId, admin, List.of("maybe"), null).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_GUIDE_ROUTE"));
        preview(guideId, admin, List.of("no", "yes"), null).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_GUIDE_ROUTE"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM troubleshooting_sessions", Long.class)).isEqualTo(runsBefore);
    }

    // ---- roles ----

    @Test
    void onlyGuideAdminsEdit_andAgentsCannotPreview() throws Exception
    {
        long guideId = newGuide();
        String reviewer = bearer(user(Role.REVIEWER));
        String agent = bearer(user(Role.AGENT));

        perform(post("/api/admin/guides"), reviewer, Map.of("title", title(), "matchRules", rules(), "tree", tree()))
                .andExpect(status().isForbidden());
        perform(put("/api/admin/guides/" + guideId + "/versions/1"), reviewer, Map.of("tree", tree()))
                .andExpect(status().isForbidden());
        preview(guideId, agent, List.of(), null).andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private long newGuide() throws Exception
    {
        String body = createGuide(title(), tree()).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.guideId")).longValue();
    }

    /** Makes a version LIVE directly, so the editor tests need no Reviewer (GuideDecisionIntegrationTest covers publish). */
    private void publishByHand(long guideId, int version)
    {
        jdbc.update("UPDATE guide_versions SET state = 'LIVE', published_at = now() WHERE guide_id = ? AND version_number = ?",
                guideId, version);
    }

    /** E10-S4: Arabic is stored with the step, comes back in the editor and the preview, and blank means "none". */
    @Test
    void arabicTextIsSavedPerStepAndShownInThePreview() throws Exception
    {
        Map<String, Object> tree = tree();
        Map<String, Object> q1 = (Map<String, Object>) steps(tree).get("q1");
        q1.put("questionAr", "هل التطبيق محدث؟");
        q1.put("hints", List.of(Map.of("errorCode", "ERR_AUTH_503", "answerKey", "no", "text", "Old app.",
                "textAr", "إصدار قديم")));
        answers(tree, "q1").set(1, Map.of("key", "no", "label", "No", "labelAr", "لا", "outcome", "update"));
        ((Map<String, Object>) steps(tree).get("q2")).put("questionAr", "  ");
        tree.put("outcomes", Map.of(
                "update", Map.of("type", "FOLLOW_UP", "result", "Asked to update", "customerScript", "Please update.",
                        "resultAr", "طلب التحديث", "customerScriptAr", "يرجى تحديث التطبيق."),
                "fixed", Map.of("type", "RESOLVED", "result", "Fixed", "customerScript", "Glad it works."),
                "escalate", Map.of("type", "ESCALATE", "result", "Failing", "customerScript", "Passing this on.")));

        String body = createGuide(title(), tree).andExpect(status().isCreated())
                .andExpect(jsonPath("$.tree.steps.q1.questionAr").value("هل التطبيق محدث؟"))
                .andExpect(jsonPath("$.tree.steps.q2.questionAr").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        long guideId = ((Number) JsonPath.read(body, "$.guideId")).longValue();

        preview(guideId, admin, List.of(), "ERR_AUTH_503").andExpect(status().isOk())
                .andExpect(jsonPath("$.step.question").value("Is the app on the latest version?"))
                .andExpect(jsonPath("$.step.questionAr").value("هل التطبيق محدث؟"))
                .andExpect(jsonPath("$.step.hintAr").value("إصدار قديم"))
                .andExpect(jsonPath("$.step.answers[1].labelAr").value("لا"));
        preview(guideId, admin, List.of("no"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.taken[0].answerLabelAr").value("لا"))
                .andExpect(jsonPath("$.outcome.resultAr").value("طلب التحديث"))
                .andExpect(jsonPath("$.outcome.customerScriptAr").value("يرجى تحديث التطبيق."));
    }

    private ResultActions createGuide(String title, Map<String, Object> tree) throws Exception
    {
        return perform(post("/api/admin/guides"), admin, Map.of("title", title, "description", "Test guide",
                "matchRules", rules(), "tree", tree));
    }

    private ResultActions save(long guideId, int version, Map<String, Object> tree) throws Exception
    {
        return perform(put("/api/admin/guides/" + guideId + "/versions/" + version), admin, Map.of("tree", tree));
    }

    private ResultActions submit(long guideId, int version, String reason) throws Exception
    {
        return perform(post("/api/admin/guides/" + guideId + "/versions/" + version + "/submit"), admin,
                Map.of("reason", reason));
    }

    private ResultActions preview(long guideId, String token, List<String> answers, String errorCode) throws Exception
    {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("answers", answers);
        body.put("errorCode", errorCode);
        return perform(post("/api/library/guides/" + guideId + "/versions/1/preview"), token, body);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token, Object body) throws Exception
    {
        request.header(HttpHeaders.AUTHORIZATION, token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        return mockMvc.perform(request);
    }

    private long audits(String action, long guideId)
    {
        return jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = ? AND entity = 'GUIDE' AND entity_id = ?",
                Long.class, action, String.valueOf(guideId));
    }

    private static Map<String, Object> rules()
    {
        return Map.of("categoryCode", "LOGIN_FAILED", "platforms", List.of("MOBILE"), "errorCodes", List.of("ERR_AUTH_503"));
    }

    /** q1 → (yes) q2 → fixed / escalate; q1 → (no) update. Mutable, so a test can break or extend it. */
    private static Map<String, Object> tree()
    {
        Map<String, Object> q1 = new LinkedHashMap<>();
        q1.put("question", "Is the app on the latest version?");
        q1.put("answers", new ArrayList<>(List.of(
                Map.of("key", "yes", "label", "Yes", "next", "q2"),
                Map.of("key", "no", "label", "No", "outcome", "update"))));
        q1.put("hints", List.of(Map.of("errorCode", "ERR_AUTH_503", "answerKey", "no",
                "text", "Old app versions get ERR_AUTH_503.")));
        Map<String, Object> q2 = new LinkedHashMap<>();
        q2.put("question", "Did restarting the app help?");
        q2.put("answers", new ArrayList<>(List.of(
                Map.of("key", "yes", "label", "Yes", "outcome", "fixed"),
                Map.of("key", "no", "label", "No", "outcome", "escalate"))));

        Map<String, Object> steps = new LinkedHashMap<>();
        steps.put("q1", q1);
        steps.put("q2", q2);
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("start", "q1");
        tree.put("steps", steps);
        tree.put("outcomes", Map.of(
                "update", Map.of("type", "FOLLOW_UP", "result", "Asked to update", "customerScript", "Please update the app."),
                "fixed", Map.of("type", "RESOLVED", "result", "Restart fixed it", "customerScript", "Glad it works now."),
                "escalate", Map.of("type", "ESCALATE", "result", "Still failing", "customerScript", "We are passing this on.")));
        return tree;
    }

    private static Map<String, Object> step(String question, String outcome)
    {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("question", question);
        step.put("answers", new ArrayList<>(List.of(Map.of("key", "ok", "label", "OK", "outcome", outcome))));
        return step;
    }

    private static Map<String, Object> steps(Map<String, Object> tree)
    {
        return (Map<String, Object>) tree.get("steps");
    }

    private static List<Object> answers(Map<String, Object> tree, String step)
    {
        return (List<Object>) ((Map<String, Object>) steps(tree).get(step)).get("answers");
    }

    private static String title()
    {
        return "Editor test " + UUID.randomUUID();
    }

    private User user(Role role)
    {
        String username = TestUsernames.unique(role.name().toLowerCase().replace("_", ""));
        String mobile = String.format("+2097%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "Guide Editor Test",
                username + "@test.local", mobile, role));
    }

    private String bearer(User user)
    {
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
