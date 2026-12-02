package com.supportdesk.azure.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * E5-S4: reads an Azure DevOps service hook body (workitem.updated / workitem.commented) into our own event.
 * Shapes handled (check them against a real hook from the test project, step 5 of the plan):
 * <pre>
 *  resource.workItemId (or resource.id) ......... the work item
 *  resource.rev (or resource.revision.rev) ...... the revision
 *  resource.fields["System.State"].newValue ..... state (or resource.revision.fields["System.State"])
 *  resource.fields["System.AssignedTo"].newValue  owner (string or object with displayName)
 *  resource.fields["Custom.RCASummary"].newValue  root cause analysis (field name = team decision)
 *  resource.comment / resource.comment.text ..... a comment; only kept when it starts with "[public]"
 * </pre>
 * The "[public]" marker is the team's agreed way to tag a comment as visible to the agent (Azure comments have no tags).
 */
@Component
public class AzureWebhookParser
{
    static final String PUBLIC_MARKER = "[public]";

    public Optional<AzureWorkItemEvent> parse(JsonNode root)
    {
        JsonNode resource = root.path("resource");
        long id = firstNumber(resource.path("workItemId"), resource.path("id"), resource.path("revision").path("id"));
        int rev = (int) firstNumber(resource.path("rev"), resource.path("revision").path("rev"));
        if (id <= 0 || rev <= 0) {
            return Optional.empty();
        }
        return Optional.of(new AzureWorkItemEvent(id, rev,
                field(resource, "System.State"),
                owner(resource),
                publicComment(resource),
                field(resource, "Custom.RCASummary")));
    }

    private static String field(JsonNode resource, String name)
    {
        JsonNode changed = resource.path("fields").path(name);
        if (changed.has("newValue")) {
            return text(changed.path("newValue"));
        }
        JsonNode full = resource.path("revision").path("fields").path(name);
        return full.isMissingNode() ? null : text(full);
    }

    private static String owner(JsonNode resource)
    {
        String value = field(resource, "System.AssignedTo");
        if (value != null) {
            return value;
        }
        JsonNode node = resource.path("fields").path("System.AssignedTo").path("newValue");
        return node.isObject() ? text(node.path("displayName")) : null;
    }

    private static String publicComment(JsonNode resource)
    {
        JsonNode c = resource.path("comment");
        String text = c.isObject() ? text(c.path("text")) : text(c);
        if (text == null || !text.regionMatches(true, 0, PUBLIC_MARKER, 0, PUBLIC_MARKER.length())) {
            return null;                              // not public: never stored, never shown
        }
        String body = text.substring(PUBLIC_MARKER.length()).trim();
        return body.isEmpty() ? null : body;
    }

    private static String text(JsonNode n)
    {
        if (n == null || n.isMissingNode() || n.isNull()) {
            return null;
        }
        if (n.isObject()) {
            JsonNode name = n.path("displayName");
            return name.isMissingNode() ? null : name.asText();
        }
        String s = n.asText();
        return s.isBlank() ? null : s;
    }

    private static long firstNumber(JsonNode... nodes)
    {
        for (JsonNode n : nodes) {
            if (n != null && n.canConvertToLong() && n.asLong() > 0) {
                return n.asLong();
            }
        }
        return 0;
    }
}
