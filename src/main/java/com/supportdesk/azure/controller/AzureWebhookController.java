package com.supportdesk.azure.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.service.AzureEventProcessor;
import com.supportdesk.azure.service.AzureWebhookParser;
import com.supportdesk.azure.service.WebhookSignatureVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * E5-S4: Azure DevOps service hook endpoint. Public in Permissions (Azure has no portal login); the secret or
 * signature is checked here instead. The body is read as raw text because the HMAC covers the exact bytes.
 */
@RestController
@RequestMapping("/api/integrations/azure")
@RequiredArgsConstructor
@Tag(name = "Azure DevOps webhook", description = "Called by Azure DevOps, not by the frontend.")
public class AzureWebhookController
{
    static final String SIGNATURE_HEADER = "X-Portal-Signature";
    static final String SECRET_HEADER = "X-Portal-Secret";

    private final WebhookSignatureVerifier verifier;
    private final AzureWebhookParser parser;
    private final AzureEventProcessor processor;
    private final ObjectMapper objectMapper;

    @Operation(summary = "Receive a work item change from Azure DevOps (E5-S4)",
            description = "401 bad or missing signature/secret; 400 body is not a work item event; "
                    + "404 unknown work item (rejected and logged); 202 accepted (also when the revision is older and ignored).")
    @PostMapping(value = "/webhook", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<Void> receive(@RequestBody String body,
                                        @RequestHeader(name = SIGNATURE_HEADER, required = false) String signature,
                                        @RequestHeader(name = SECRET_HEADER, required = false) String secret)
    {
        if (!verifier.verify(body, signature, secret)) {
            return ResponseEntity.status(401).build();
        }
        Optional<AzureWorkItemEvent> event;
        try {
            JsonNode json = objectMapper.readTree(body);
            event = parser.parse(json);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
        if (event.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        return switch (processor.process(event.get(), "WEBHOOK")) {
            case UNKNOWN_WORK_ITEM -> ResponseEntity.status(404).build();
            case PROCESSED, IGNORED_OLD_REVISION -> ResponseEntity.accepted().build();
        };
    }
}
