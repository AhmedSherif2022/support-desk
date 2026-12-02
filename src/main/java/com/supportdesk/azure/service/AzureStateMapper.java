package com.supportdesk.azure.service;

import com.supportdesk.azure.enums.AzureState;
import com.supportdesk.ticket.enums.TicketStep;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * E5-S4: the state mapping table. Azure state -> SYSTEM ticket steps, in order.
 * <pre>
 *   Active / Assigned -> SRE_ACCEPTS                    (ticket: With SRE + owner)
 *   Resolved          -> DEPLOY_FIX, SEND_TO_REVIEW     (ticket: In Review, "SRE fixed it, confirm")
 *   Reopened          -> FIX_FAILED                     (ticket: back to With SRE)
 * </pre>
 */
@Component
public class AzureStateMapper
{
    public List<TicketStep> stepsFor(AzureState state)
    {
        return switch (state) {
            case ACTIVE, ASSIGNED -> List.of(TicketStep.SRE_ACCEPTS);
            case RESOLVED -> List.of(TicketStep.DEPLOY_FIX, TicketStep.SEND_TO_REVIEW);
            case REOPENED -> List.of(TicketStep.FIX_FAILED);
        };
    }
}
