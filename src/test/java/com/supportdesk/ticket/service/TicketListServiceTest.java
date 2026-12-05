package com.supportdesk.ticket.service;

import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.ticket.config.TicketProperties;
import com.supportdesk.ticket.dto.TicketListPageResponse;
import com.supportdesk.ticket.dto.TicketWorkspaceDtos.TicketListRow;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.QueueChip;
import com.supportdesk.ticket.enums.SlaState;
import com.supportdesk.ticket.enums.TicketListView;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketListServiceTest
{
    private static final Instant NOW = Instant.parse("2026-11-01T12:00:00Z");

    @Mock
    private TicketRepository ticketRepository;

    @Mock
    private CurrentUserService currentUserService;

    private SlaService slaService;
    private TicketListService listService;
    private Customer sara;
    private User mona;
    private TicketCategory paymentFailed;

    @BeforeEach
    void setUp()
    {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        slaService = new SlaService(properties(), clock);
        listService = new TicketListService(ticketRepository, currentUserService, slaService);

        lenient().when(currentUserService.getCurrentUserId()).thenReturn(1L);

        sara = mock(Customer.class);
        lenient().when(sara.getCif()).thenReturn("CIF-100245");
        lenient().when(sara.getFullName()).thenReturn("Sara Mahmoud");

        mona = mock(User.class);
        lenient().when(mona.getId()).thenReturn(1L);
        lenient().when(mona.getFullName()).thenReturn("Mona");

        TicketCategory payments = new TicketCategory("PAYMENTS", "Payments", null,
                TicketPriority.HIGH, false, null, null, null);
        paymentFailed = new TicketCategory("PAYMENT_FAILED", "Payment Failed", payments,
                TicketPriority.HIGH, true, "^TRX-\\d{4}-\\d{5}$", null, null);
    }

    @Test
    void defaultSortIsSlaWithHighestPercentUsedFirstLeastRemainingTimeAndPausedLast()
    {
        Ticket paused = open(4L, 2004L, TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(10)));
        paused.moveTo(TicketStatus.WAITING_ON_CUSTOMER, NOW.minus(Duration.ofHours(8)));

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(
                open(1L, 2001L, TicketPriority.LOW, NOW.minus(Duration.ofHours(2))),
                open(2L, 2002L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(6).plusMinutes(24))),
                open(3L, 2003L, TicketPriority.CRITICAL, NOW.minus(Duration.ofMinutes(180))),
                paused));

        TicketListPageResponse response = listService.list(TicketListView.ALL, null, null, PageRequest.of(0, 8));

        assertThat(response.items()).extracting(TicketListRow::number)
                .containsExactly("#2003", "#2002", "#2001", "#2004");
        assertThat(response.chipCounts())
                .containsEntry("ALL", 4L)
                .containsEntry("AT_RISK", 2L)
                .containsEntry("IN_REVIEW", 0L)
                .containsEntry("AUTO_CREATED", 0L);
    }

    @Test
    void prioritySortOrdersCriticalHighMediumLowThenSlaOrderInsidePriorityAndPausedLast()
    {
        Ticket lowBreached = open(20L, 2020L, TicketPriority.LOW, NOW.minus(Duration.ofHours(80)));
        Ticket mediumWarning = open(21L, 2021L, TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(20)));
        Ticket highOlder = open(22L, 2022L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(3)));
        Ticket highNewer = open(23L, 2023L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(1)));
        Ticket criticalFresh = open(24L, 2024L, TicketPriority.CRITICAL, NOW.minus(Duration.ofMinutes(10)));
        Ticket criticalPaused = open(25L, 2025L, TicketPriority.CRITICAL, NOW.minus(Duration.ofMinutes(100)));
        criticalPaused.moveTo(TicketStatus.WAITING_ON_CUSTOMER, NOW.minus(Duration.ofMinutes(5)));

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(
                lowBreached, highNewer, criticalPaused, mediumWarning, criticalFresh, highOlder));

        Pageable pageable = PageRequest.of(0, 8, Sort.by("PRIORITY"));
        TicketListPageResponse response = listService.list(TicketListView.ALL, null, null, pageable);

        assertThat(response.items()).extracting(TicketListRow::number)
                .containsExactly("#2024", "#2022", "#2023", "#2021", "#2020", "#2025");
        assertThat(response.items()).extracting(TicketListRow::priority)
                .containsExactly(TicketPriority.CRITICAL, TicketPriority.HIGH, TicketPriority.HIGH,
                        TicketPriority.MEDIUM, TicketPriority.LOW, TicketPriority.CRITICAL);
    }

    @Test
    void resolvedAndClosedTicketsAlwaysGoAtTheBottomNewestFirst()
    {
        Ticket openLow = open(1L, 2001L, TicketPriority.LOW, NOW.minus(Duration.ofHours(2)));
        Ticket openPaused = open(2L, 2002L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(5)));
        openPaused.moveTo(TicketStatus.WAITING_ON_CUSTOMER, NOW.minus(Duration.ofHours(4)));

        Ticket resolvedOlder = open(3L, 2003L, TicketPriority.CRITICAL, NOW.minus(Duration.ofHours(6)));
        resolvedOlder.moveTo(TicketStatus.RESOLVED, NOW.minus(Duration.ofHours(3)));

        Ticket resolvedNewer = open(4L, 2004L, TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(1)));
        resolvedNewer.moveTo(TicketStatus.RESOLVED, NOW.minus(Duration.ofMinutes(30)));

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(
                resolvedOlder, openLow, resolvedNewer, openPaused));

        TicketListPageResponse response = listService.list(TicketListView.ALL, null, null, PageRequest.of(0, 8));

        // Open unpaused (#2001), then open paused (#2002), then resolved newest first (#2004 created 1h ago, #2003 created 6h ago)
        assertThat(response.items()).extracting(TicketListRow::number)
                .containsExactly("#2001", "#2002", "#2004", "#2003");

        // Priority sort also places resolved at the bottom newest first
        TicketListPageResponse priorityResponse = listService.list(
                TicketListView.ALL, null, null, PageRequest.of(0, 8, Sort.by("PRIORITY")));
        assertThat(priorityResponse.items()).extracting(TicketListRow::number)
                .containsExactly("#2001", "#2002", "#2004", "#2003");
    }

    @Test
    void eachChipFiltersCorrectly()
    {
        Ticket atRisk = open(1L, 2001L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(6).plusMinutes(24)));
        Ticket breached = open(2L, 2002L, TicketPriority.CRITICAL, NOW.minus(Duration.ofMinutes(180)));
        Ticket normal = open(3L, 2003L, TicketPriority.LOW, NOW.minus(Duration.ofHours(1)));

        Ticket inReviewFixed = open(4L, 2004L, TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(2)));
        inReviewFixed.moveTo(TicketStatus.SRE_FIXED, NOW.minus(Duration.ofMinutes(10)));

        Ticket inReviewReview = open(5L, 2005L, TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(2)));
        inReviewReview.moveTo(TicketStatus.IN_REVIEW, NOW.minus(Duration.ofMinutes(10)));

        Ticket autoCreated = new Ticket(2006L, sara, paymentFailed, "Auto", "desc", TicketPriority.MEDIUM,
                TicketOrigin.AUTO_CREATED, Platform.WEB, "ERR_AUTH_503", "TRX-2026-01111", mona,
                NOW.minus(Duration.ofHours(1)), slaService.dueAt(TicketPriority.MEDIUM, NOW.minus(Duration.ofHours(1))));
        ReflectionTestUtils.setField(autoCreated, "id", 6L);

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(
                atRisk, breached, normal, inReviewFixed, inReviewReview, autoCreated));

        // ALL
        TicketListPageResponse allResponse = listService.list(TicketListView.ALL, QueueChip.ALL, null, PageRequest.of(0, 8));
        assertThat(allResponse.items()).hasSize(6);
        assertThat(allResponse.chipCounts())
                .containsEntry("ALL", 6L)
                .containsEntry("AT_RISK", 2L)
                .containsEntry("IN_REVIEW", 2L)
                .containsEntry("AUTO_CREATED", 1L);

        // AT_RISK (at risk or breached)
        TicketListPageResponse atRiskResponse = listService.list(TicketListView.ALL, QueueChip.AT_RISK, null, PageRequest.of(0, 8));
        assertThat(atRiskResponse.items()).extracting(TicketListRow::number)
                .containsExactly("#2002", "#2001");
        assertThat(atRiskResponse.chipCounts()).isEqualTo(allResponse.chipCounts());

        // IN_REVIEW (SRE_FIXED or IN_REVIEW)
        TicketListPageResponse inReviewResponse = listService.list(TicketListView.ALL, QueueChip.IN_REVIEW, null, PageRequest.of(0, 8));
        assertThat(inReviewResponse.items()).extracting(TicketListRow::number)
                .containsExactlyInAnyOrder("#2004", "#2005");
        assertThat(inReviewResponse.chipCounts()).isEqualTo(allResponse.chipCounts());

        // AUTO_CREATED
        TicketListPageResponse autoResponse = listService.list(TicketListView.ALL, QueueChip.AUTO_CREATED, null, PageRequest.of(0, 8));
        assertThat(autoResponse.items()).extracting(TicketListRow::number)
                .containsExactly("#2006");
        assertThat(autoResponse.chipCounts()).isEqualTo(allResponse.chipCounts());
    }

    @Test
    void chipCountsDoNotChangeWhenAChipIsSelected()
    {
        Ticket atRisk = open(1L, 2001L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(7)));
        Ticket normal = open(2L, 2002L, TicketPriority.LOW, NOW.minus(Duration.ofHours(1)));

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(atRisk, normal));

        TicketListPageResponse withoutChip = listService.list(TicketListView.ALL, null, null, PageRequest.of(0, 8));
        TicketListPageResponse withAtRisk = listService.list(TicketListView.ALL, QueueChip.AT_RISK, null, PageRequest.of(0, 8));

        assertThat(withoutChip.chipCounts()).containsEntry("ALL", 2L).containsEntry("AT_RISK", 1L);
        assertThat(withAtRisk.chipCounts()).containsEntry("ALL", 2L).containsEntry("AT_RISK", 1L);
        assertThat(withAtRisk.items()).hasSize(1);
    }

    @Test
    void chipCombinedWithViewFilterAndSearchComputesCountsAfterViewAndSearchBeforeChip()
    {
        Ticket openAtRisk = open(1L, 2001L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(7)));
        Ticket openNormal = open(2L, 2002L, TicketPriority.LOW, NOW.minus(Duration.ofHours(1)));

        // When DB query applies view=OPEN and q=CIF-100245, repo returns matching tickets
        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(openAtRisk, openNormal));

        TicketListPageResponse response = listService.list(
                TicketListView.OPEN, QueueChip.AT_RISK, "CIF-100245", PageRequest.of(0, 8));

        assertThat(response.items()).extracting(TicketListRow::number).containsExactly("#2001");
        assertThat(response.chipCounts())
                .containsEntry("ALL", 2L)
                .containsEntry("AT_RISK", 1L)
                .containsEntry("IN_REVIEW", 0L)
                .containsEntry("AUTO_CREATED", 0L);
    }

    @Test
    void invalidSortThrowsApiExceptionWith400RequestError()
    {
        Pageable invalidSort = PageRequest.of(0, 8, Sort.by("bogus"));
        assertThatThrownBy(() -> listService.list(TicketListView.ALL, null, null, invalidSort))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Tickets cannot be sorted by bogus");

        Pageable invalidProperty = PageRequest.of(0, 8, Sort.by("customer.nationalId"));
        assertThatThrownBy(() -> listService.list(TicketListView.ALL, null, null, invalidProperty))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Tickets cannot be sorted by customer.nationalId");
    }

    @Test
    void paginationSlicesCorrectly()
    {
        List<Ticket> tenTickets = List.of(
                open(1L, 2001L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(10))),
                open(2L, 2002L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(20))),
                open(3L, 2003L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(30))),
                open(4L, 2004L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(40))),
                open(5L, 2005L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(50))),
                open(6L, 2006L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(60))),
                open(7L, 2007L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(70))),
                open(8L, 2008L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(80))),
                open(9L, 2009L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(90))),
                open(10L, 2010L, TicketPriority.LOW, NOW.minus(Duration.ofMinutes(100)))
        );
        when(ticketRepository.findAll(any(Specification.class))).thenReturn(tenTickets);

        // Page 0 (size 4)
        TicketListPageResponse p0 = listService.list(TicketListView.ALL, null, null, PageRequest.of(0, 4));
        assertThat(p0.items()).hasSize(4);
        assertThat(p0.page()).isEqualTo(0);
        assertThat(p0.size()).isEqualTo(4);
        assertThat(p0.totalItems()).isEqualTo(10);
        assertThat(p0.totalPages()).isEqualTo(3);
        assertThat(p0.first()).isTrue();
        assertThat(p0.last()).isFalse();

        // Page 1 (size 4)
        TicketListPageResponse p1 = listService.list(TicketListView.ALL, null, null, PageRequest.of(1, 4));
        assertThat(p1.items()).hasSize(4);
        assertThat(p1.page()).isEqualTo(1);
        assertThat(p1.first()).isFalse();
        assertThat(p1.last()).isFalse();

        // Page 2 (size 4) -> 2 items left
        TicketListPageResponse p2 = listService.list(TicketListView.ALL, null, null, PageRequest.of(2, 4));
        assertThat(p2.items()).hasSize(2);
        assertThat(p2.page()).isEqualTo(2);
        assertThat(p2.first()).isFalse();
        assertThat(p2.last()).isTrue();

        // Page 3 (out of bounds)
        TicketListPageResponse p3 = listService.list(TicketListView.ALL, null, null, PageRequest.of(3, 4));
        assertThat(p3.items()).isEmpty();
        assertThat(p3.page()).isEqualTo(3);
        assertThat(p3.totalItems()).isEqualTo(10);
    }

    @Test
    void explicitSortOptionsLikeCreatedAtAndTicketNumberWork()
    {
        Ticket t1 = open(1L, 2001L, TicketPriority.LOW, NOW.minus(Duration.ofHours(3)));
        Ticket t2 = open(2L, 2002L, TicketPriority.HIGH, NOW.minus(Duration.ofHours(1)));

        when(ticketRepository.findAll(any(Specification.class))).thenReturn(List.of(t1, t2));

        // createdAt asc
        TicketListPageResponse createdAsc = listService.list(
                TicketListView.ALL, null, null, PageRequest.of(0, 8, Sort.by(Sort.Direction.ASC, "createdAt")));
        assertThat(createdAsc.items()).extracting(TicketListRow::number).containsExactly("#2001", "#2002");

        // ticketNumber desc
        TicketListPageResponse numberDesc = listService.list(
                TicketListView.ALL, null, null, PageRequest.of(0, 8, Sort.by(Sort.Direction.DESC, "ticketNumber")));
        assertThat(numberDesc.items()).extracting(TicketListRow::number).containsExactly("#2002", "#2001");
    }

    private Ticket open(Long id, Long ticketNumber, TicketPriority priority, Instant startedAt)
    {
        Ticket ticket = new Ticket(ticketNumber, sara, paymentFailed, "Ticket " + ticketNumber, "description",
                priority, TicketOrigin.MANUAL, Platform.MOBILE, null, "TRX-2026-01111", mona,
                startedAt, slaService.dueAt(priority, startedAt));
        ticket.assignTo(mona);
        ReflectionTestUtils.setField(ticket, "id", id);
        return ticket;
    }

    private static TicketProperties properties()
    {
        return new TicketProperties(new TicketProperties.Sla(80, Map.of(
                TicketPriority.CRITICAL, Duration.ofHours(2),
                TicketPriority.HIGH, Duration.ofHours(8),
                TicketPriority.MEDIUM, Duration.ofHours(24),
                TicketPriority.LOW, Duration.ofHours(72))));
    }
}
