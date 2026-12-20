package com.supportdesk.notification;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.enums.NotificationType;
import com.supportdesk.notification.event.NotificationCreatedEvent;
import com.supportdesk.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static com.supportdesk.notification.enums.NotificationType.GUIDE_UPDATED;
import static com.supportdesk.notification.enums.NotificationType.SLA_WARNING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E9-S1 Member 1: who gets a row, the unread count, the latest 4, and opening the list marks it read. */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
@RecordApplicationEvents
class NotificationIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private NotificationService notificationService;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    @Autowired private ApplicationEvents events;

    @Test
    void summaryCountsUnread_latestFourNewestFirst_andOpeningTheListMarksThemRead() throws Exception
    {
        User mona = newUser(Role.AGENT);
        for (int i = 1; i <= 6; i++) {
            notifyTicket(mona, "Warning " + i);
        }

        // the summary never marks anything read
        for (int i = 0; i < 2; i++) {
            call(mona, "/api/notifications/summary").andExpect(status().isOk())
                    .andExpect(jsonPath("$.unreadCount").value(6))
                    .andExpect(jsonPath("$.latestUnread[*].title",
                            contains("Warning 6", "Warning 5", "Warning 4", "Warning 3")));
        }

        call(mona, "/api/notifications?size=5").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(6))
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].title").value("Warning 6"))
                .andExpect(jsonPath("$.items[0].type").value("SLA_WARNING"))
                .andExpect(jsonPath("$.items[0].ticketNumber").value("#2001"))
                .andExpect(jsonPath("$.items[0].incidentId").value(nullValue()))
                .andExpect(jsonPath("$.items[?(@.unread == true)]", hasSize(5)));   // still highlighted this once

        call(mona, "/api/notifications/summary")
                .andExpect(jsonPath("$.unreadCount").value(0))
                .andExpect(jsonPath("$.latestUnread", empty()));

        // one more arrives: only that one is new
        notifyTicket(mona, "Warning 7");
        call(mona, "/api/notifications/summary").andExpect(jsonPath("$.unreadCount").value(1));
        call(mona, "/api/notifications")
                .andExpect(jsonPath("$.items", hasSize(7)))
                .andExpect(jsonPath("$.items[?(@.unread == true)].title", contains("Warning 7")));
    }

    @Test
    void scrollingToALaterPageMarksNothingRead() throws Exception
    {
        User mona = newUser(Role.AGENT);
        notifyTicket(mona, "One");
        notifyTicket(mona, "Two");

        call(mona, "/api/notifications?page=1&size=1&sort=nosuchfield").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("One"))
                .andExpect(jsonPath("$.items[0].unread").value(true));
        call(mona, "/api/notifications/summary").andExpect(jsonPath("$.unreadCount").value(2));
    }

    @Test
    void everyoneSeesOnlyTheirOwn_andReadsOnlyTheirOwn() throws Exception
    {
        User mona = newUser(Role.AGENT);
        User omar = newUser(Role.AGENT);
        notificationService.notifyUsers(List.of(mona.getId(), omar.getId(), omar.getId()), ticket("For both"));
        notifyTicket(omar, "For Omar");

        call(mona, "/api/notifications").andExpect(jsonPath("$.items[*].title", contains("For both")));
        call(omar, "/api/notifications/summary").andExpect(jsonPath("$.unreadCount").value(2));
    }

    @Test
    void byRole_reachesActiveUsersOfThatRole_butNotTheOneWhoCausedIt()
    {
        User mona = newUser(Role.AGENT);
        User causer = newUser(Role.AGENT);
        User left = newUser(Role.AGENT);
        User admin = newUser(Role.GUIDE_ADMIN);
        jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", left.getId());

        NotificationMessage message = NotificationMessage.forGuide(GUIDE_UPDATED, 3L, "Guide updated", null);
        notificationService.notifyRole(Role.AGENT, message.causedBy(causer.getId()));
        notificationService.notifyUsers(List.of(left.getId(), causer.getId(), -1L), message.causedBy(causer.getId()));
        notificationService.notifyUsers(List.of(), message);

        assertThat(rows(mona)).isEqualTo(1);
        assertThat(rows(causer)).isZero();
        assertThat(rows(left)).isZero();
        assertThat(rows(admin)).isZero();
        assertThat(events.stream(NotificationCreatedEvent.class).filter(e -> e.recipientId().equals(mona.getId())))
                .singleElement().satisfies(e -> {
                    assertThat(e.notification().id()).isNotNull();
                    assertThat(e.notification().guideId()).isEqualTo(3L);
                });
    }

    /** How Members 2 and 3 call it: from a listener that runs after the ticket's own transaction has committed. */
    @Test
    void savedWhenCalledAfterCommit()
    {
        User mona = newUser(Role.AGENT);
        transaction.executeWithoutResult(tx -> TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization()
                {
                    @Override
                    public void afterCommit()
                    {
                        notifyTicket(mona, "After commit");
                    }
                }));
        assertThat(rows(mona)).isEqualTo(1);
    }

    /** The database check must know every type, and an overlong text is cut instead of lost. */
    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void everyTypeIsStored_andLongTextIsCut(NotificationType type) throws Exception
    {
        User mona = newUser(Role.AGENT);
        notificationService.notifyUsers(List.of(mona.getId()),
                NotificationMessage.of(type, "t".repeat(500), "b".repeat(5000)));

        String json = call(mona, "/api/notifications").andExpect(jsonPath("$.items[0].type").value(type.name()))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(json, "$.items[0].title")).hasSize(200);
        assertThat(JsonPath.<String>read(json, "$.items[0].body")).hasSize(1000);
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void openToEveryRole(Role role) throws Exception
    {
        User user = newUser(role);
        call(user, "/api/notifications").andExpect(status().isOk()).andExpect(jsonPath("$.items", empty()));
        call(user, "/api/notifications/summary").andExpect(status().isOk());
    }

    @Test
    void needsALogin() throws Exception
    {
        mockMvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/notifications/summary")).andExpect(status().isUnauthorized());
    }

    // ---- helpers ----

    private static NotificationMessage ticket(String title)
    {
        return NotificationMessage.forTicket(SLA_WARNING, 2001L, title, "80% of the SLA is used.");
    }

    private void notifyTicket(User user, String title)
    {
        notificationService.notifyUsers(List.of(user.getId()), ticket(title));
    }

    private long rows(User user)
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id = ?", Long.class, user.getId());
    }

    private ResultActions call(User user, String url) throws Exception
    {
        return mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION,
                "Bearer " + jwtService.generateToken(user).token()));
    }

    private User newUser(Role role)
    {
        StringBuilder letters = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            letters.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        String username = "notify." + letters;
        String mobile = String.format("+2095%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "Notify Test", username + "@test.local",
                mobile, role));
    }
}
