package com.supportdesk.incident.service;

import com.supportdesk.audit.entity.AuditLog;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.repository.AuditLogRepository;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.incident.dto.IncidentDtos.UpdateIncidentSettingsRequest;
import com.supportdesk.monitor.enums.JobTrigger;
import com.supportdesk.monitor.service.MonitorJob;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Agent tickets with the same problem open an incident: at least minAffectedCustomers (5) different customers with open
 * tickets in the same category on the same platform within the grouping window (15 minutes). Each test makes its own
 * category so other data never interferes. The scheduler is off: the test runs the monitor, which does the grouping.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class TicketGroupingIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private MonitorJob monitorJob;
    @Autowired private IncidentSettingsService settingsService;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private JdbcTemplate jdbc;

    private String category;
    private String agent;

    @BeforeEach
    void setUp()
    {
        settingsService.update(new UpdateIncidentSettingsRequest(5, 15));
        category = "TG_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        newCategory(category, null);
        String username = "grouping." + letters(8);
        String mobile = String.format("+2092%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Ticket Grouping Test",
                username + "@test.local", mobile, Role.AGENT));
        agent = "Bearer " + jwtService.generateToken(user).token();
    }

    @AfterEach
    void defaultsBack()
    {
        settingsService.update(new UpdateIncidentSettingsRequest(5, 15));
    }


    @Test
    void fiveCustomersWithTheSameProblemOpenOneIncident() throws Exception
    {
        for (int i = 0; i < 5; i++) {
            agentTicket(category, "MOBILE");
        }

        monitorJob.run(JobTrigger.MANUAL);

        Map<String, Object> incident = jdbc.queryForMap("SELECT * FROM incident WHERE error_code = ?", category);
        assertThat(incident.get("platform")).isEqualTo("MOBILE");
        assertThat(incident.get("status")).isEqualTo("OPEN");
        assertThat(incident.get("source")).isEqualTo("AUTO");
        assertThat(((Number) incident.get("affected_customer_count")).intValue()).isEqualTo(5);
        long id = ((Number) incident.get("id")).longValue();
        assertThat(linkedPriorities(id)).hasSize(5).containsOnly("CRITICAL");

        List<AuditLog> audits = auditLogRepository.findByEntityAndEntityIdOrderByCreatedAtDescIdDesc(
                IncidentGroupingService.ENTITY, String.valueOf(id));
        assertThat(audits).extracting(AuditLog::getAction).containsExactly(AuditAction.INCIDENT_CREATED);
        assertThat(audits.get(0).getAfterState()).contains("\"agentTickets\":5");

        // the sixth caller joins the open incident instead of opening another one
        agentTicket(category, "MOBILE");
        monitorJob.run(JobTrigger.MANUAL);
        assertThat(incidentCount(category)).isEqualTo(1);
        assertThat(linkedPriorities(id)).hasSize(6);
    }

    @Test
    void fourCustomersOrADifferentPlatformStaySeparate() throws Exception
    {
        for (int i = 0; i < 4; i++) {
            agentTicket(category, "MOBILE");
        }
        agentTicket(category, "WEB");                        // same problem, other platform: its own group

        monitorJob.run(JobTrigger.MANUAL);

        assertThat(incidentCount(category)).isZero();
        assertThat(jdbc.queryForList("SELECT t.priority FROM tickets t JOIN ticket_categories c ON c.id = t.category_id "
                + "WHERE c.code = ?", String.class, category)).doesNotContain("CRITICAL");
    }

    @Test
    void callersAndDetectedErrorsOfTheSameOutageCountTogether() throws Exception
    {
        // a category whose default error code is also a monitored error: 3 errors + 2 callers = 5 customers
        String code = "TGE_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String withCode = category + "_E";
        newCategory(withCode, code);
        jdbc.update("INSERT INTO error_rule (error_code, category_id, issue, priority, auto_escalate, active, created_at, updated_at) "
                + "SELECT ?, id, 'Ticket grouping test', 'HIGH', FALSE, TRUE, now(), now() FROM ticket_categories WHERE code = ?",
                code, withCode);
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO detected_error_event (customer_id, error_code, platform, service, message, correlation_id, occurred_at) "
                    + "VALUES (?, ?, 'MOBILE', 'AUTH', 'ticket grouping test', ?, now() - make_interval(mins => ?))",
                    newCustomerId(), code, "TG-" + UUID.randomUUID(), 3 + i);
        }
        agentTicket(withCode, "MOBILE");
        agentTicket(withCode, "MOBILE");

        monitorJob.run(JobTrigger.MANUAL);

        assertThat(incidentCount(code)).isEqualTo(1);
        long id = jdbc.queryForObject("SELECT id FROM incident WHERE error_code = ?", Long.class, code);
        assertThat(linkedPriorities(id)).hasSize(5).containsOnly("CRITICAL");
        assertThat(jdbc.queryForObject("SELECT affected_customer_count FROM incident WHERE id = ?", Integer.class, id))
                .isEqualTo(5);
    }


    // ---- helpers ----

    private static String letters(int n)
    {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            out.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return out.toString();
    }

    private void newCategory(String code, String defaultErrorCode)
    {
        jdbc.update("INSERT INTO ticket_categories (code, name, parent_id, default_priority, reference_required, "
                + "default_error_code, active, created_at, updated_at) "
                + "SELECT ?, 'Ticket grouping test', parent_id, 'MEDIUM', FALSE, ?, TRUE, now(), now() "
                + "FROM ticket_categories WHERE code = 'LOGIN_FAILED'", code, defaultErrorCode);
    }

    /** A new verified customer with an open agent ticket in {@code categoryCode}. */
    private void agentTicket(String categoryCode, String platform) throws Exception
    {
        long customerId = newCustomerId();
        String cif = jdbc.queryForObject("SELECT cif FROM customers WHERE id = ?", String.class, customerId);
        String number = cif.replace("CIF-", "");
        postJson("/api/customers/" + number + "/verify", "{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}")
                .andExpect(status().isOk());
        String json = postJson("/api/tickets", "{\"cif\":\"" + number + "\",\"categoryCode\":\"" + categoryCode + "\","
                + "\"priority\":\"MEDIUM\",\"title\":\"Same problem as other callers\",\"description\":\"Customer reports "
                + "the same problem other callers have today.\",\"platform\":\"" + platform + "\"}")
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(json, "$.number")).startsWith("#");
    }

    private long newCustomerId()
    {
        String cif = "CIF-" + ThreadLocalRandom.current().nextInt(700_000, 799_999);
        String mobile = String.format("+2091%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Ticket Grouping Test', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now()) ON CONFLICT DO NOTHING",
                cif, nid, mobile);
        return jdbc.queryForObject("SELECT id FROM customers WHERE cif = ?", Long.class, cif);
    }

    private ResultActions postJson(String url, String body) throws Exception
    {
        return mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, agent)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private List<String> linkedPriorities(long incidentId)
    {
        return jdbc.queryForList("SELECT t.priority FROM incident_ticket it JOIN tickets t ON t.id = it.ticket_id "
                + "WHERE it.incident_id = ?", String.class, incidentId);
    }

    private long incidentCount(String errorCode)
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM incident WHERE error_code = ?", Long.class, errorCode);
    }
}
