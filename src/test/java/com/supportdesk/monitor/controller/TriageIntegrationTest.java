package com.supportdesk.monitor.controller;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.monitor.enums.JobTrigger;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E8-S1 Member 1: an error code with no rule opens a ticket in Triage, which is not queued, grouped or escalated, and
 * is listed for the Guide Admin; an agent who finds it through the customer can still work and escalate it. Each test
 * uses its own unknown code and new customers. The scheduler is off: the test runs the monitor job itself.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class TriageIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private MonitorJob monitorJob;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;

    private String code;

    @BeforeEach
    void setUp()
    {
        code = "ERR_TRI_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    @Test
    void unknownCode_opensTriageTickets_outOfQueueAndGrouping_listedForTheAdmin() throws Exception
    {
        // five customers in a few minutes: with a rule this would open an incident
        List<Long> customers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            customers.add(newCustomerId());
            errorEvent(customers.get(i), 10 - i, "Card token expired");
        }
        errorEvent(customers.get(0), 1, "Card token expired again");   // a repeat joins the first customer's ticket

        monitorJob.run(JobTrigger.MANUAL);

        List<Map<String, Object>> tickets = jdbc.queryForList("SELECT t.ticket_number, t.triage, t.origin, t.title, "
                + "t.status, c.code AS category FROM tickets t JOIN ticket_categories c ON c.id = t.category_id "
                + "WHERE t.error_code = ?", code);
        assertThat(tickets).hasSize(5).allSatisfy(t -> {
            assertThat(t.get("triage")).isEqualTo(true);
            assertThat(t.get("origin")).isEqualTo("AUTO_CREATED");
            assertThat(t.get("category")).isEqualTo("UNKNOWN_ERROR");
            assertThat(t.get("title")).isEqualTo("Unknown error " + code);
            assertThat(t.get("status")).isEqualTo("NEW");
        });
        assertThat(jdbc.queryForList("SELECT outcome FROM detected_error_event WHERE error_code = ? AND ticket_id IS NOT NULL",
                String.class, code)).hasSize(6).containsOnly("UNKNOWN_CODE", "DUPLICATE")
                .filteredOn("DUPLICATE"::equals).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM incident WHERE error_code = ?", Long.class, code))
                .as("not grouped").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM incident_ticket it JOIN tickets t ON t.id = it.ticket_id "
                + "WHERE t.error_code = ?", Long.class, code)).isZero();

        // not in the agent queue
        String queue = mockMvc.perform(get("/api/tickets/queue").header(HttpHeaders.AUTHORIZATION, bearer(Role.AGENT)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> queued = JsonPath.read(queue, "$.tickets[*].errorCode");
        assertThat(queued).doesNotContain(code);

        // listed for the Guide Admin, grouped by code
        String triage = mockMvc.perform(get("/api/admin/triage").header(HttpHeaders.AUTHORIZATION, bearer(Role.GUIDE_ADMIN)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> mine = JsonPath.read(triage, "$.groups[?(@.errorCode == '" + code + "')]");
        assertThat(mine).hasSize(1);
        Map<String, Object> group = mine.get(0);
        assertThat(group.get("ticketCount")).isEqualTo(5);
        assertThat(group.get("customerCount")).isEqualTo(5);
        assertThat(group.get("eventCount")).isEqualTo(6);
        assertThat((List<String>) group.get("platforms")).containsExactly("MOBILE");
        assertThat((List<String>) group.get("services")).containsExactly("PAYMENTS");
        assertThat(group.get("sampleMessage")).isEqualTo("Card token expired again");
        assertThat((List<?>) group.get("tickets")).hasSize(5);
        assertThat((Integer) JsonPath.read(triage, "$.ticketCount")).isGreaterThanOrEqualTo(5);
    }

    @Test
    void agentFindsTheTriageTicketThroughTheCustomer_andCanEscalateIt() throws Exception
    {
        long customerId = newCustomerId();
        errorEvent(customerId, 2, "Wallet sync failed");
        monitorJob.run(JobTrigger.MANUAL);
        long number = jdbc.queryForObject("SELECT ticket_number FROM tickets WHERE error_code = ? AND triage",
                Long.class, code);

        String agent = bearer(Role.AGENT);
        String cifNumber = jdbc.queryForObject("SELECT cif FROM customers WHERE id = ?", String.class, customerId)
                .replace("CIF-", "");
        postJson(agent, "/api/customers/" + cifNumber + "/verify",
                "{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}").andExpect(status().isOk());
        mockMvc.perform(get("/api/customers/" + cifNumber + "/tickets").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets[*].number", hasItem("#" + number)))
                .andExpect(jsonPath("$.tickets[?(@.number == '#" + number + "')].triage", contains(true)));
        mockMvc.perform(get("/api/tickets/" + number).header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.triage").value(true))
                .andExpect(jsonPath("$.category").value("Unclassified / Unknown error"));

        postJson(agent, "/api/tickets/" + number + "/steps", "{\"step\":\"PICK_UP_TICKET\"}").andExpect(status().isOk());
        postJson(agent, "/api/tickets/" + number + "/escalation",
                "{\"reason\":\"Unknown wallet error, customer cannot pay.\",\"urgency\":\"HIGH\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticketStatus").value("ESCALATED"));
    }

    @Test
    void onlyTheGuideAdminSeesTriage() throws Exception
    {
        for (Role role : List.of(Role.AGENT, Role.REVIEWER)) {
            mockMvc.perform(get("/api/admin/triage").header(HttpHeaders.AUTHORIZATION, bearer(role)))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/admin/triage")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/triage").header(HttpHeaders.AUTHORIZATION, bearer(Role.GUIDE_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups").isArray());
    }

    // ---- helpers ----

    private void errorEvent(long customerId, int minutesAgo, String message)
    {
        jdbc.update("INSERT INTO detected_error_event (customer_id, error_code, platform, service, message, "
                        + "correlation_id, occurred_at) VALUES (?, ?, 'MOBILE', 'PAYMENTS', ?, ?, "
                        + "now() - make_interval(mins => ?))",
                customerId, code, message, "TRI-" + UUID.randomUUID(), minutesAgo);
    }

    private long newCustomerId()
    {
        String cif = "CIF-" + ThreadLocalRandom.current().nextInt(800_000, 899_999);
        String mobile = String.format("+2093%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Triage Test', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now()) ON CONFLICT DO NOTHING",
                cif, nid, mobile);
        return jdbc.queryForObject("SELECT id FROM customers WHERE cif = ?", Long.class, cif);
    }

    private String bearer(Role role)
    {
        StringBuilder letters = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            letters.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        String username = "triage." + letters;
        String mobile = String.format("+2094%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Triage Test", username + "@test.local",
                mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }

    private ResultActions postJson(String token, String url, String body) throws Exception
    {
        return mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
