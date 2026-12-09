package com.supportdesk.guide;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The E7 contract against the real database: the widened state and audit checks, and the two Member 1 follow-ups
 * (the library returns the guide's description, and a SCHEDULED version counts as the open version).
 */
@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class E7ContractIntegrationTest
{
    private static final String DESCRIPTION = "Written by the E7 contract test.";
    private static final String TREE = """
            {
              "start": "on",
              "steps": {
                "on": {
                  "question": "Is the card payment on?",
                  "answers": [ { "key": "yes", "label": "Yes", "outcome": "done" } ]
                }
              },
              "outcomes": {
                "done": { "type": "RESOLVED", "result": "It is on.", "customerScript": "Nothing to do." }
              }
            }
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;

    @Test
    void theStateCheckAcceptsScheduledAndKeepsTheStatesItHad()
    {
        assertThat(constraint("ck_guide_versions_state"))
                .contains("DRAFT", "IN_REVIEW", "SCHEDULED", "LIVE", "RETIRED");
    }

    @Test
    void theAuditCheckAcceptsEveryE7Action()
    {
        assertThat(constraint("ck_audit_logs_action")).contains("GUIDE_DRAFT_CREATED", "GUIDE_SUBMITTED",
                "GUIDE_SENT_BACK", "GUIDE_SELF_APPROVAL_BLOCKED", "GUIDE_SCHEDULED", "GUIDE_PUBLISHED",
                "GUIDE_ROLLED_BACK");
    }

    @Test
    void aScheduledVersionIsTheOpenVersionAndTheLibraryReturnsTheDescription() throws Exception
    {
        String title = "Scheduled guide " + ThreadLocalRandom.current().nextInt(1_000_000_000);
        long categoryId = jdbc.queryForObject("SELECT id FROM ticket_categories WHERE code = 'LOGIN_FAILED'",
                Long.class);
        long guideId = jdbc.queryForObject("INSERT INTO guides (title, description, category_id, created_at, updated_at) "
                + "VALUES (?, ?, ?, now(), now()) RETURNING id", Long.class, title, DESCRIPTION, categoryId);
        // The state check has to take SCHEDULED; the column did not exist before the E7 contract.
        jdbc.update("INSERT INTO guide_versions (guide_id, version_number, state, tree, publish_at, created_at, "
                + "updated_at) VALUES (?, 1, 'SCHEDULED', CAST(? AS jsonb), now() + interval '1 hour', now(), now())",
                guideId, TREE);

        Map<String, Object> guide = named(JsonPath.read(library(), "$"), title);

        assertThat(guide.get("description")).isEqualTo(DESCRIPTION);
        assertThat(guide.get("liveVersion")).isNull();
        assertThat(guide.get("openVersion")).isEqualTo(1);
        assertThat(guide.get("openVersionState")).isEqualTo("SCHEDULED");
    }

    private String library() throws Exception
    {
        return mockMvc.perform(get("/api/library/guides").header(HttpHeaders.AUTHORIZATION, token(Role.GUIDE_ADMIN)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String constraint(String name)
    {
        return jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?",
                String.class, name);
    }

    private static Map<String, Object> named(List<Map<String, Object>> guides, String title)
    {
        return guides.stream().filter(guide -> title.equals(guide.get("title"))).findFirst()
                .orElseThrow(() -> new AssertionError("The library does not list the guide '" + title + "'."));
    }

    private String token(Role role)
    {
        String username = TestUsernames.unique(role.name().toLowerCase().replace("_", ""));
        String mobile = String.format("+2098%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "E7 Contract Test",
                username + "@test.local", mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
