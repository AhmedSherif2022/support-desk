package com.supportdesk.guide.controller;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E8-S2 Member 3: the analytics read the runs themselves. Each test makes its own guides, versions and runs, so the
 * numbers other tests leave on the seeded guides never decide an assertion; the row for a guide is always found by
 * its unique title.
 */
@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class GuideAnalyticsIntegrationTest
{
    /** Two steps: answering "yes" on the first leads to the second, which escalates. */
    private static final String TREE = """
            {
              "start": "app-version",
              "steps": {
                "app-version": {
                  "question": "Is the app on version 5.2 or later?",
                  "answers": [
                    { "key": "yes", "label": "Yes", "next": "check-router" },
                    { "key": "no",  "label": "No",  "outcome": "update-app" }
                  ]
                },
                "check-router": {
                  "question": "Is the customer's router restarting?",
                  "answers": [
                    { "key": "yes", "label": "Yes", "outcome": "escalate-sre" },
                    { "key": "no",  "label": "No",  "outcome": "update-app" }
                  ]
                }
              },
              "outcomes": {
                "update-app":   { "type": "RESOLVED", "result": "The app was updated.",
                                  "customerScript": "Please update the app from the store." },
                "escalate-sre": { "type": "ESCALATE", "result": "The router keeps restarting.",
                                  "customerScript": "I have passed this to our engineers." }
              }
            }
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;

    private String admin;
    private long agentUserId;

    @BeforeEach
    void setUp()
    {
        admin = token(Role.GUIDE_ADMIN);
        agentUserId = jdbc.queryForObject("SELECT id FROM users ORDER BY id LIMIT 1", Long.class);
        // The verdict is one guide for the whole table, so a rerun must not leave its own earlier guides behind to
        // compete with it. Only this class's fixtures carry the marker.
        clearFixtures();
    }

    @Test
    void verdict_namesTheGuideWithTheHighestEscalationPlusAbandonRate_andTheStepItsRunsStoppedOn() throws Exception
    {
        String worst = unique("Worst guide");
        long worstGuide = newGuide(worst, "LIVE", TREE);
        for (int i = 0; i < 7; i++) {                                   // escalated from check-router
            newRun(worstGuide, newTicket(), ago(Duration.ofDays(2)), Instant.now(), "ESCALATE",
                    answers("app-version", "yes", "check-router", "yes"));
        }
        newRun(worstGuide, newTicket(), ago(Duration.ofDays(1)), ago(Duration.ofHours(23)), null,  // finished, no outcome
                answers("app-version", "yes"));
        newRun(worstGuide, newTicket(), ago(Duration.ofMinutes(31)), null, null,                   // still open, too long
                answers("app-version", "yes"));
        newRun(worstGuide, newTicket(), ago(Duration.ofMinutes(45)), null, null,                   // still open, too long
                answers("app-version", "yes"));
        newRun(worstGuide, newTicket(), ago(Duration.ofHours(2)), null, null,                     // stopped before answering
                answers());

        // Four runs, all escalated: the highest rate there is, but too few runs to be told to fix it.
        String small = unique("Small guide");
        long smallGuide = newGuide(small, "LIVE", TREE);
        for (int i = 0; i < 4; i++) {
            newRun(smallGuide, newTicket(), ago(Duration.ofDays(3)), Instant.now(), "ESCALATE",
                    answers("app-version", "yes", "check-router", "yes"));
        }

        String body = analytics(admin, "?days=30");

        Map<String, Object> row = row(body, worst);
        assertThat(number(row, "runs")).isEqualTo(11);
        assertThat(number(row, "resolved")).isZero();
        assertThat(number(row, "escalated")).isEqualTo(7);
        assertThat(number(row, "followUp")).isZero();
        assertThat(number(row, "abandoned")).isEqualTo(4);
        assertThat((Double) row.get("escalationRate")).isEqualTo(0.636);
        assertThat((Double) row.get("abandonRate")).isEqualTo(0.364);
        assertThat((Double) row.get("resolvedShare")).isZero();

        assertThat(number(row(body, small), "runs")).isEqualTo(4);

        Map<String, Object> verdict = JsonPath.read(body, "$.verdict");
        assertThat(verdict.get("guideTitle")).isEqualTo(worst);
        assertThat(number(verdict, "guideId")).isEqualTo(worstGuide);
        assertThat(number(verdict, "runs")).isEqualTo(11);
        assertThat(number(verdict, "escalated")).isEqualTo(7);
        assertThat(number(verdict, "abandoned")).isEqualTo(4);
        Map<String, Object> step = (Map<String, Object>) verdict.get("worstStep");
        assertThat(step.get("stepKey")).isEqualTo("check-router");
        assertThat(step.get("question")).isEqualTo("Is the customer's router restarting?");
        assertThat(number(step, "escalated")).isEqualTo(7);
        assertThat(number(step, "abandoned")).isEqualTo(3);
        assertThat(number(step, "ended")).isEqualTo(10);

        // The abandoned steps are ranked: the step the runs stopped on, not the one they were answering.
        List<Map<String, Object>> steps = JsonPath.read(body, "$.abandonedSteps[?(@.guideTitle == '" + worst + "')]");
        assertThat(steps).extracting(s -> s.get("stepKey")).containsExactly("check-router", "app-version");
        assertThat(steps).extracting(s -> number(s, "abandoned")).containsExactly(3L, 1L);
        assertThat(steps.get(0).get("question")).isEqualTo("Is the customer's router restarting?");
    }

    @Test
    void abandoned_isFinishedWithoutAnOutcomeOrStillOpenAfterThirtyMinutes() throws Exception
    {
        String title = unique("Abandoned guide");
        long guide = newGuide(title, "LIVE", TREE);

        newRun(guide, newTicket(), ago(Duration.ofDays(1)), ago(Duration.ofHours(23)), "RESOLVED",
                answers("app-version", "no"));
        newRun(guide, newTicket(), ago(Duration.ofDays(1)), ago(Duration.ofHours(23)), null,   // finished, no outcome
                answers("app-version", "yes"));
        newRun(guide, newTicket(), ago(Duration.ofMinutes(45)), null, null,                    // open, over the grace
                answers());
        newRun(guide, newTicket(), ago(Duration.ofMinutes(31)), null, null,                    // open, just over it
                answers());
        newRun(guide, newTicket(), ago(Duration.ofMinutes(5)), null, null,                     // open, still in progress
                answers());

        Map<String, Object> row = row(analytics(admin, "?days=30"), title);

        assertThat(number(row, "runs")).isEqualTo(5);
        assertThat(number(row, "resolved")).isEqualTo(1);
        assertThat(number(row, "abandoned")).isEqualTo(3);
        assertThat((Double) row.get("abandonRate")).isEqualTo(0.6);
    }

    @Test
    void errorCodesWithoutGuide_listsOnlyCodesNoLiveGuideLists() throws Exception
    {
        String covered = "LIVE_" + code();
        String draftOnly = "DRAFT_" + code();
        String orphan = "ORPHAN_" + code();

        newGuide(unique("Covered guide"), "LIVE", TREE, covered);
        newGuide(unique("Draft guide"), "DRAFT", TREE, draftOnly);      // a guide nobody published covers nothing
        errorEvents(covered, 2);
        errorEvents(draftOnly, 3);
        errorEvents(orphan, 4);

        String body = analytics(admin, "?days=30");
        List<Map<String, Object>> codes = JsonPath.read(body, "$.errorCodesWithoutGuide");

        assertThat(codes).extracting(c -> c.get("errorCode")).doesNotContain(covered).contains(draftOnly, orphan);
        assertThat(number(named(codes, orphan), "events")).isEqualTo(4);
        assertThat(number(named(codes, draftOnly), "events")).isEqualTo(3);
    }

    @Test
    void theWindowLeavesOutOlderRuns_andADayCountOutsideTheRangeIs400() throws Exception
    {
        String title = unique("Window guide");
        long guide = newGuide(title, "LIVE", TREE);
        newRun(guide, newTicket(), ago(Duration.ofDays(40)), ago(Duration.ofDays(40)).plusSeconds(600), "RESOLVED",
                answers("app-version", "no"));
        newRun(guide, newTicket(), ago(Duration.ofDays(2)), ago(Duration.ofDays(2)).plusSeconds(600), "RESOLVED",
                answers("app-version", "no"));

        assertThat(number(row(analytics(admin, "?days=30"), title), "runs")).isEqualTo(1);
        assertThat(number(row(analytics(admin, "?days=60"), title), "runs")).isEqualTo(2);
        // A guide with no run in the window is not listed at all: there is nothing to report on it.
        assertThat(rows(analytics(admin, "?days=1"), title)).isEmpty();

        mockMvc.perform(get("/api/admin/guide-analytics?days=0").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_ERROR"));
        mockMvc.perform(get("/api/admin/guide-analytics?days=366").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_ERROR"));
    }

    @Test
    void agentsCannotReadGuideAnalytics() throws Exception
    {
        mockMvc.perform(get("/api/admin/guide-analytics").header(HttpHeaders.AUTHORIZATION, token(Role.AGENT)))
                .andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private String analytics(String token, String query) throws Exception
    {
        return mockMvc.perform(get("/api/admin/guide-analytics" + query).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Map<String, Object> row(String body, String title) throws Exception
    {
        List<Map<String, Object>> rows = rows(body, title);
        assertThat(rows).as("the analytics list the guide '%s'", title).hasSize(1);
        return rows.get(0);
    }

    private List<Map<String, Object>> rows(String body, String title) throws Exception
    {
        return JsonPath.read(body, "$.guides[?(@.guideTitle == '" + title + "')]");
    }

    private static Map<String, Object> named(List<Map<String, Object>> rows, String errorCode)
    {
        return rows.stream().filter(row -> errorCode.equals(row.get("errorCode"))).findFirst()
                .orElseThrow(() -> new AssertionError("The response does not list error code " + errorCode + "."));
    }

    private static long number(Map<String, Object> row, String field)
    {
        return ((Number) row.get(field)).longValue();
    }

    /** A guide with one version in the state given, and the error codes a LIVE guide would cover. */
    private long newGuide(String title, String state, String tree, String... errorCodes)
    {
        Long guideId = jdbc.queryForObject("""
                INSERT INTO guides (title, category_id, created_at, updated_at)
                VALUES (?, (SELECT id FROM ticket_categories WHERE code = 'LOGIN_FAILED'), now(), now())
                RETURNING id
                """, Long.class, title);
        jdbc.update("""
                INSERT INTO guide_versions (guide_id, version_number, state, tree, published_at, created_at, updated_at)
                VALUES (?, 1, ?, ?::jsonb, ?, now(), now())
                """, guideId, state, tree, "LIVE".equals(state) ? Timestamp.from(Instant.now()) : null);
        for (String errorCode : errorCodes) {
            jdbc.update("INSERT INTO guide_error_codes (guide_id, error_code) VALUES (?, ?)", guideId, errorCode);
        }
        return guideId;
    }

    private long newTicket()
    {
        return jdbc.queryForObject("""
                INSERT INTO tickets (ticket_number, customer_id, category_id, title, description, priority, status,
                                     origin, platform, sla_started_at, sla_due_at, sla_state, created_at, updated_at)
                VALUES (nextval('ticket_number_seq'), (SELECT id FROM customers ORDER BY id LIMIT 1),
                        (SELECT id FROM ticket_categories WHERE code = 'LOGIN_FAILED'),
                        'Analytics test ticket', 'Analytics test ticket', 'MEDIUM', 'NEW', 'MANUAL', 'MOBILE',
                        now(), now() + interval '4 hours', 'ON_TRACK', now(), now())
                RETURNING id
                """, Long.class);
    }

    /** A run on the guide's only version, with its answers in order as (stepKey, answerKey) pairs. */
    private void newRun(long guideId, long ticketId, Instant startedAt, Instant completedAt, String outcomeType,
                        List<String[]> answers)
    {
        Long versionId = jdbc.queryForObject("SELECT id FROM guide_versions WHERE guide_id = ?", Long.class, guideId);
        Long runId = jdbc.queryForObject("""
                INSERT INTO troubleshooting_sessions (ticket_id, guide_version_id, started_by_id, started_at,
                                                      completed_at, outcome_type, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, now(), now())
                RETURNING id
                """, Long.class, ticketId, versionId, agentUserId, Timestamp.from(startedAt),
                completedAt == null ? null : Timestamp.from(completedAt), outcomeType);
        for (int i = 0; i < answers.size(); i++) {
            jdbc.update("""
                    INSERT INTO troubleshooting_answers (session_id, position, step_key, answer_key, answered_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, runId, i + 1, answers.get(i)[0], answers.get(i)[1], Timestamp.from(startedAt.plusSeconds(60L * i)));
        }
    }

    private static List<String[]> answers(String... stepAndAnswer)
    {
        List<String[]> pairs = new java.util.ArrayList<>();
        for (int i = 0; i < stepAndAnswer.length; i += 2) {
            pairs.add(new String[]{stepAndAnswer[i], stepAndAnswer[i + 1]});
        }
        return pairs;
    }

    private void errorEvents(String errorCode, int count)
    {
        for (int i = 0; i < count; i++) {
            jdbc.update("""
                    INSERT INTO detected_error_event (customer_id, error_code, platform, service, message, occurred_at)
                    VALUES ((SELECT id FROM customers ORDER BY id LIMIT 1), ?, 'MOBILE', 'AUTH',
                            'Analytics test error', now() - interval '1 day')
                    """, errorCode);
        }
    }

    /** Removes this class's earlier guides and error rows: every fixture title starts with "Analytics test ". */
    private void clearFixtures()
    {
        String guides = "SELECT id FROM guides WHERE title LIKE 'Analytics test %'";
        jdbc.update("DELETE FROM troubleshooting_answers WHERE session_id IN (SELECT s.id FROM troubleshooting_sessions s "
                + "JOIN guide_versions v ON v.id = s.guide_version_id WHERE v.guide_id IN (" + guides + "))");
        jdbc.update("DELETE FROM troubleshooting_sessions WHERE guide_version_id IN (SELECT v.id FROM guide_versions v "
                + "WHERE v.guide_id IN (" + guides + "))");
        jdbc.update("DELETE FROM guide_versions WHERE guide_id IN (" + guides + ")");
        jdbc.update("DELETE FROM guide_error_codes WHERE guide_id IN (" + guides + ")");
        jdbc.update("DELETE FROM guides WHERE title LIKE 'Analytics test %'");
        jdbc.update("DELETE FROM detected_error_event WHERE error_code LIKE 'ANALYTICS_%'");
    }

    private static Instant ago(Duration duration)
    {
        return Instant.now().minus(duration);
    }

    private static String unique(String prefix)
    {
        return "Analytics test " + prefix + " " + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String code()
    {
        return "ANALYTICS_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private String token(Role role)
    {
        String username = TestUsernames.unique(role.name().toLowerCase().replace("_", ""));
        String mobile = String.format("+2098%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Guide Analytics Test",
                username + "@test.local", mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
