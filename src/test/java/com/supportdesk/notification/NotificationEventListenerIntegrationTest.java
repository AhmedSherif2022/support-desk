package com.supportdesk.notification;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.azure.enums.OutboxAggregate;
import com.supportdesk.azure.event.AzureWorkItemCreatedEvent;
import com.supportdesk.azure.event.SreResolvedEvent;
import com.supportdesk.azure.event.SreUpdateRequestedEvent;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.ticket.event.SlaAtRiskEvent;
import com.supportdesk.ticket.event.SlaBreachedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E9-S2 against the real database: each domain event becomes a notification for the right agent, and only after the
 * change it describes has committed. Every test publishes its events inside a transaction, the way the real publishers
 * do, so a listener that ran too early would be caught here.
 */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class NotificationEventListenerIntegrationTest
{
    /** A guide id no seeded or published guide can have, so another test's publish cannot land in these rows. */
    private static final long UNUSED_GUIDE = 987_654L;

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;

    private User agent;
    private String token;

    @BeforeEach
    void setUp()
    {
        agent = newUser();
        token = "Bearer " + jwtService.generateToken(agent).token();
    }


    @Test
    void everyEventAboutOneTicketReachesTheAgentItIsAssignedTo() throws Exception
    {
        long number = openTicket();
        long ticketId = ticketId(number);

        publish(new AzureWorkItemCreatedEvent(OutboxAggregate.TICKET, ticketId, "esc-1", 2045L, "New", 1));
        publish(new SreResolvedEvent(number, 2045L, "Expired certificate on the login service was renewed."));
        publish(new SlaAtRiskEvent(ticketId, number, 80, Instant.now()));
        publish(new SlaBreachedEvent(ticketId, number, 100, Instant.now()));

        assertThat(typesFor(agent, number))
                .containsExactly("WORK_ITEM_CREATED", "SRE_RESOLVED", "SLA_WARNING", "SLA_BREACHED");
        // The message opens the ticket, and the RCA SRE wrote is the body.
        assertThat(jdbc.queryForList("SELECT title FROM notifications WHERE ticket_number = ? ORDER BY id",
                String.class, number)).containsExactly(
                "Work item 2045 created for #" + number,
                "SRE resolved #" + number + ": call the customer to confirm",
                "SLA warning on #" + number,
                "SLA breached on #" + number);
        assertThat(jdbc.queryForObject("SELECT body FROM notifications WHERE ticket_number = ? AND type = 'SRE_RESOLVED'",
                String.class, number)).isEqualTo("Expired certificate on the login service was renewed.");
    }

    @Test
    void nothingIsWrittenBeforeTheChangeCommits() throws Exception
    {
        long number = openTicket();

        transaction.executeWithoutResult(tx -> {
            events.publishEvent(new SlaBreachedEvent(ticketId(number), number, 100, Instant.now()));
            assertThat(notifications(number)).isZero();        // still inside: the listener waits for the commit
        });

        assertThat(notifications(number)).isEqualTo(1);
    }

    @Test
    void anIncidentsWorkItemIsNotATicketsOwnEvent() throws Exception
    {
        long number = openTicket();

        publish(new AzureWorkItemCreatedEvent(OutboxAggregate.INCIDENT, ticketId(number), "inc-1", 3001L, "New", 1));

        assertThat(notifications(number)).isZero();
    }

    @Test
    void whenNoOneIsAssignedTheAgentWhoEscalatedIsTold() throws Exception
    {
        long number = openTicket();
        long ticketId = ticketId(number);
        User escalator = newUser();
        jdbc.update("UPDATE tickets SET assigned_agent_id = NULL WHERE id = ?", ticketId);
        jdbc.update("INSERT INTO escalation (ticket_id, reason, urgency, escalated_by_id, escalated_at, sync_status, "
                        + "created_at, updated_at) VALUES (?, 'SRE should look at this', 'HIGH', ?, now(), 'PENDING', "
                        + "now(), now())", ticketId, escalator.getId());

        publish(new SlaBreachedEvent(ticketId, number, 100, Instant.now()));

        assertThat(typesFor(escalator, number)).containsExactly("SLA_BREACHED");
        assertThat(notificationsFor(agent, number)).isZero();
    }

    @Test
    void aTicketWithNoAgentAndNoEscalationTellsNobody() throws Exception
    {
        long number = openTicket();
        jdbc.update("UPDATE tickets SET assigned_agent_id = NULL WHERE ticket_number = ?", number);

        publish(new SlaAtRiskEvent(ticketId(number), number, 80, Instant.now()));

        assertThat(notifications(number)).isZero();
    }

    @Test
    void aGuideGoingLiveTellsEveryAgent()
    {
        publish(new GuidePublishedEvent(UNUSED_GUIDE, "Reset the PIN", 2, Instant.now()));

        assertThat(jdbc.queryForList("SELECT type FROM notifications WHERE recipient_id = ? AND guide_id = ?",
                String.class, agent.getId(), UNUSED_GUIDE)).containsExactly("GUIDE_UPDATED");
    }

    @Test
    void aManualIncidentTellsTheOtherAgentsButNotTheOneWhoOpenedIt() throws Exception
    {
        String code = "E9N_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        jdbc.update("INSERT INTO error_rule (error_code, category_id, issue, priority, auto_escalate, active, "
                + "created_at, updated_at) SELECT ?, id, 'E9 notification test', 'HIGH', FALSE, TRUE, now(), now() "
                + "FROM ticket_categories WHERE code = 'LOGIN_FAILED'", code);
        User other = newUser();

        String created = mockMvc.perform(post("/api/incidents").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Mobile login down\",\"errorCode\":\"" + code + "\","
                                + "\"platform\":\"MOBILE\",\"service\":\"auth\",\"ticketNumbers\":[]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long incidentId = JsonPath.<Number>read(created, "$.id").longValue();

        assertThat(incidentTypesFor(other, incidentId)).containsExactly("INCIDENT_STARTED");
        assertThat(incidentTypesFor(agent, incidentId)).isEmpty();
    }

    /** The step saves the new SLA state, so the scheduler would never see this crossing. */
    @Test
    void aBreachFirstSeenByATicketStepIsStillAnnounced_once() throws Exception
    {
        long number = openTicket();
        jdbc.update("UPDATE tickets SET sla_due_at = now() - interval '1 minute' WHERE ticket_number = ?", number);

        for (String step : List.of("PICK_UP_TICKET", "REQUEST_DETAILS")) {
            mockMvc.perform(post("/api/tickets/" + number + "/steps").header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"step\":\"" + step + "\"}"))
                    .andExpect(status().isOk());
        }

        assertThat(typesFor(agent, number)).containsExactly("SLA_BREACHED");
    }

    // ---- the Team Leader (E9-S1) ----

    @Test
    void theAgentsLeaderHearsBreachesSreNudgesAndTheSearchLimit() throws Exception
    {
        User leader = leaderOf(agent);
        long number = openTicket();

        publish(new SlaAtRiskEvent(ticketId(number), number, 80, Instant.now()));             // the agent only
        publish(new SlaBreachedEvent(ticketId(number), number, 100, Instant.now()));
        publish(new SreUpdateRequestedEvent(number, 2045L, agent.getId(), Instant.now()));

        assertThat(typesFor(agent, number)).containsExactly("SLA_WARNING", "SLA_BREACHED");
        assertThat(typesFor(leader, number)).containsExactly("SLA_BREACHED", "SRE_UPDATE_REQUESTED");
        assertThat(jdbc.queryForObject("SELECT body FROM notifications WHERE recipient_id = ? AND type = 'SLA_BREACHED'",
                String.class, leader.getId())).startsWith("E9 Notification Test's ticket");
    }

    /** The refused search rolls back, so this one must not wait for a commit. */
    @Test
    void theLeaderHearsOnceWhenAnAgentReachesTheSearchLimit() throws Exception
    {
        User leader = leaderOf(agent);
        for (int i = 0; i < 30; i++) {
            search().andExpect(status().isOk());
        }
        search().andExpect(status().isTooManyRequests());
        search().andExpect(status().isTooManyRequests());

        assertThat(jdbc.queryForList("SELECT type FROM notifications WHERE recipient_id = ?", String.class,
                leader.getId())).containsExactly("SEARCH_RATE_LIMITED");
    }

    @Test
    void aLeaderWhoLeftOrChangedRoleIsNotTold() throws Exception
    {
        User leader = leaderOf(agent);
        long number = openTicket();
        jdbc.update("UPDATE users SET role = 'REVIEWER' WHERE id = ?", leader.getId());
        publish(new SlaBreachedEvent(ticketId(number), number, 100, Instant.now()));
        jdbc.update("UPDATE users SET role = 'TEAM_LEADER', active = FALSE WHERE id = ?", leader.getId());
        publish(new SlaBreachedEvent(ticketId(number), number, 100, Instant.now()));

        assertThat(notificationsFor(leader, number)).isZero();
        assertThat(typesFor(agent, number)).containsExactly("SLA_BREACHED", "SLA_BREACHED");   // the agent still is
    }

    // ---- helpers ----

    private User leaderOf(User member)
    {
        User leader = newUser(Role.TEAM_LEADER);
        member.assignTeamLeader(leader);
        userRepository.save(member);
        return leader;
    }

    private ResultActions search() throws Exception
    {
        return mockMvc.perform(get("/api/customers/search?q=000000000").header(HttpHeaders.AUTHORIZATION, token));
    }

    /** Publishes the way the real publishers do: inside the transaction that changes the data. */
    private void publish(Object event)
    {
        transaction.executeWithoutResult(tx -> events.publishEvent(event));
    }

    private long notifications(long ticketNumber)
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE ticket_number = ?", Long.class, ticketNumber);
    }

    private long notificationsFor(User user, long ticketNumber)
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND ticket_number = ?",
                Long.class, user.getId(), ticketNumber);
    }

    private List<String> typesFor(User user, long ticketNumber)
    {
        return jdbc.queryForList("SELECT type FROM notifications WHERE recipient_id = ? AND ticket_number = ? ORDER BY id",
                String.class, user.getId(), ticketNumber);
    }

    private List<String> incidentTypesFor(User user, long incidentId)
    {
        return jdbc.queryForList("SELECT type FROM notifications WHERE recipient_id = ? AND incident_id = ? ORDER BY id",
                String.class, user.getId(), incidentId);
    }

    private long ticketId(long ticketNumber)
    {
        return jdbc.queryForObject("SELECT id FROM tickets WHERE ticket_number = ?", Long.class, ticketNumber);
    }

    /** A new customer with a verified call and one open ticket, opened by this test's agent: so it is assigned to them. */
    private long openTicket() throws Exception
    {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(700_000, 799_999));
        String mobile = String.format("+2094%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        String nid = String.format("%014d", ThreadLocalRandom.current().nextLong(10_000_000_000_000L, 99_999_999_999_999L));
        jdbc.update("INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, "
                        + "preferred_language, created_at, updated_at) VALUES (?, 'Notification Test', ?, ?, "
                        + "'1990-01-01', 'RETAIL', 'EN', now(), now())", "CIF-" + number, nid, mobile);
        mockMvc.perform(post("/api/customers/" + number + "/verify").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/tickets").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cif\":\"CIF-" + number + "\",\"categoryCode\":\"LOGIN_FAILED\","
                                + "\"priority\":\"MEDIUM\",\"title\":\"Cannot log in\","
                                + "\"description\":\"Customer cannot log in like other callers today.\","
                                + "\"platform\":\"MOBILE\"}"))
                .andExpect(status().is2xxSuccessful());
        return jdbc.queryForObject("SELECT ticket_number FROM tickets WHERE customer_id = "
                + "(SELECT id FROM customers WHERE cif = ?)", Long.class, "CIF-" + number);
    }

    private User newUser()
    {
        return newUser(Role.AGENT);
    }

    private User newUser(Role role)
    {
        StringBuilder letters = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            letters.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        String username = "listener." + letters;
        String mobile = String.format("+2094%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "E9 Notification Test",
                username + "@test.local", mobile, role));
    }
}
