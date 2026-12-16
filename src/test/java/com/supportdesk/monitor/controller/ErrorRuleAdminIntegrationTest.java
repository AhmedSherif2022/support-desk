package com.supportdesk.monitor.controller;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.audit.entity.AuditLog;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.repository.AuditLogRepository;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.incident.dto.IncidentDtos.UpdateIncidentSettingsRequest;
import com.supportdesk.incident.service.IncidentSettingsService;
import com.supportdesk.monitor.enums.JobTrigger;
import com.supportdesk.monitor.service.ErrorRuleAdminService;
import com.supportdesk.monitor.service.MonitorJob;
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

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E8-S1 Member 2: Map to a rule moves the code's open triage tickets to the agent queue in one transaction, later
 * errors follow the rule, and rules can be listed, edited, deactivated and turned back on. Each test uses its own
 * error code and new customers; the scheduler is off and the test runs the monitor job itself.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class ErrorRuleAdminIntegrationTest
{
    private static final String CATEGORY = "LOGIN_FAILED";

    @Autowired private MockMvc mockMvc;
    @Autowired private MonitorJob monitorJob;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IncidentSettingsService settingsService;

    private String code;
    private String admin;

    @BeforeEach
    void setUp()
    {
        code = "ERR_RULE_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        admin = bearer(Role.GUIDE_ADMIN);
    }

    @Test
    void mapToARule_movesEveryOpenTriageTicketToTheQueue_andLaterErrorsFollowTheRule() throws Exception
    {
        errorEvent(newCustomerId(), 5);
        errorEvent(newCustomerId(), 4);
        monitorJob.run(JobTrigger.MANUAL);
        assertThat(triageCount()).isEqualTo(2);
        Timestamp createdAt = jdbc.queryForObject("SELECT MAX(created_at) FROM tickets WHERE error_code = ?",
                Timestamp.class, code);

        String saved = send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"" + code.toLowerCase() + "\","
                + "\"categoryCode\":\"" + CATEGORY + "\",\"issue\":\"New login error\",\"priority\":\"HIGH\","
                + "\"autoEscalate\":false}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rule.errorCode").value(code))
                .andExpect(jsonPath("$.rule.categoryCode").value(CATEGORY))
                .andExpect(jsonPath("$.rule.active").value(true))
                .andExpect(jsonPath("$.rule.eventsLast7Days").value(2))
                .andExpect(jsonPath("$.movedTickets").value(2))
                .andReturn().getResponse().getContentAsString();
        List<String> moved = JsonPath.read(saved, "$.movedTicketNumbers");

        // the tickets took the rule's values, and their SLA started when they left Triage
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT t.ticket_number, t.triage, t.title, t.priority, "
                + "t.sla_started_at, c.code AS category FROM tickets t JOIN ticket_categories c ON c.id = t.category_id "
                + "WHERE t.error_code = ?", code);
        assertThat(rows).hasSize(2).allSatisfy(t -> {
            assertThat(t.get("triage")).isEqualTo(false);
            assertThat(t.get("category")).isEqualTo(CATEGORY);
            assertThat(t.get("title")).isEqualTo("New login error");
            assertThat(t.get("priority")).isEqualTo("HIGH");
            assertThat((Timestamp) t.get("sla_started_at")).isAfter(createdAt);
        });
        assertThat(moved).containsExactlyInAnyOrderElementsOf(
                rows.stream().map(t -> "#" + t.get("ticket_number")).toList());

        // now in the agent queue
        String queue = mockMvc.perform(get("/api/tickets/queue").header(HttpHeaders.AUTHORIZATION, bearer(Role.AGENT)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> queued = JsonPath.read(queue, "$.tickets[?(@.errorCode == '" + code + "')].number");
        assertThat(queued).containsExactlyInAnyOrderElementsOf(moved);

        // audited with the moved tickets
        List<AuditLog> audits = auditLogRepository.findByEntityAndEntityIdOrderByCreatedAtDescIdDesc(
                ErrorRuleAdminService.ENTITY, code);
        assertThat(audits).extracting(AuditLog::getAction).containsExactly(AuditAction.ERROR_RULE_CREATED);
        assertThat(audits.get(0).getAfterState()).contains(moved.get(0), "\"priority\":\"HIGH\"");

        // a later error with the code makes a normal ticket
        errorEvent(newCustomerId(), 1);
        monitorJob.run(JobTrigger.MANUAL);
        assertThat(triageCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tickets WHERE error_code = ?", Long.class, code))
                .isEqualTo(3);

        String list = mockMvc.perform(get("/api/admin/error-rules").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> mine = JsonPath.read(list, "$[?(@.errorCode == '" + code + "')]");
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("eventsLast7Days")).isEqualTo(3);
        assertThat(mine.get(0).get("openTickets")).isEqualTo(3);
    }

    /** The team's E8-S1 end-to-end: Member 1's triage, then Member 2's Map to a rule. */
    @Test
    void endToEnd_outageOfAnUnknownCode_waitsInTriage_thenMapsToARule_andGroupsIntoAnIncident() throws Exception
    {
        settingsService.update(new UpdateIncidentSettingsRequest(5, 15));
        for (int i = 0; i < 5; i++) {
            errorEvent(newCustomerId(), 8 - i);
        }
        monitorJob.run(JobTrigger.MANUAL);

        // Member 1: five triage tickets, no incident, nothing in the agent queue, one group on the Triage screen
        assertThat(triageCount()).isEqualTo(5);
        assertThat(incidentCount()).isZero();
        assertThat(queuedNumbers()).isEmpty();
        assertThat(triageGroup()).hasSize(1).first().satisfies(g -> assertThat(g.get("ticketCount")).isEqualTo(5));

        // Member 2: Map to a rule moves them all to the queue
        createRule(false).andExpect(status().isCreated()).andExpect(jsonPath("$.movedTickets").value(5));
        assertThat(triageCount()).isZero();
        assertThat(queuedNumbers()).hasSize(5);
        assertThat(triageGroup()).isEmpty();

        // the next run: a new error makes a normal ticket, and the outage now opens an incident
        errorEvent(newCustomerId(), 1);
        monitorJob.run(JobTrigger.MANUAL);
        assertThat(jdbc.queryForObject("SELECT outcome FROM detected_error_event WHERE error_code = ? "
                + "ORDER BY occurred_at DESC LIMIT 1", String.class, code)).isIn("CREATED", "GROUPED");
        assertThat(incidentCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM incident_ticket it JOIN tickets t ON t.id = it.ticket_id "
                + "WHERE t.error_code = ?", Long.class, code)).isEqualTo(6);
    }

    @Test
    void deactivatedRuleSendsErrorsToTriage_turningItBackOnMovesThem() throws Exception
    {
        createRule(false).andExpect(status().isCreated()).andExpect(jsonPath("$.movedTickets").value(0));

        send(put("/api/admin/error-rules/" + code), admin, update(false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule.active").value(false));
        errorEvent(newCustomerId(), 2);
        monitorJob.run(JobTrigger.MANUAL);
        assertThat(triageCount()).isEqualTo(1);

        send(put("/api/admin/error-rules/" + code), admin, update(true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule.active").value(true))
                .andExpect(jsonPath("$.rule.priority").value("CRITICAL"))
                .andExpect(jsonPath("$.movedTickets").value(1));
        assertThat(triageCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT priority FROM tickets WHERE error_code = ?", String.class, code))
                .isEqualTo("CRITICAL");

        List<AuditLog> audits = auditLogRepository.findByEntityAndEntityIdOrderByCreatedAtDescIdDesc(
                ErrorRuleAdminService.ENTITY, code);
        assertThat(audits).extracting(AuditLog::getAction).containsExactly(AuditAction.ERROR_RULE_UPDATED,
                AuditAction.ERROR_RULE_UPDATED, AuditAction.ERROR_RULE_CREATED);
        assertThat(audits.get(1).getBeforeState()).contains("\"active\":true");
        assertThat(audits.get(1).getAfterState()).contains("\"active\":false");
    }

    @Test
    void refusals() throws Exception
    {
        createRule(false).andExpect(status().isCreated());
        createRule(false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERROR_RULE_EXISTS"));
        send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"BAD CODE!\",\"categoryCode\":\"" + CATEGORY
                + "\",\"issue\":\"x\",\"priority\":\"HIGH\"}")
                .andExpect(status().isBadRequest());
        send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"" + code + "_X\",\"categoryCode\":\"NOPE\","
                + "\"issue\":\"x\",\"priority\":\"HIGH\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CATEGORY_NOT_FOUND"));
        send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"" + code + "_Y\",\"categoryCode\":\"UNKNOWN_ERROR\","
                + "\"issue\":\"x\",\"priority\":\"HIGH\"}")
                .andExpect(status().isUnprocessableEntity());                   // the hidden triage category
        send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"" + code + "_W\",\"categoryCode\":\"AUTHENTICATION\","
                + "\"issue\":\"x\",\"priority\":\"HIGH\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUBCATEGORY_REQUIRED"));     // a top-level category
        send(put("/api/admin/error-rules/" + code + "_Z"), admin, update(true))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERROR_RULE_NOT_FOUND"));
    }

    @Test
    void onlyTheGuideAdminManagesRules() throws Exception
    {
        for (Role role : List.of(Role.AGENT, Role.REVIEWER)) {
            String token = bearer(role);
            mockMvc.perform(get("/api/admin/error-rules").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
            send(post("/api/admin/error-rules"), token, "{\"errorCode\":\"" + code + "\",\"categoryCode\":\""
                    + CATEGORY + "\",\"issue\":\"x\",\"priority\":\"HIGH\"}")
                    .andExpect(status().isForbidden());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM error_rule WHERE error_code = ?", Long.class, code))
                .isZero();
    }

    // ---- helpers ----

    private ResultActions createRule(boolean autoEscalate) throws Exception
    {
        return send(post("/api/admin/error-rules"), admin, "{\"errorCode\":\"" + code + "\",\"categoryCode\":\""
                + CATEGORY + "\",\"issue\":\"New login error\",\"priority\":\"HIGH\",\"autoEscalate\":" + autoEscalate + "}");
    }

    private String update(boolean active)
    {
        return "{\"categoryCode\":\"" + CATEGORY + "\",\"issue\":\"New login error\",\"priority\":\"CRITICAL\","
                + "\"autoEscalate\":false,\"active\":" + active + "}";
    }

    private long incidentCount()
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM incident WHERE error_code = ?", Long.class, code);
    }

    private List<String> queuedNumbers() throws Exception
    {
        String queue = mockMvc.perform(get("/api/tickets/queue").header(HttpHeaders.AUTHORIZATION, bearer(Role.AGENT)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(queue, "$.tickets[?(@.errorCode == '" + code + "')].number");
    }

    private List<Map<String, Object>> triageGroup() throws Exception
    {
        String triage = mockMvc.perform(get("/api/admin/triage").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(triage, "$.groups[?(@.errorCode == '" + code + "')]");
    }

    private long triageCount()
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tickets WHERE error_code = ? AND triage", Long.class, code);
    }

    private void errorEvent(long customerId, int minutesAgo)
    {
        jdbc.update("INSERT INTO detected_error_event (customer_id, error_code, platform, service, message, "
                        + "correlation_id, occurred_at) VALUES (?, ?, 'WEB', 'AUTH', 'rule test', ?, "
                        + "now() - make_interval(mins => ?))",
                customerId, code, "RULE-" + UUID.randomUUID(), minutesAgo);
    }

    private long newCustomerId()
    {
        String cif = "CIF-" + ThreadLocalRandom.current().nextInt(900_000, 999_999);
        String mobile = String.format("+2095%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Rule Test', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now()) ON CONFLICT DO NOTHING",
                cif, nid, mobile);
        return jdbc.queryForObject("SELECT id FROM customers WHERE cif = ?", Long.class, cif);
    }

    private String bearer(Role role)
    {
        StringBuilder letters = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            letters.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        String username = "rules." + letters;
        String mobile = String.format("+2096%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Rule Test", username + "@test.local",
                mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception
    {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
