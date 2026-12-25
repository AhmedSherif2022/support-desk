package com.supportdesk.platform;

import com.jayway.jsonpath.JsonPath;
import com.supportdesk.common.web.CorrelationId;
import com.supportdesk.common.web.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E10-S2 through the real filters: /health, the correlation ID on every answer and log line, one error body. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityIntegrationTest
{
    @Autowired private MockMvc mockMvc;

    @Test
    void healthIsPublicAndReportsDatabaseAzureAndJobs() throws Exception
    {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.database").value("UP"))
                .andExpect(jsonPath("$.azureDevOps").value("REACHABLE"))
                .andExpect(jsonPath("$.jobs").isEmpty());          // the tests run with scheduling off (pom.xml)
    }

    @Test
    void aCallersUuidIsKept_anythingElseIsReplaced() throws Exception
    {
        String id = CorrelationId.create();
        mockMvc.perform(get("/health").header(CorrelationId.HEADER, id))
                .andExpect(header().string(CorrelationId.HEADER, id));

        // A national ID, and an attempt to forge a log line.
        for (String bad : new String[] {"28803031234569", id + "\nERROR forged"}) {
            String used = mockMvc.perform(get("/health").header(CorrelationId.HEADER, bad))
                    .andReturn().getResponse().getHeader(CorrelationId.HEADER);
            assertThat(used).matches("[0-9a-f-]{36}").isNotEqualTo(id);
        }
    }

    @Test
    void anErrorBodyNamesItsRequest_evenWhenSecurityRefusesIt() throws Exception
    {
        MockHttpServletResponse refused = mockMvc.perform(get("/api/tickets")).andExpect(status().isUnauthorized())
                .andReturn().getResponse();
        assertThat((String) JsonPath.read(refused.getContentAsString(), "$.correlationId"))
                .isNotBlank().isEqualTo(refused.getHeader(CorrelationId.HEADER));

        MockHttpServletResponse invalid = mockMvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{broken")).andExpect(status().isBadRequest()).andReturn().getResponse();
        assertThat((String) JsonPath.read(invalid.getContentAsString(), "$.correlationId"))
                .isEqualTo(invalid.getHeader(CorrelationId.HEADER));
    }

    @Test
    void theErrorPageUsesTheSameBody() throws Exception
    {
        mockMvc.perform(get("/error").requestAttr("jakarta.servlet.error.status_code", 500)
                        .requestAttr("jakarta.servlet.error.request_uri", "/api/broken")
                        .requestAttr("jakarta.servlet.error.exception", new IllegalStateException("secret detail")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.path").value("/api/broken"))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content -> assertThat(content.getResponse().getContentAsString())
                        .doesNotContain("secret detail"));
    }

    @Test
    void theRequestLineHasTheIdAndNeverTheRealPath(CapturedOutput output) throws Exception
    {
        String id = CorrelationId.create();
        mockMvc.perform(get("/api/customers/CIF-999777?mobile=01001234567").header(CorrelationId.HEADER, id));

        assertThat(output.getOut().lines().filter(line -> line.contains(id)
                && line.contains(CorrelationIdFilter.class.getSimpleName()))).hasSize(1)
                .allSatisfy(line -> assertThat(line).doesNotContain("999777", "01001234567"));
    }
}
