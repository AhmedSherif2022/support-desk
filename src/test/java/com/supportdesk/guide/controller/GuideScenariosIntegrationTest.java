package com.supportdesk.guide.controller;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.repository.GuideVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every path through every live guide (local seed, same trees as production), end to end through the API:
 * new ticket → start the guide (ticket goes to TROUBLESHOOTING) → answer each step → finish the run → the ticket's
 * new status. 10 scenarios: RESOLVED → RESOLVED, FOLLOW_UP → WAITING_ON_CUSTOMER, ESCALATE → ESCALATED.
 */
@SpringBootTest
@AutoConfigureMockMvc
class GuideScenariosIntegrationTest
{
    private static final String CIF = "CIF-100245";                       // Sara Mahmoud, local seed

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private GuideVersionRepository guideVersions;

    private String token;

    @BeforeEach
    void newVerifiedAgent() throws Exception
    {
        String username = TestUsernames.unique("scenario");
        String mobile = String.format("+2095%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        User agent = userRepository.save(new User(username, "$2a$10$unused", "Guide Scenario Test",
                username + "@test.local", mobile, Role.AGENT));
        token = "Bearer " + jwtService.generateToken(agent).token();
        mockMvc.perform(post("/api/customers/" + CIF + "/verify").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passedChecks\":[\"DATE_OF_BIRTH\",\"MOBILE_ON_FILE\"]}"))
                .andExpect(status().isOk());
    }


    static Stream<Arguments> scenarios()
    {
        String general = "Login failed: general checks";
        String server = "Login failed: server error";
        String payment = "Payment failed";
        return Stream.of(
                // guide, category, answers (step=answer), outcome key, outcome type, ticket status after
                Arguments.of(general, "LOGIN_FAILED", List.of("password-reset=no"),
                        "reset-password", "RESOLVED", "RESOLVED"),
                Arguments.of(general, "LOGIN_FAILED", List.of("password-reset=yes", "locked-message=yes"),
                        "wait-for-unlock", "FOLLOW_UP", "WAITING_ON_CUSTOMER"),
                Arguments.of(general, "LOGIN_FAILED", List.of("password-reset=yes", "locked-message=no"),
                        "escalate-sre", "ESCALATE", "ESCALATED"),

                Arguments.of(server, "LOGIN_FAILED", List.of("app-version=no"),
                        "update-app", "RESOLVED", "RESOLVED"),
                Arguments.of(server, "LOGIN_FAILED", List.of("app-version=yes", "other-device=yes"),
                        "clear-app-data", "RESOLVED", "RESOLVED"),
                Arguments.of(server, "LOGIN_FAILED", List.of("app-version=yes", "other-device=no", "status-page=yes"),
                        "wait-for-incident", "FOLLOW_UP", "WAITING_ON_CUSTOMER"),
                Arguments.of(server, "LOGIN_FAILED", List.of("app-version=yes", "other-device=no", "status-page=no"),
                        "escalate-sre", "ESCALATE", "ESCALATED"),

                Arguments.of(payment, "PAYMENT_FAILED", List.of("debited=yes"),
                        "escalate-debit", "ESCALATE", "ESCALATED"),
                Arguments.of(payment, "PAYMENT_FAILED", List.of("debited=no", "retry=yes"),
                        "retried", "RESOLVED", "RESOLVED"),
                Arguments.of(payment, "PAYMENT_FAILED", List.of("debited=no", "retry=no"),
                        "escalate-debit", "ESCALATE", "ESCALATED"));
    }

    @ParameterizedTest(name = "{0}: {2} → {4} → ticket {5}")
    @MethodSource("scenarios")
    void everyPathEndsInItsOutcomeAndMovesTheTicket(String guide, String category, List<String> answers,
                                                    String outcomeKey, String outcomeType, String ticketStatus)
            throws Exception
    {
        long ticket = createTicket(category);
        long run = startRun(ticket, guideId(guide));
        ticket(ticket).andExpect(jsonPath("$.status").value("TROUBLESHOOTING"));

        for (int i = 0; i < answers.size(); i++) {
            String[] stepAnswer = answers.get(i).split("=");
            ResultActions result = answer(run, stepAnswer[0], stepAnswer[1]).andExpect(status().isOk());
            if (i < answers.size() - 1) {
                result.andExpect(jsonPath("$.status").value("IN_PROGRESS"));
            } else {
                result.andExpect(jsonPath("$.status").value("OUTCOME_REACHED"));
            }
        }
        ticket(ticket).andExpect(jsonPath("$.status").value("TROUBLESHOOTING"));   // nothing changes until finished

        complete(run).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcomeType").value(outcomeType))
                .andExpect(jsonPath("$.ticketStatus").value(ticketStatus))
                .andExpect(jsonPath("$.customerScript").isNotEmpty())
                .andExpect(jsonPath("$.run.status").value("COMPLETED"));

        ticket(ticket).andExpect(jsonPath("$.status").value(ticketStatus));
        run(run).andExpect(jsonPath("$.outcome.key").value(outcomeKey));
    }


    // ---- helpers ----

    private long createTicket(String category) throws Exception
    {
        // Payment tickets need a transaction reference (category rule: TRX-yyyy-nnnnn).
        String reference = "PAYMENT_FAILED".equals(category)
                ? ",\"reference\":\"TRX-2026-" + String.format("%05d", ThreadLocalRandom.current().nextInt(100_000)) + "\""
                : "";
        String body = """
                {"cif":"%s","categoryCode":"%s","priority":"HIGH","description":"Guide scenario test ticket.",
                 "platform":"MOBILE","allowDuplicate":true%s}
                """.formatted(CIF, category, reference);
        String json = mockMvc.perform(post("/api/tickets").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(JsonPath.<String>read(json, "$.number").substring(1));
    }

    private long startRun(long ticket, long guide) throws Exception
    {
        String json = mockMvc.perform(post("/api/guide-runs").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketNumber\":" + ticket + ",\"guideId\":" + guide + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private long guideId(String title)
    {
        return guideVersions.findByState(GuideVersionState.LIVE).stream()
                .filter(version -> version.getGuide().getTitle().equals(title))
                .findFirst().orElseThrow().getGuide().getId();
    }

    private ResultActions answer(long run, String step, String answer) throws Exception
    {
        return mockMvc.perform(post("/api/guide-runs/" + run + "/answers").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"stepKey\":\"" + step + "\",\"answerKey\":\"" + answer + "\"}"));
    }

    private ResultActions complete(long run) throws Exception
    {
        return mockMvc.perform(post("/api/guide-runs/" + run + "/complete").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Scenario test\"}"));
    }

    private ResultActions run(long run) throws Exception
    {
        return mockMvc.perform(get("/api/guide-runs/" + run).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions ticket(long ticket) throws Exception
    {
        return mockMvc.perform(get("/api/tickets/" + ticket).header(HttpHeaders.AUTHORIZATION, token));
    }
}
