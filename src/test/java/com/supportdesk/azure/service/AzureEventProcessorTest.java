package com.supportdesk.azure.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.EscalationUrgency;
import com.supportdesk.azure.event.SreResolvedEvent;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.azure.service.AzureEventProcessor.Result;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.StepActor;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.enums.TicketStep;
import com.supportdesk.ticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** E5-S4: the processing order and the guards, with the Azure state changes of the hand-off. */
class AzureEventProcessorTest
{
    private static final long WORK_ITEM = 70001L;

    private final EscalationRepository escalations = mock(EscalationRepository.class);
    private final IncidentRepository incidents = mock(IncidentRepository.class);
    private final IncidentTicketRepository incidentTickets = mock(IncidentTicketRepository.class);
    private final TicketService ticketService = mock(TicketService.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC);

    private AzureEventProcessor processor;
    private Ticket ticket;
    private Escalation escalation;

    @BeforeEach
    void setUp()
    {
        processor = new AzureEventProcessor(escalations, incidents, incidentTickets, new AzureStateMapper(),
                ticketService, audit, events, clock);
        ticket = mock(Ticket.class);
        when(ticket.getId()).thenReturn(1L);
        when(ticket.getTicketNumber()).thenReturn(2001L);
        when(ticket.getStatus()).thenReturn(TicketStatus.ESCALATED);
        escalation = new Escalation(ticket, "Debited but not credited", EscalationUrgency.HIGH, null,
                Instant.parse("2026-12-02T09:00:00Z"));
        when(incidents.findByWorkItemId(WORK_ITEM)).thenReturn(Optional.empty());
        when(escalations.findAllByWorkItemId(WORK_ITEM)).thenReturn(List.of(escalation));
        when(escalations.findByTicketId(1L)).thenReturn(Optional.of(escalation));
    }

    /** Makes the mocked ticket follow the real step table, so we can see the order of moves. */
    private void ticketFollowsSteps()
    {
        final TicketStatus[] now = {ticket.getStatus()};
        when(ticket.getStatus()).thenAnswer(i -> now[0]);
        doAnswer(i -> {
            now[0] = ((TicketStep) i.getArgument(1)).getTo();
            return null;
        }).when(ticketService).applyStep(eq(ticket), any(TicketStep.class), eq(StepActor.SYSTEM), any(), any());
    }

    private AzureWorkItemEvent event(int revision, String state)
    {
        return new AzureWorkItemEvent(WORK_ITEM, revision, state, "Sara SRE", null, null);
    }

    @Test
    void unknownWorkItemIsRejectedAndNothingChanges()
    {
        when(escalations.findAllByWorkItemId(99L)).thenReturn(List.of());
        when(incidents.findByWorkItemId(99L)).thenReturn(Optional.empty());

        Result result = processor.process(new AzureWorkItemEvent(99L, 2, "Active", null, null, null), "WEBHOOK");

        assertThat(result).isEqualTo(Result.UNKNOWN_WORK_ITEM);
        verifyNoInteractions(ticketService, audit, events);
    }

    @Test
    void olderOrRepeatedRevisionIsSkippedWithoutAudit()
    {
        escalation.markSynced(new com.supportdesk.azure.client.AzureDevOpsClient.WorkItem(WORK_ITEM, "Active", 4),
                clock.instant());

        assertThat(processor.process(event(3, "Resolved"), "WEBHOOK")).isEqualTo(Result.IGNORED_OLD_REVISION);
        assertThat(processor.process(event(4, "Resolved"), "WEBHOOK")).isEqualTo(Result.IGNORED_OLD_REVISION);

        verifyNoInteractions(ticketService, audit);
        assertThat(escalation.getAzureState()).isEqualTo("Active");
    }

    @Test
    void activeMovesTheTicketToWithSreAndStoresTheOwner()
    {
        ticketFollowsSteps();

        assertThat(processor.process(event(2, "Active"), "WEBHOOK")).isEqualTo(Result.PROCESSED);

        verify(ticketService).applyStep(eq(ticket), eq(TicketStep.SRE_ACCEPTS), eq(StepActor.SYSTEM), isNull(), any());
        assertThat(escalation.getSreOwner()).isEqualTo("Sara SRE");
        assertThat(escalation.getAzureRevision()).isEqualTo(2);
        verify(audit).record(eq(AuditAction.AZURE_WEBHOOK_RECEIVED), isNull(), eq("TICKET"), eq("2001"), isNull(), any());
    }

    @Test
    void assignedAfterActiveDoesNotAcceptTwice()
    {
        ticketFollowsSteps();
        processor.process(event(2, "Active"), "WEBHOOK");
        processor.process(event(3, "Assigned"), "WEBHOOK");

        verify(ticketService, times(1)).applyStep(eq(ticket), eq(TicketStep.SRE_ACCEPTS), any(), any(), any());
    }

    @Test
    void resolvedDeploysThenSendsToReviewStoresRcaAndPublishesTheEvent()
    {
        ticketFollowsSteps();
        processor.process(event(2, "Active"), "WEBHOOK");

        processor.process(new AzureWorkItemEvent(WORK_ITEM, 5, "Resolved", null, null, "Pool exhausted"), "WEBHOOK");

        InOrder order = inOrder(ticketService);
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.SRE_ACCEPTS), any(), any(), any());
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.DEPLOY_FIX), any(), any(), any());
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.SEND_TO_REVIEW), any(), any(), any());
        assertThat(escalation.getRcaSummary()).isEqualTo("Pool exhausted");
        assertThat(escalation.getSreOwner()).isEqualTo("Sara SRE");               // kept from the earlier event

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(published.capture());
        assertThat(published.getValue()).isEqualTo(new SreResolvedEvent(2001L, WORK_ITEM, "Pool exhausted"));
    }

    @Test
    void resolvedBeforeWeSawActiveStillWalksTheWholePath()
    {
        ticketFollowsSteps();                                                      // ticket is still ESCALATED

        processor.process(event(3, "Resolved"), "WEBHOOK");

        InOrder order = inOrder(ticketService);
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.SRE_ACCEPTS), any(), any(), any());
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.DEPLOY_FIX), any(), any(), any());
        order.verify(ticketService).applyStep(eq(ticket), eq(TicketStep.SEND_TO_REVIEW), any(), any(), any());
    }

    @Test
    void reopenedSendsABackToSreOnlyWhenTheReviewerRejectedTheFix()
    {
        when(ticket.getStatus()).thenReturn(TicketStatus.REOPENED);
        processor.process(event(6, "Reopened"), "WEBHOOK");
        verify(ticketService).applyStep(eq(ticket), eq(TicketStep.FIX_FAILED), any(), any(), any());

        reset(ticketService);
        when(ticket.getStatus()).thenReturn(TicketStatus.WITH_SRE);
        processor.process(event(7, "Reopened"), "WEBHOOK");
        verifyNoInteractions(ticketService);
    }

    @Test
    void publicCommentBecomesTheLatestUpdate()
    {
        processor.process(new AzureWorkItemEvent(WORK_ITEM, 2, null, null, "Fix goes out at 15:00", null), "WEBHOOK");

        assertThat(escalation.getLatestPublicUpdate()).isEqualTo("Fix goes out at 15:00");
        verifyNoInteractions(ticketService);
    }
}
