package com.supportdesk.azure.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AzureWebhookParserTest
{
    private final AzureWebhookParser parser = new AzureWebhookParser();
    private final ObjectMapper mapper = new ObjectMapper();

    private AzureWorkItemEvent parse(String json) throws Exception
    {
        return parser.parse(mapper.readTree(json)).orElseThrow();
    }

    @Test
    void readsStateOwnerAndRevision() throws Exception
    {
        AzureWorkItemEvent e = parse("""
                {"resource":{"workItemId":70001,"rev":3,"fields":{
                  "System.State":{"oldValue":"New","newValue":"Active"},
                  "System.AssignedTo":{"newValue":{"displayName":"Sara SRE"}}}}}""");
        assertThat(e.workItemId()).isEqualTo(70001);
        assertThat(e.revision()).isEqualTo(3);
        assertThat(e.state()).isEqualTo("Active");
        assertThat(e.owner()).isEqualTo("Sara SRE");
        assertThat(e.publicComment()).isNull();
    }

    @Test
    void keepsOnlyPublicComments() throws Exception
    {
        assertThat(parse("{\"resource\":{\"workItemId\":1,\"rev\":2,\"comment\":{\"text\":\"[public] Fix rolling out\"}}}")
                .publicComment()).isEqualTo("Fix rolling out");
        assertThat(parse("{\"resource\":{\"workItemId\":1,\"rev\":2,\"comment\":{\"text\":\"internal note\"}}}")
                .publicComment()).isNull();
    }

    @Test
    void readsRcaOnResolve() throws Exception
    {
        AzureWorkItemEvent e = parse("""
                {"resource":{"workItemId":1,"rev":5,"fields":{
                  "System.State":{"newValue":"Resolved"},"Custom.RCASummary":{"newValue":"Pool exhausted"}}}}""");
        assertThat(e.state()).isEqualTo("Resolved");
        assertThat(e.rcaSummary()).isEqualTo("Pool exhausted");
    }

    @Test
    void aBodyWithoutIdOrRevisionIsNotAnEvent() throws Exception
    {
        assertThat(parser.parse(mapper.readTree("{\"resource\":{}}"))).isEmpty();
    }
}
