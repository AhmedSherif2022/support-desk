package com.supportdesk.azure.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.azure.config.AzureDevOpsProperties.Mode;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.service.AzureEventProcessor;
import com.supportdesk.azure.service.AzureEventProcessor.Result;
import com.supportdesk.azure.service.AzureWebhookParser;
import com.supportdesk.azure.service.WebhookSignatureVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** E5-S4 HTTP contract: 401 / 400 / 404 / 202. */
class AzureWebhookControllerTest
{
    private static final String URL = "/api/integrations/azure/webhook";
    private static final String BODY = "{\"resource\":{\"workItemId\":70001,\"rev\":2,"
            + "\"fields\":{\"System.State\":{\"newValue\":\"Active\"}}}}";

    private final AzureEventProcessor processor = mock(AzureEventProcessor.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp()
    {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(new AzureDevOpsProperties(Mode.FAKE, null,
                null, "Bug", null, "http://localhost:4200", "token-secret", "s3cret", null));
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AzureWebhookController(verifier, new AzureWebhookParser(), processor, new ObjectMapper())).build();
    }

    @Test
    void withoutTheSecretNothingIsProcessed() throws Exception
    {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(URL).header("X-Portal-Secret", "nope").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(processor);
    }

    @Test
    void aSignedEventIsAccepted() throws Exception
    {
        when(processor.process(any(AzureWorkItemEvent.class), eq("WEBHOOK"))).thenReturn(Result.PROCESSED);
        mockMvc.perform(post(URL).header("X-Portal-Signature", WebhookSignatureVerifier.sign(BODY, "s3cret"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isAccepted());
        verify(processor).process(any(AzureWorkItemEvent.class), eq("WEBHOOK"));
    }

    @Test
    void anOldRevisionIsStillAcceptedSoAzureDoesNotRetry() throws Exception
    {
        when(processor.process(any(AzureWorkItemEvent.class), eq("WEBHOOK"))).thenReturn(Result.IGNORED_OLD_REVISION);
        mockMvc.perform(post(URL).header("X-Portal-Secret", "s3cret").contentType(MediaType.APPLICATION_JSON)
                .content(BODY)).andExpect(status().isAccepted());
    }

    @Test
    void anUnknownWorkItemIsRejected() throws Exception
    {
        when(processor.process(any(AzureWorkItemEvent.class), eq("WEBHOOK"))).thenReturn(Result.UNKNOWN_WORK_ITEM);
        mockMvc.perform(post(URL).header("X-Portal-Secret", "s3cret").contentType(MediaType.APPLICATION_JSON)
                .content(BODY)).andExpect(status().isNotFound());
    }

    @Test
    void garbageIsABadRequest() throws Exception
    {
        mockMvc.perform(post(URL).header("X-Portal-Secret", "s3cret").contentType(MediaType.APPLICATION_JSON)
                .content("not json")).andExpect(status().isBadRequest());
        mockMvc.perform(post(URL).header("X-Portal-Secret", "s3cret").contentType(MediaType.APPLICATION_JSON)
                .content("{\"resource\":{}}")).andExpect(status().isBadRequest());
    }
}
