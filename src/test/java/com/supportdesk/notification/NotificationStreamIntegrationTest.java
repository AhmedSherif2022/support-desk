package com.supportdesk.notification;

import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.service.NotificationService;
import com.supportdesk.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static com.supportdesk.notification.enums.NotificationType.SLA_WARNING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E9-S2: who hears what on GET /api/notifications/stream, what a reconnect brings back, and when a stream ends. */
@SpringBootTest(properties = "supportdesk.monitor.enabled=false")
@AutoConfigureMockMvc
class NotificationStreamIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private NotificationService notificationService;
    @Autowired private NotificationStreamService streamService;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private TransactionTemplate transaction;

    @Test
    void aNewNotificationReachesEveryScreenOfItsRecipient_andNobodyElses() throws Exception
    {
        User mona = newUser(Role.AGENT);
        MvcResult desk = open(mona, null);
        MvcResult laptop = open(mona, null);
        MvcResult omar = open(newUser(Role.AGENT), null);

        notifyUser(mona, "SLA warning on #2001");

        for (MvcResult screen : List.of(desk, laptop)) {
            assertThat(sent(screen)).startsWith("id:0\n:connected\n\n")
                    .contains("id:" + lastId(mona) + "\n").contains("event:notification\n")
                    .contains("\"title\":\"SLA warning on #2001\"").contains("\"ticketNumber\":\"#2001\"")
                    .contains("\"unread\":true");
        }
        assertThat(sent(omar)).doesNotContain("event:");
    }

    @Test
    void aReconnectBringsBackWhatWasMissed_oldestFirst_thenGoesOnLive() throws Exception
    {
        User mona = newUser(Role.AGENT);
        notifyUser(mona, "Seen");
        long seen = lastId(mona);
        notifyUser(mona, "Missed 1");
        notifyUser(newUser(Role.AGENT), "Not hers");
        notifyUser(mona, "Missed 2");

        MvcResult back = open(mona, String.valueOf(seen));
        notifyUser(mona, "Live again");

        assertThat(sent(back)).containsSubsequence("Missed 1", "Missed 2", "Live again")
                .doesNotContain("Seen").doesNotContain("Not hers");
        // a first connection starts from now, and says where that is: enough to reconnect from before anything arrives
        assertThat(sent(open(mona, null))).isEqualTo("id:" + lastId(mona) + "\n:connected\n\n");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL",
                Long.class, mona.getId())).isEqualTo(4);                         // the stream marks nothing read
    }

    @Test
    void aGuidePublishReachesAgentsOnly_onTheSameStream_withoutAnId() throws Exception
    {
        MvcResult agent = open(newUser(Role.AGENT), null);
        MvcResult reviewer = open(newUser(Role.REVIEWER), null);

        transaction.executeWithoutResult(tx -> {
            events.publishEvent(new GuidePublishedEvent(987_655L, "Reset the PIN", 2, Instant.now()));
            assertThat(sent(agent)).doesNotContain("event:");                    // nothing before the commit
        });

        String guideUpdated = sent(agent).lines().dropWhile(line -> !line.equals("event:guide-updated"))
                .skip(1).findFirst().orElseThrow();
        assertThat(guideUpdated).startsWith("data:").contains("\"guideId\":987655").contains("\"versionNumber\":2");
        assertThat(sent(agent)).contains("event:notification").contains("GUIDE_UPDATED");   // the stored one, with an id
        assertThat(sent(reviewer)).doesNotContain("event:");
    }

    @Test
    void loggingOutEndsTheUsersStreams_andTheHeartbeatKeepsTheOthers() throws Exception
    {
        User mona = newUser(Role.AGENT);
        MvcResult hers = open(mona, null);
        MvcResult other = open(newUser(Role.TEAM_LEADER), null);

        mockMvc.perform(post("/api/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer(mona)))
                .andExpect(status().isNoContent());
        streamService.heartbeat();
        notifyUser(mona, "After logout");

        assertThat(sent(hers)).isEqualTo("id:0\n:connected\n\n");
        assertThat(sent(other)).isEqualTo("id:0\n:connected\n\n:heartbeat\n\n");
        // When a stream ends Spring dispatches the request again, without the login filter: not denied.
        mockMvc.perform(asyncDispatch(hers)).andExpect(status().isOk());
    }

    @Test
    void needsALogin_andANumericLastEventId_andABrowserMaySendIt() throws Exception
    {
        mockMvc.perform(get("/api/notifications/stream")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/notifications/stream").header("Last-Event-ID", "abc")
                        .accept(MediaType.TEXT_EVENT_STREAM)                    // the error is JSON all the same
                        .header(HttpHeaders.AUTHORIZATION, bearer(newUser(Role.AGENT))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_ERROR"));
        mockMvc.perform(options("/api/notifications/stream").header(HttpHeaders.ORIGIN, "http://localhost:4200")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization, last-event-id"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                        containsStringIgnoringCase("last-event-id")));
    }

    // ---- helpers ----

    private MvcResult open(User user, String lastEventId) throws Exception
    {
        var request = get("/api/notifications/stream").header(HttpHeaders.AUTHORIZATION, bearer(user));
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        return mockMvc.perform(request).andExpect(request().asyncStarted()).andReturn();
    }

    private static String sent(MvcResult stream)
    {
        return new String(stream.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private void notifyUser(User user, String title)
    {
        notificationService.notifyUsers(List.of(user.getId()),
                NotificationMessage.forTicket(SLA_WARNING, 2001L, title, null));
    }

    private long lastId(User user)
    {
        return jdbc.queryForObject("SELECT MAX(id) FROM notifications WHERE recipient_id = ?", Long.class, user.getId());
    }

    private String bearer(User user)
    {
        return "Bearer " + jwtService.generateToken(userRepository.findById(user.getId()).orElseThrow()).token();
    }

    private User newUser(Role role)
    {
        String username = TestUsernames.unique("stream");
        return userRepository.save(new User(username, "$2a$10$unused", "Stream Test", username + "@test.local",
                String.format("+2093%08d", ThreadLocalRandom.current().nextInt(100_000_000)), role));
    }
}
