package com.supportdesk.incident.service;

import com.supportdesk.audit.entity.AuditLog;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.repository.AuditLogRepository;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.monitor.enums.JobTrigger;
import com.supportdesk.monitor.service.MonitorJob;
import com.jayway.jsonpath.JsonPath;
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
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Manual incidents against the real database: an agent opens one, links tickets, and the monitor's later errors for the
 * same code and platform join it. Each test uses its own error code. The scheduler is off so the test runs the monitor.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class ManualIncidentIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private MonitorJob monitorJob;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private JdbcTemplate jdbc;

    private String code;
    private String agent;
    private String agentName;

    @BeforeEach
    void setUp()
    {
        code = "MAN_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        jdbc.update("INSERT INTO error_rule (error_code, category_id, issue, priority, auto_escalate, active, created_at, updated_at) "
                + "SELECT ?, id, 'Manual incident test', 'HIGH', FALSE, TRUE, now(), now() FROM ticket_categories WHERE code = 'LOGIN_FAILED'", code);
        agentName = "manual." + letters(8);
        String mobile = String.format("+2093%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(agentName, "$2a$10$unused", "Manual Incident Test",
                agentName + "@test.local", mobile, Role.AGENT));
        agent = "Bearer " + jwtService.generateToken(user).token();
    }


    @Test
    void agentOpensAnIncidentLinksTicketsAndTheMonitorJoinsIt() throws Exception
    {
        List<Long> tickets = autoTickets(2);                    // 2 customers: below the threshold, no incident yet
        assertThat(incidentCount()).isZero();

        String json = postJson("/api/incidents", "{\"title\":\"Mobile login down\",\"description\":\"Many callers\","
                + "\"errorCode\":\"" + code.toLowerCase() + "\",\"platform\":\"MOBILE\",\"service\":\"auth\","
                + "\"ticketNumbers\":[" + tickets.get(0) + "," + tickets.get(0) + "]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.source").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.errorCode").value(code))          // normalised to upper case
                .andExpect(jsonPath("$.service").value("AUTH"))
                .andExpect(jsonPath("$.title").value("Mobile login down"))
                .andExpect(jsonPath("$.createdBy").value(agentName))
                .andExpect(jsonPath("$.ticketCount").value(1))           // the duplicate number counts once
                .andExpect(jsonPath("$.affectedCustomerCount").value(1))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(json, "$.id")).longValue();
        assertThat(priority(tickets.get(0))).isEqualTo("CRITICAL");

        // the second ticket joins by hand
        postJson("/api/incidents/" + id + "/tickets", "{\"ticketNumbers\":[" + tickets.get(1) + "]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].priority").value("CRITICAL"));
        get(id).andExpect(jsonPath("$.affectedCustomerCount").value(2));

        // a later error of the same outage joins the manual incident through the monitor
        error(newCustomer(), 1);
        monitorJob.run(JobTrigger.MANUAL);
        get(id).andExpect(jsonPath("$.ticketCount").value(3))
                .andExpect(jsonPath("$.affectedCustomerCount").value(3))
                .andExpect(jsonPath("$.source").value("MANUAL"));
        assertThat(incidentCount()).isEqualTo(1);

        List<AuditLog> audits = auditLogRepository.findByEntityAndEntityIdOrderByCreatedAtDescIdDesc(
                IncidentGroupingService.ENTITY, String.valueOf(id));
        assertThat(audits).extracting(AuditLog::getAction).containsExactly(AuditAction.INCIDENT_TICKETS_LINKED,
                AuditAction.INCIDENT_TICKETS_LINKED, AuditAction.INCIDENT_CREATED);
        AuditLog created = audits.get(2);
        assertThat(created.getAfterState()).contains("\"source\":\"MANUAL\"", "\"title\":\"Mobile login down\"");
        assertThat(created.getUsername()).isEqualTo(agentName);           // the agent, not "system"
        assertThat(audits.get(0).getUsername()).isNotEqualTo(agentName);  // the monitor's join is a system action
    }

    @Test
    void theRulesBlockDuplicatesClosedTicketsAndClosedIncidents() throws Exception
    {
        List<Long> tickets = autoTickets(2);
        String body = "{\"title\":\"Outage\",\"errorCode\":\"" + code + "\",\"platform\":\"WEB\",\"service\":\"AUTH\"}";
        long id = ((Number) JsonPath.read(postJson("/api/incidents", body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        // one OPEN incident per error code and platform; another platform is a different incident
        postJson("/api/incidents", body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INCIDENT_ALREADY_OPEN"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Incident " + id)));
        long mobile = ((Number) JsonPath.read(postJson("/api/incidents", body.replace("WEB", "MOBILE"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        // a ticket belongs to one incident only
        postJson("/api/incidents/" + id + "/tickets", "{\"ticketNumbers\":[" + tickets.get(0) + "]}")
                .andExpect(status().isOk());
        postJson("/api/incidents/" + mobile + "/tickets", "{\"ticketNumbers\":[" + tickets.get(0) + "]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TICKET_IN_OTHER_INCIDENT"));

        // closed tickets, unknown tickets and incidents that are no longer OPEN are refused
        jdbc.update("UPDATE tickets SET status = 'CLOSED' WHERE ticket_number = ?", tickets.get(1));
        postJson("/api/incidents/" + id + "/tickets", "{\"ticketNumbers\":[" + tickets.get(1) + "]}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_OPEN"));
        postJson("/api/incidents/" + id + "/tickets", "{\"ticketNumbers\":[987654321]}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));
        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() WHERE id = ?", mobile);
        postJson("/api/incidents/" + mobile + "/tickets", "{\"ticketNumbers\":[" + tickets.get(1) + "]}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INCIDENT_NOT_OPEN"));
        postJson("/api/incidents/987654321/tickets", "{\"ticketNumbers\":[" + tickets.get(0) + "]}")
                .andExpect(status().isNotFound());

        // a start time in the future is a validation error
        postJson("/api/incidents", "{\"title\":\"Later\",\"errorCode\":\"X_" + code + "\",\"platform\":\"WEB\","
                + "\"service\":\"AUTH\",\"startedAt\":\"2999-01-01T00:00:00Z\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.startedAt").exists());
    }

    @Test
    void theCategoryDecidesTheCodeAndNewTicketsJoinRightAwayEvenHoursLater() throws Exception
    {
        String category = "MIC_" + letters(8).toUpperCase();
        jdbc.update("INSERT INTO ticket_categories (code, name, parent_id, default_priority, reference_required, "
                + "default_error_code, active, created_at, updated_at) SELECT ?, 'Manual incident test', parent_id, "
                + "'MEDIUM', FALSE, NULL, TRUE, now(), now() FROM ticket_categories WHERE code = 'LOGIN_FAILED'", category);
        String parent = jdbc.queryForObject("SELECT p.code FROM ticket_categories c JOIN ticket_categories p "
                + "ON p.id = c.parent_id WHERE c.code = 'LOGIN_FAILED'", String.class);

        // only the category: the error code is the one its tickets group under, the service is its parent
        String json = postJson("/api/incidents", "{\"title\":\"Login down\",\"categoryCode\":\"" + category.toLowerCase()
                + "\",\"platform\":\"MOBILE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.errorCode").value(category))
                .andExpect(jsonPath("$.service").value(parent))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(json, "$.id")).longValue();

        // a caller in that category joins the moment the ticket is created, and is CRITICAL at once
        agentTicket(category, "MOBILE").andExpect(jsonPath("$.priority").value("CRITICAL"));
        get(id).andExpect(jsonPath("$.ticketCount").value(1));

        // hours later the outage is still OPEN: the next caller joins too
        jdbc.update("UPDATE incident SET first_occurred_at = now() - interval '4 hours', "
                + "last_occurred_at = now() - interval '3 hours' WHERE id = ?", id);
        agentTicket(category, "MOBILE").andExpect(jsonPath("$.priority").value("CRITICAL"));
        agentTicket(category, "WEB").andExpect(jsonPath("$.priority").value("MEDIUM"));   // other platform: not this one
        get(id).andExpect(jsonPath("$.ticketCount").value(2))
                .andExpect(jsonPath("$.affectedCustomerCount").value(2));
        assertThat(jdbc.queryForObject("SELECT last_occurred_at > now() - interval '5 minutes' FROM incident WHERE id = ?",
                Boolean.class, id)).isTrue();

        // the code must match the category, be known, or be given at all
        postJson("/api/incidents", "{\"title\":\"X\",\"categoryCode\":\"" + category + "\",\"errorCode\":\"OTHER_CODE\","
                + "\"platform\":\"WEB\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INCIDENT_CODE_MISMATCH"));
        postJson("/api/incidents", "{\"title\":\"X\",\"errorCode\":\"NO_SUCH_" + letters(6).toUpperCase() + "\","
                + "\"platform\":\"WEB\",\"service\":\"AUTH\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("UNKNOWN_INCIDENT_CODE"));
        postJson("/api/incidents", "{\"title\":\"X\",\"platform\":\"WEB\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INCIDENT_CODE_REQUIRED"));
        postJson("/api/incidents", "{\"title\":\"X\",\"categoryCode\":\"NO_SUCH_CATEGORY\",\"platform\":\"WEB\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CATEGORY_NOT_FOUND"));
    }

    @Test
    void aMonitorErrorJoinsAnOpenIncidentWhenItsTicketIsCreated() throws Exception
    {
        long id = ((Number) JsonPath.read(postJson("/api/incidents", "{\"title\":\"Outage\",\"errorCode\":\"" + code
                + "\",\"platform\":\"MOBILE\",\"service\":\"AUTH\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id")).longValue();
        jdbc.update("UPDATE incident SET first_occurred_at = now() - interval '4 hours', "
                + "last_occurred_at = now() - interval '3 hours' WHERE id = ?", id);

        error(newCustomer(), 1);
        monitorJob.run(JobTrigger.MANUAL);

        get(id).andExpect(jsonPath("$.ticketCount").value(1));
        assertThat(jdbc.queryForList("SELECT outcome FROM detected_error_event WHERE error_code = ?", String.class, code))
                .containsExactly("GROUPED");
        assertThat(jdbc.queryForList("SELECT priority FROM tickets WHERE error_code = ?", String.class, code))
                .containsExactly("CRITICAL");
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

    /** Automatic tickets for {@code count} different customers, made by the monitor from this test's error code. */
    private List<Long> autoTickets(int count)
    {
        for (int i = 0; i < count; i++) {
            error(newCustomer(), 3 + i);
        }
        monitorJob.run(JobTrigger.MANUAL);
        return jdbc.queryForList("SELECT ticket_number FROM tickets WHERE error_code = ? ORDER BY ticket_number",
                Long.class, code);
    }

    private long newCustomer()
    {
        String cif = "CIF-MI" + ThreadLocalRandom.current().nextInt(100_000, 999_999);
        String mobile = String.format("+2097%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Manual Incident Test', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now())", cif, nid, mobile);
        return jdbc.queryForObject("SELECT id FROM customers WHERE cif = ?", Long.class, cif);
    }

    private void error(long customerId, int minutesAgo)
    {
        jdbc.update("INSERT INTO detected_error_event (customer_id, error_code, platform, service, message, correlation_id, occurred_at) "
                + "VALUES (?, ?, 'MOBILE', 'AUTH', 'manual incident test', ?, now() - make_interval(mins => ?))",
                customerId, code, "MI-" + UUID.randomUUID(), minutesAgo);
    }

    /** A new verified customer with an open agent ticket in {@code categoryCode}; returns the create response. */
    private ResultActions agentTicket(String categoryCode, String platform) throws Exception
    {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(600_000, 699_999));
        String mobile = String.format("+2096%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Manual Incident Caller', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now())", "CIF-" + number, nid, mobile);
        postJson("/api/customers/" + number + "/verify", "{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}")
                .andExpect(status().isOk());
        return postJson("/api/tickets", "{\"cif\":\"" + number + "\",\"categoryCode\":\"" + categoryCode + "\","
                + "\"priority\":\"MEDIUM\",\"title\":\"Cannot log in\",\"description\":\"Customer cannot log in like "
                + "other callers today.\",\"platform\":\"" + platform + "\"}")
                .andExpect(status().is2xxSuccessful());
    }

    private ResultActions postJson(String url, String body) throws Exception
    {
        return mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, agent)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions get(long id) throws Exception
    {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/incidents/" + id).header(HttpHeaders.AUTHORIZATION, agent)).andExpect(status().isOk());
    }

    private String priority(long ticketNumber)
    {
        return jdbc.queryForObject("SELECT priority FROM tickets WHERE ticket_number = ?", String.class, ticketNumber);
    }

    private long incidentCount()
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM incident WHERE error_code = ?", Long.class, code);
    }
}
