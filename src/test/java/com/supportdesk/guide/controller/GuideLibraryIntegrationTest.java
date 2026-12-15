package com.supportdesk.guide.controller;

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
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E7-S1 and E7-S3 against the real database and the local guide seed. */
@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class GuideLibraryIntegrationTest
{
    // From the local seed: a retired v1, the live v2 and a draft v3, matching LOGIN_FAILED and ERR_AUTH_503.
    private static final String LOGIN_GUIDE = "Login failed: server error";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;

    @Test
    void library_listsEachGuideWithItsVersionsMatchRulesAndRuns() throws Exception
    {
        List<Map<String, Object>> guides = JsonPath.read(library(token(Role.GUIDE_ADMIN)), "$");

        assertThat(guides).hasSizeGreaterThanOrEqualTo(3);
        Map<String, Object> login = named(guides, LOGIN_GUIDE);
        assertThat(login.get("liveVersion")).isEqualTo(2);
        assertThat(login.get("openVersion")).isEqualTo(3);
        assertThat(login.get("openVersionState")).isEqualTo("DRAFT");

        // The resolve rate is RESOLVED out of the runs that finished; it is null, not 0%, until one has finished.
        // Other tests also run the seeded guides, so only the shape is asserted here.
        int runs = ((Number) login.get("runs")).intValue();
        int completed = ((Number) login.get("completedRuns")).intValue();
        assertThat(completed).isLessThanOrEqualTo(runs);
        if (completed == 0) {
            assertThat(login.get("resolveRatePercent")).isNull();
        } else {
            assertThat(((Number) login.get("resolveRatePercent")).intValue()).isBetween(0, 100);
        }

        Map<String, Object> rules = (Map<String, Object>) login.get("matchRules");
        assertThat(rules.get("categoryCode")).isEqualTo("LOGIN_FAILED");
        assertThat((List<String>) rules.get("platforms")).containsExactlyInAnyOrder("MOBILE", "WEB");
        assertThat((List<String>) rules.get("errorCodes")).containsExactly("ERR_AUTH_503");
    }

    @Test
    void guideDetail_readsLiveAndOpenVersionsForAReviewer() throws Exception
    {
        long guideId = guideId(LOGIN_GUIDE);

        mockMvc.perform(get("/api/library/guides/" + guideId).header(HttpHeaders.AUTHORIZATION, token(Role.REVIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value(LOGIN_GUIDE))
                .andExpect(jsonPath("$.liveVersion.versionNumber").value(2))
                .andExpect(jsonPath("$.liveVersion.state").value("LIVE"))
                .andExpect(jsonPath("$.liveVersion.tree.start").value("app-version"))
                .andExpect(jsonPath("$.liveVersion.problems", hasSize(0)))
                .andExpect(jsonPath("$.openVersion.versionNumber").value(3))
                .andExpect(jsonPath("$.openVersion.state").value("DRAFT"));
    }

    @Test
    void problems_areEmptyForAStoredVersionThatIsSound() throws Exception
    {
        long guideId = guideId(LOGIN_GUIDE);

        mockMvc.perform(get("/api/admin/guides/" + guideId + "/versions/2/problems")
                        .header(HttpHeaders.AUTHORIZATION, token(Role.GUIDE_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void problems_are404ForAVersionThatDoesNotExist() throws Exception
    {
        long guideId = guideId(LOGIN_GUIDE);

        mockMvc.perform(get("/api/admin/guides/" + guideId + "/versions/99/problems")
                        .header(HttpHeaders.AUTHORIZATION, token(Role.GUIDE_ADMIN)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GUIDE_VERSION_NOT_FOUND"));
    }

    @Test
    void libraryIsClosedToAgentsAndProblemsAreClosedToReviewers() throws Exception
    {
        long guideId = guideId(LOGIN_GUIDE);

        mockMvc.perform(get("/api/library/guides").header(HttpHeaders.AUTHORIZATION, token(Role.AGENT)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/guides/" + guideId + "/versions/2/problems")
                        .header(HttpHeaders.AUTHORIZATION, token(Role.REVIEWER)))
                .andExpect(status().isForbidden());
    }

    private String library(String token) throws Exception
    {
        return mockMvc.perform(get("/api/library/guides").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private long guideId(String title) throws Exception
    {
        List<Map<String, Object>> guides = JsonPath.read(library(token(Role.GUIDE_ADMIN)), "$");
        return ((Number) named(guides, title).get("id")).longValue();
    }

    private static Map<String, Object> named(List<Map<String, Object>> guides, String title)
    {
        return guides.stream().filter(guide -> title.equals(guide.get("title"))).findFirst()
                .orElseThrow(() -> new AssertionError("The library does not list the seeded guide '" + title + "'."));
    }

    private String token(Role role)
    {
        String username = TestUsernames.unique(role.name().toLowerCase().replace("_", ""));
        String mobile = String.format("+2098%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User user = userRepository.save(new User(username, "$2a$10$unused", "Guide Library Test",
                username + "@test.local", mobile, role));
        return "Bearer " + jwtService.generateToken(user).token();
    }
}
