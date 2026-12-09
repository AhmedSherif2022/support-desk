package com.supportdesk.health;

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

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Agent tickets reach Service health through their category: Authentication tickets count under AUTH, OTP tickets on
 * their own OTP row, App
 * crashing under MOBILE_APP. Against the real database, through the API.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class ServiceHealthTicketsIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;

    private String agent;

    @BeforeEach
    void newAgent()
    {
        String username = TestUsernames.unique("health");
        String mobile = String.format("+2094%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Service Health Test",
                username + "@test.local", mobile, Role.AGENT));
        agent = "Bearer " + jwtService.generateToken(user).token();
    }


    @Test
    void callersAboutOtpCountOnTheOtpRowAndACriticalOneIsANotice() throws Exception
    {
        int before = customers("OTP", "MOBILE");
        int loginBefore = customers("AUTH", "MOBILE");

        for (int i = 0; i < 4; i++) {
            agentTicket("OTP_NOT_RECEIVED", "MOBILE", "MEDIUM");
        }
        long critical = agentTicket("OTP_NOT_RECEIVED", "MOBILE", "CRITICAL");

        String panel = panel();
        assertThat(customers(panel, "OTP", "MOBILE")).isEqualTo(before + 5);
        assertThat(customers(panel, "AUTH", "MOBILE")).isEqualTo(loginBefore);          // Login is not touched
        assertThat(rowStatus(panel, "OTP", "MOBILE")).isIn("DEGRADED", "DOWN");      // 5+ customers in the window
        List<Integer> notices = JsonPath.read(panel,
                "$.services[?(@.service == 'OTP' && @.platform == 'MOBILE')].notices[*].ticketNumber");
        assertThat(notices).contains((int) critical);
    }

    @Test
    void appCrashesHaveTheirOwnMobileRowAndNoWebRow() throws Exception
    {
        int before = customers("MOBILE_APP", "MOBILE");
        agentTicket("APP_CRASHING", "MOBILE", "MEDIUM");

        String panel = panel();
        assertThat(customers(panel, "MOBILE_APP", "MOBILE")).isEqualTo(before + 1);
        List<Object> webRows = JsonPath.read(panel, "$.services[?(@.service == 'MOBILE_APP' && @.platform == 'WEB')]");
        assertThat(webRows).isEmpty();
    }

    @Test
    void anIncidentOpenedForOtpTurnsTheOtpRowDown() throws Exception
    {
        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() "
                + "WHERE status = 'OPEN' AND error_code = 'OTP_NOT_RECEIVED' AND platform = 'WEB'");
        long ticket = agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");

        String json = postJson("/api/incidents", "{\"title\":\"OTP not arriving\",\"categoryCode\":\"OTP_NOT_RECEIVED\","
                + "\"platform\":\"WEB\",\"ticketNumbers\":[" + ticket + "]}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(json, "$.service")).isEqualTo("OTP");
        int id = JsonPath.read(json, "$.id");

        String panel = panel();
        assertThat(rowStatus(panel, "OTP", "WEB")).isEqualTo("DOWN");
        List<List<Integer>> incidents = JsonPath.read(panel,
                "$.services[?(@.service == 'OTP' && @.platform == 'WEB')].openIncidentIds");
        assertThat(incidents.get(0)).contains(id);

        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() WHERE id = ?", id);
    }


    @Test
    void theRowStaysDownUntilEveryLinkedTicketIsResolvedThenComesBackWithANewTicket() throws Exception
    {
        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() "
                + "WHERE status = 'OPEN' AND error_code = 'OTP_NOT_RECEIVED' AND platform = 'WEB'");
        long first = agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");
        long second = agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");
        int id = JsonPath.read(postJson("/api/incidents", "{\"title\":\"OTP not arriving\",\"categoryCode\":"
                + "\"OTP_NOT_RECEIVED\",\"platform\":\"WEB\",\"ticketNumbers\":[" + first + "," + second + "]}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(otpWebIncidents()).contains(id);
        assertThat(rowStatus(panel(), "OTP", "WEB")).isEqualTo("DOWN");

        // one of the two tickets resolved: the outage is still on
        resolve(first);
        assertThat(otpWebIncidents()).contains(id);
        assertThat(rowStatus(panel(), "OTP", "WEB")).isEqualTo("DOWN");

        // every linked ticket resolved: the incident no longer turns the row DOWN
        resolve(second);
        assertThat(otpWebIncidents()).doesNotContain(id);
        assertThat(rowStatus(panel(), "OTP", "WEB")).isNotEqualTo("DOWN");
        assertThat(jdbc.queryForObject("SELECT status FROM incident WHERE id = ?", String.class, id))
                .isEqualTo("OPEN");                                                    // the incident itself stays open

        // a new OTP caller joins the still-OPEN incident at once: DOWN again
        agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");
        assertThat(otpWebIncidents()).contains(id);
        assertThat(rowStatus(panel(), "OTP", "WEB")).isEqualTo("DOWN");

        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() WHERE id = ?", id);
    }


    @Test
    void resolvingTheIncidentBringsTheRowBackToNormalAtOnce() throws Exception
    {
        jdbc.update("UPDATE incident SET status = 'RESOLVED', resolved_at = now() "
                + "WHERE status = 'OPEN' AND error_code = 'OTP_NOT_RECEIVED' AND platform = 'WEB'");
        long ticket = agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");
        int id = JsonPath.read(postJson("/api/incidents", "{\"title\":\"OTP not arriving\",\"categoryCode\":"
                + "\"OTP_NOT_RECEIVED\",\"platform\":\"WEB\",\"ticketNumbers\":[" + ticket + "]}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(rowStatus(panel(), "OTP", "WEB")).isEqualTo("DOWN");

        // the agent resolves the incident: the ticket itself is still open, but the outage is over
        postJson("/api/incidents/" + id + "/resolve", "{\"note\":\"SMS provider restored.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        assertThat(otpWebIncidents()).doesNotContain(id);
        assertThat(rowStatus(panel(), "OTP", "WEB")).isNotEqualTo("DOWN");
        assertThat(jdbc.queryForObject("SELECT status FROM tickets WHERE ticket_number = ?", String.class, ticket))
                .isEqualTo("NEW");

        // a new OTP caller does not join the resolved incident
        long later = agentTicket("OTP_NOT_RECEIVED", "WEB", "MEDIUM");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM incident_ticket it JOIN tickets t ON t.id = it.ticket_id "
                + "WHERE t.ticket_number = ?", Integer.class, later)).isZero();

        // resolving twice, or an unknown incident
        postJson("/api/incidents/" + id + "/resolve", "{}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INCIDENT_ALREADY_RESOLVED"));
        postJson("/api/incidents/987654321/resolve", "{}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INCIDENT_NOT_FOUND"));

        String audit = jdbc.queryForObject("SELECT after_state FROM audit_logs WHERE action = 'INCIDENT_RESOLVED' "
                + "AND entity_id = ? ORDER BY id DESC LIMIT 1", String.class, String.valueOf(id));
        assertThat(audit).contains("SMS provider restored.", "\"previousStatus\":\"OPEN\"");
    }


    // ---- helpers ----

    /** Pick up ticket, then Apply fix: TROUBLESHOOTING → RESOLVED, the agent's own steps. */
    private void resolve(long ticket) throws Exception
    {
        postJson("/api/tickets/" + ticket + "/steps", "{\"step\":\"PICK_UP_TICKET\"}").andExpect(status().isOk());
        postJson("/api/tickets/" + ticket + "/steps", "{\"step\":\"APPLY_FIX\"}").andExpect(status().isOk());
    }

    private List<Integer> otpWebIncidents() throws Exception
    {
        List<List<Integer>> ids = JsonPath.read(panel(),
                "$.services[?(@.service == 'OTP' && @.platform == 'WEB')].openIncidentIds");
        return ids.get(0);
    }

    /** A new verified customer with an open agent ticket in {@code category}; returns the ticket number. */
    private long agentTicket(String category, String platform, String priority) throws Exception
    {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(500_000, 599_999));
        String mobile = String.format("+2093%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, created_at, updated_at) "
                + "VALUES (?, 'Service Health Caller', ?, ?, '1990-01-01', 'RETAIL', 'EN', now(), now())", "CIF-" + number, nid, mobile);
        postJson("/api/customers/" + number + "/verify", "{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}")
                .andExpect(status().isOk());
        String json = postJson("/api/tickets", "{\"cif\":\"" + number + "\",\"categoryCode\":\"" + category + "\","
                + "\"priority\":\"" + priority + "\",\"title\":\"Service health test\",\"description\":\"Customer "
                + "reports the problem other callers have.\",\"platform\":\"" + platform + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(JsonPath.<String>read(json, "$.number").substring(1));
    }

    private String panel() throws Exception
    {
        return mockMvc.perform(get("/api/service-health").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private int customers(String service, String platform) throws Exception
    {
        return customers(panel(), service, platform);
    }

    private static int customers(String panel, String service, String platform)
    {
        List<Integer> values = JsonPath.read(panel, "$.services[?(@.service == '" + service + "' && @.platform == '"
                + platform + "')].distinctCustomers");
        assertThat(values).hasSize(1);
        return values.get(0);
    }

    private static String rowStatus(String panel, String service, String platform)
    {
        List<String> values = JsonPath.read(panel, "$.services[?(@.service == '" + service + "' && @.platform == '"
                + platform + "')].status");
        return values.get(0);
    }

    private ResultActions postJson(String url, String body) throws Exception
    {
        return mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, agent)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
