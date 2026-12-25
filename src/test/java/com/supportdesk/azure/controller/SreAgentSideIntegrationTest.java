package com.supportdesk.azure.controller;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.audit.entity.AuditLog;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.repository.AuditLogRepository;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.azure.client.AzureDevOpsClient;
import com.supportdesk.azure.client.FakeAzureDevOpsClient;
import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.service.AzureEventProcessor;
import com.supportdesk.azure.service.OutboxWorker;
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
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E5 Member 3 against the real database and the in-memory Azure DevOps (mode FAKE): the read-only SRE panel (S5),
 * Ask SRE for an update (S6), confirming the fix with the customer (S7), and the escalation dialog preview (S2 data).
 * Azure's side is played by {@link AzureEventProcessor#process}, the same call the webhook makes.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SreAgentSideIntegrationTest
{
    private static final String NUMBER = "100101";                       // Ahmed Ali, CIF-100101 (local seed)

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private OutboxWorker worker;
    @Autowired private AzureEventProcessor azureEvents;
    @Autowired private AzureDevOpsClient client;
    @Autowired private AzureDevOpsProperties azureProps;

    private FakeAzureDevOpsClient azure;
    private String agent;
    private long baseline;

    @BeforeEach
    void setUp()
    {
        azure = (FakeAzureDevOpsClient) client;
        azure.setAvailable(true);
        agent = tokenFor(Role.AGENT);
        baseline = auditLogRepository.findAll().stream().mapToLong(AuditLog::getId).max().orElse(0);
    }

    // ---- S5: the read-only SRE panel ----

    @Test
    void thePanelShowsWhatSreReportsAndNothingBeforeTheEscalation() throws Exception
    {
        long ticket = troubleshootingTicket();
        panel(ticket).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ESCALATION_NOT_FOUND"));

        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", "Fix found, deploying at 14:00.", null);

        panel(ticket).andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketStatus").value("WITH_SRE"))
                .andExpect(jsonPath("$.workItemNumber").value(workItem))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncLabel").value("synced"))
                .andExpect(jsonPath("$.revision").isNumber())
                .andExpect(jsonPath("$.sreState").value("Active"))
                .andExpect(jsonPath("$.owner").value("Karim Adel"))
                .andExpect(jsonPath("$.latestPublicUpdate").value("Fix found, deploying at 14:00."))
                .andExpect(jsonPath("$.escalationReason").value("Debited but not credited; guide reached escalate."))
                .andExpect(jsonPath("$.urgency").value("HIGH"))
                .andExpect(jsonPath("$.incidentId").doesNotExist())
                .andExpect(jsonPath("$.canAskForUpdate").value(true))
                .andExpect(jsonPath("$.askAgainAt").doesNotExist())
                .andExpect(jsonPath("$.canConfirmFix").value(false));
    }

    // ---- S6: Ask SRE for an update ----

    @Test
    void askingSreForAnUpdatePostsOneCommentAnHourWithoutCustomerData() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);

        askForUpdate(ticket, "{\"note\":\"Ahmed Ali (CIF-100101) calls again, mobile 01001234567.\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lastUpdateRequestedAt").isNotEmpty())
                .andExpect(jsonPath("$.canAskForUpdate").value(false))
                .andExpect(jsonPath("$.askAgainAt").isNotEmpty());
        worker.runOnce();                                                   // the comment goes out through the outbox
        String comment = lastCommentAbout(ticket);
        assertThat(comment).contains("asks for an update", "#" + ticket)
                .doesNotContain("100101", "01001234567").doesNotContainIgnoringCase("ahmed ali");
        assertThat(newAudit(AuditAction.SRE_UPDATE_REQUESTED)).extracting(AuditLog::getEntityId)
                .containsExactly(String.valueOf(ticket));
        mockMvc.perform(get("/api/tickets/" + ticket + "/timeline").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(jsonPath("$.items[*].action", hasItem("SRE_UPDATE_REQUESTED")));   // "the timeline records it"

        askForUpdate(ticket, "{}").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("SRE_UPDATE_TOO_SOON"))
                .andExpect(jsonPath("$.retryAt").isNotEmpty())
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

        jdbc.update("UPDATE escalation SET last_update_requested_at = now() - interval '61 minutes' "
                + "WHERE ticket_id = (SELECT id FROM tickets WHERE ticket_number = ?)", ticket);
        askForUpdate(ticket, null).andExpect(status().isCreated());               // an hour later: allowed, no body needed
    }

    @Test
    void askingIsRefusedBeforeSreHasItAndForATicketThatFollowsAnIncident() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        askForUpdate(ticket, "{}").andExpect(status().isUnprocessableEntity())      // still ESCALATED
                .andExpect(jsonPath("$.code").value("SRE_UPDATE_NOT_ALLOWED"));

        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        long incident = incidentFollowedBy(ticket);
        askForUpdate(ticket, "{}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SRE_UPDATE_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value("This ticket follows incident #" + incident
                        + ": wait for the incident fix."));
        panel(ticket).andExpect(jsonPath("$.incidentId").value(incident))
                .andExpect(jsonPath("$.canAskForUpdate").value(false));
        ticket(ticket).andExpect(jsonPath("$.nextAction").value("WAIT_FOR_SRE"));
    }

    // ---- S7: confirm the fix with the customer ----

    @Test
    void theCustomerConfirmsTheFixAndTheTicketResolves() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        azureSays(ticket, workItem, "Resolved", null, null, "Core banking credit job was stuck; restarted.");

        ticket(ticket).andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.nextAction").value("CONFIRM_FIX"))
                .andExpect(jsonPath("$.nextActionLabel").value("Call and confirm"));
        panel(ticket).andExpect(jsonPath("$.canConfirmFix").value(true))
                .andExpect(jsonPath("$.rcaSummary").value("Core banking credit job was stuck; restarted."));

        review(ticket, "{\"step\":\"REVIEWER_APPROVES\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));
        assertThat(newAudit(AuditAction.FIX_CONFIRMED)).extracting(AuditLog::getEntityId)
                .containsExactly(String.valueOf(ticket));
    }

    @Test
    void stillNotWorkingSendsAReopenCommentAndWaitsUntilSreReopensTheWorkItem() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        azureSays(ticket, workItem, "Resolved", null, null, "Restarted the credit job.");

        review(ticket, "{\"step\":\"REVIEWER_REJECTS\",\"reason\":\"Ahmed Ali (CIF-100101) still sees no credit.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REOPENED"))
                .andExpect(jsonPath("$.nextActionLabel").value("Wait for SRE"));
        worker.runOnce();
        assertThat(lastCommentAbout(ticket)).startsWith(workItem + ": ").contains("did not work", "still sees no credit")
                .doesNotContain("100101").doesNotContainIgnoringCase("ahmed ali");
        assertThat(newAudit(AuditAction.FIX_REJECTED)).singleElement()
                .satisfies(log -> assertThat(log.getAfterState()).contains("\"sentToSre\":true"));

        // The work item is still Resolved in Azure: a newer revision of it (our comment, an SRE edit) must not undo the reject.
        azureSays(ticket, workItem, "Resolved", null, null, "Restarted the credit job.");
        ticket(ticket).andExpect(jsonPath("$.status").value("REOPENED"));

        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);        // SRE reopens it (Bug workflow: Active)
        panel(ticket).andExpect(jsonPath("$.ticketStatus").value("WITH_SRE"))
                .andExpect(jsonPath("$.canAskForUpdate").value(true));
    }

    @Test
    void rejectingTheFixOfAnIncidentTicketTellsTheIncidentWorkItem() throws Exception
    {
        String code = uniqueErrorCode();
        long incident = openIncident(code);
        long ticket = troubleshootingTicket(code);
        mockMvc.perform(get("/api/tickets/" + ticket + "/escalation/preview").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(jsonPath("$.joinsIncident").value(true))
                .andExpect(jsonPath("$.incidentId").value(incident))
                .andExpect(jsonPath("$.workItemNumber").doesNotExist())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith(
                        "This ticket will join open incident #" + incident)));

        long workItem = escalateAndSync(ticket);                                    // the incident's work item
        assertThat(jdbc.queryForObject("SELECT work_item_id FROM incident WHERE id = ?", Long.class, incident))
                .isEqualTo(workItem);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        azureSays(ticket, workItem, "Resolved", null, null, "Gateway timeout raised.");
        review(ticket, "{\"step\":\"REVIEWER_REJECTS\",\"reason\":\"Still failing for the customer.\"}")
                .andExpect(jsonPath("$.status").value("REOPENED"));
        worker.runOnce();
        assertThat(lastCommentAbout(ticket)).startsWith(workItem + ": ").contains("Still failing");
    }

    @Test
    void aTicketWithNoWorkItemIsReopenedWithoutTellingSre() throws Exception
    {
        long ticket = troubleshootingTicket();
        jdbc.update("UPDATE tickets SET status = 'IN_REVIEW' WHERE ticket_number = ?", ticket);   // never escalated
        review(ticket, "{\"step\":\"REVIEWER_REJECTS\",\"reason\":\"Still failing.\"}")
                .andExpect(jsonPath("$.status").value("REOPENED"));
        assertThat(newAudit(AuditAction.FIX_REJECTED)).singleElement()
                .satisfies(log -> assertThat(log.getAfterState()).contains("\"sentToSre\":false"));
    }

    @Test
    void aTicketGroupedIntoAnIncidentAfterItsEscalationWaitsForTheIncident() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        jdbc.update("UPDATE tickets SET sla_due_at = now() - interval '1 minute' WHERE ticket_number = ?", ticket);
        String number = "#" + ticket;
        mockMvc.perform(get("/api/tickets/queue?chip=AT_RISK").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(jsonPath("$.tickets[?(@.number == '" + number + "')].nextAction").value(hasItem("ASK_SRE_FOR_UPDATE")));

        long incident = openIncident(uniqueErrorCode());                    // E6-S3: the monitor groups it afterwards
        jdbc.update("INSERT INTO incident_ticket (incident_id, ticket_id, linked_at) "
                + "SELECT ?, id, now() FROM tickets WHERE ticket_number = ?", incident, ticket);
        mockMvc.perform(get("/api/tickets/queue?chip=AT_RISK").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(jsonPath("$.tickets[?(@.number == '" + number + "')].nextAction").value(hasItem("WAIT_FOR_SRE")));
        ticket(ticket).andExpect(jsonPath("$.nextAction").value("WAIT_FOR_SRE"));
        panel(ticket).andExpect(jsonPath("$.incidentId").value(incident))
                .andExpect(jsonPath("$.canAskForUpdate").value(false));
        askForUpdate(ticket, "{}").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aCommentAzureNeverTakesLeavesTheEscalationSynced() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        askForUpdate(ticket, "{}").andExpect(status().isCreated());
        jdbc.update("UPDATE azure_outbox SET attempts = ? WHERE operation = 'ADD_COMMENT' AND status = 'PENDING' "
                + "AND aggregate_id = (SELECT id FROM tickets WHERE ticket_number = ?)", maxAttempts() - 1, ticket);
        azure.setAvailable(false);
        try {
            worker.runOnce();                                                         // the last attempt fails
        } finally {
            azure.setAvailable(true);
        }
        assertThat(jdbc.queryForObject("SELECT status FROM azure_outbox WHERE operation = 'ADD_COMMENT' "
                + "AND aggregate_id = (SELECT id FROM tickets WHERE ticket_number = ?)", String.class, ticket))
                .isEqualTo("FAILED");
        panel(ticket).andExpect(jsonPath("$.syncStatus").value("SYNCED"));
    }

    @Test
    void aNoteOver500CharactersIsRefused() throws Exception
    {
        long ticket = troubleshootingTicket();
        long workItem = escalateAndSync(ticket);
        azureSays(ticket, workItem, "Active", "Karim Adel", null, null);
        askForUpdate(ticket, "{\"note\":\"" + "x".repeat(501) + "\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ---- the escalation dialog ----

    @Test
    void thePreviewSaysANewWorkItemWillBeMadeWhenNoIncidentIsOpen() throws Exception
    {
        long ticket = troubleshootingTicket();
        mockMvc.perform(get("/api/tickets/" + ticket + "/escalation/preview").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.joinsIncident").value(false))
                .andExpect(jsonPath("$.incidentId").doesNotExist())
                .andExpect(jsonPath("$.message").value("A new SRE work item will be created for this ticket."));
    }

    /** Login tickets are in the category AUTHENTICATION, their incidents are stored under the service AUTH. */
    @Test
    void aLoginTicketJoinsItsIncident_untilSreHasFinishedIt() throws Exception
    {
        String code = uniqueErrorCode();
        long ticket = troubleshootingTicket(code);
        jdbc.update("UPDATE tickets SET category_id = (SELECT id FROM ticket_categories WHERE code = 'LOGIN_FAILED') "
                + "WHERE ticket_number = ?", ticket);
        long incident = openIncident(code);
        jdbc.update("UPDATE incident SET service = 'AUTH', azure_state = 'Active' WHERE id = ?", incident);
        preview(ticket).andExpect(jsonPath("$.joinsIncident").value(true)).andExpect(jsonPath("$.incidentId").value(incident));

        // Still OPEN in the portal, but its work item is done: joining it would never reach SRE.
        jdbc.update("UPDATE incident SET azure_state = 'Resolved' WHERE id = ?", incident);
        preview(ticket).andExpect(jsonPath("$.joinsIncident").value(false));
    }

    @Test
    void aTicketGroupedIntoAnOpenIncidentJoinsIt_whateverItsOwnCode() throws Exception
    {
        long ticket = troubleshootingTicket();
        long incident = openIncident(uniqueErrorCode());
        jdbc.update("INSERT INTO incident_ticket (incident_id, ticket_id, linked_at) "
                + "SELECT ?, id, now() FROM tickets WHERE ticket_number = ?", incident, ticket);
        preview(ticket).andExpect(jsonPath("$.joinsIncident").value(true)).andExpect(jsonPath("$.incidentId").value(incident));
    }

    @Test
    void onlyAgentsSeeThePanel() throws Exception
    {
        long ticket = troubleshootingTicket();
        mockMvc.perform(get("/api/tickets/" + ticket + "/sre-panel").header(HttpHeaders.AUTHORIZATION, tokenFor(Role.REVIEWER)))
                .andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private ResultActions preview(long ticket) throws Exception
    {
        return mockMvc.perform(get("/api/tickets/" + ticket + "/escalation/preview").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk());
    }

    private long escalateAndSync(long ticket) throws Exception
    {
        postJson("/api/tickets/" + ticket + "/escalation",
                "{\"reason\":\"Debited but not credited; guide reached escalate.\",\"urgency\":\"HIGH\"}")
                .andExpect(status().isCreated());
        worker.runOnce();
        String json = mockMvc.perform(get("/api/tickets/" + ticket + "/escalation").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.workItemId")).longValue();
    }

    /** Azure's side: the next revision of the work item, as the webhook would deliver it. */
    private void azureSays(long ticket, long workItem, String state, String owner, String publicComment, String rca)
    {
        Integer revision = jdbc.queryForObject("SELECT azure_revision FROM escalation e JOIN tickets t ON t.id = e.ticket_id "
                + "WHERE t.ticket_number = ?", Integer.class, ticket);
        azureEvents.process(new AzureWorkItemEvent(workItem, (revision == null ? 0 : revision) + 1, state, owner,
                publicComment, rca), "WEBHOOK");
    }

    /** An OPEN incident on TRANSFERS with its own error code, so only tickets made with that code can join it. */
    private long openIncident(String code)
    {
        return jdbc.queryForObject("INSERT INTO incident (error_code, platform, service, status, first_occurred_at, "
                + "last_occurred_at, created_at, updated_at) VALUES (?, 'MOBILE', 'TRANSFERS', 'OPEN', now(), now(), "
                + "now(), now()) RETURNING id", Long.class, code);
    }

    private int maxAttempts()
    {
        return azureProps.outbox().maxAttempts();
    }

    /** An incident the ticket's escalation follows (E5-S2), not OPEN so no other ticket joins it. */
    private long incidentFollowedBy(long ticket)
    {
        String code = uniqueErrorCode();
        Long id = jdbc.queryForObject("INSERT INTO incident (error_code, platform, service, status, first_occurred_at, "
                + "last_occurred_at, created_at, updated_at) VALUES (?, 'MOBILE', 'TRANSFERS', 'SRE_FIXED', now(), now(), "
                + "now(), now()) RETURNING id", Long.class, code);
        jdbc.update("UPDATE escalation SET incident_id = ? WHERE ticket_id = (SELECT id FROM tickets WHERE ticket_number = ?)",
                id, ticket);
        return id;
    }

    private String lastCommentAbout(long ticket)
    {
        List<String> comments = azure.comments().stream().filter(c -> c.contains("#" + ticket)).toList();
        assertThat(comments).as("comments sent to Azure about #" + ticket).isNotEmpty();
        return comments.get(comments.size() - 1);
    }

    private long troubleshootingTicket() throws Exception
    {
        return troubleshootingTicket(uniqueErrorCode());     // its own code: never joins another test's open incident
    }

    private long troubleshootingTicket(String errorCode) throws Exception
    {
        postJson("/api/customers/" + NUMBER + "/verify", "{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}")
                .andExpect(status().isOk());
        String json = postJson("/api/tickets", "{\"cif\":\"" + NUMBER + "\",\"categoryCode\":\"TRANSFER_FAILED\","
                + "\"priority\":\"HIGH\",\"title\":\"Transfer failed\",\"description\":\"Transfer left the account but "
                + "never arrived.\",\"reference\":\"TRX-2026-00981\",\"platform\":\"MOBILE\",\"allowDuplicate\":true,"
                + "\"errorCode\":\"" + errorCode + "\"}")
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        long number = Long.parseLong(((String) JsonPath.read(json, "$.number")).replace("#", ""));
        postJson("/api/tickets/" + number + "/steps", "{\"step\":\"PICK_UP_TICKET\"}").andExpect(status().isOk());
        return number;
    }

    private static String uniqueErrorCode()
    {
        return "E5T_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private ResultActions panel(long ticket) throws Exception
    {
        return mockMvc.perform(get("/api/tickets/" + ticket + "/sre-panel").header(HttpHeaders.AUTHORIZATION, agent));
    }

    private ResultActions ticket(long ticket) throws Exception
    {
        return mockMvc.perform(get("/api/tickets/" + ticket).header(HttpHeaders.AUTHORIZATION, agent));
    }

    private ResultActions askForUpdate(long ticket, String body) throws Exception
    {
        var request = post("/api/tickets/" + ticket + "/sre-update-requests").header(HttpHeaders.AUTHORIZATION, agent);
        return mockMvc.perform(body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions review(long ticket, String body) throws Exception
    {
        return postJson("/api/review/tickets/" + ticket + "/steps", body);
    }

    private ResultActions postJson(String url, String body) throws Exception
    {
        return mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, agent)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private List<AuditLog> newAudit(AuditAction action)
    {
        return auditLogRepository.findAll().stream()
                .filter(a -> a.getId() > baseline && a.getAction() == action)
                .toList();
    }

    private String tokenFor(Role role)
    {
        String username = TestUsernames.unique("sre");
        String mobile = String.format("+2093%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Sre Test",
                username + "@test.local", mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
