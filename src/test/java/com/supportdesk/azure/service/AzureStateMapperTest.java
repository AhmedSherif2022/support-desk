package com.supportdesk.azure.service;

import com.supportdesk.azure.enums.AzureState;
import com.supportdesk.ticket.enums.TicketStep;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** E5-S4: the state mapping table from the hand-off. */
class AzureStateMapperTest
{
    private final AzureStateMapper mapper = new AzureStateMapper();

    @Test
    void activeAndAssignedAcceptTheTicket()
    {
        assertThat(mapper.stepsFor(AzureState.ACTIVE)).containsExactly(TicketStep.SRE_ACCEPTS);
        assertThat(mapper.stepsFor(AzureState.ASSIGNED)).containsExactly(TicketStep.SRE_ACCEPTS);
    }

    @Test
    void resolvedDeploysTheFixThenSendsToReview()
    {
        assertThat(mapper.stepsFor(AzureState.RESOLVED))
                .containsExactly(TicketStep.DEPLOY_FIX, TicketStep.SEND_TO_REVIEW);
    }

    @Test
    void reopenedSendsTheTicketBackToSre()
    {
        assertThat(mapper.stepsFor(AzureState.REOPENED)).containsExactly(TicketStep.FIX_FAILED);
    }

    @Test
    void otherStatesMoveNothing()
    {
        assertThat(AzureState.parse("New")).isEmpty();
        assertThat(AzureState.parse("Closed")).isEmpty();
        assertThat(AzureState.parse(null)).isEmpty();
        assertThat(AzureState.parse("active")).contains(AzureState.ACTIVE);
    }
}
