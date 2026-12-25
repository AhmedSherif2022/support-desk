package com.supportdesk.ticket.service;

import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.customer.enums.ActivityResult;
import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.customer.entity.CustomerActivity;
import com.supportdesk.customer.repository.CustomerActivityRepository;
import com.supportdesk.customer.service.CallerVerificationService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.customer.service.CustomerLookupService;
import com.supportdesk.guide.entity.GuideRun;
import com.supportdesk.guide.repository.GuideRunRepository;
import com.supportdesk.guide.service.GuideMatcher;
import com.supportdesk.ticket.dto.TicketDtos.CategoryDto;
import com.supportdesk.ticket.dto.TicketDtos.CreateTicketRequest;
import com.supportdesk.ticket.dto.TicketDtos.PrecheckDto;
import com.supportdesk.ticket.dto.TicketDtos.PrecheckRequest;
import com.supportdesk.ticket.dto.TicketDtos.TakeStepRequest;
import com.supportdesk.ticket.dto.TicketDtos.TicketDto;
import com.supportdesk.ticket.dto.TicketMapper;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.StepActor;
import com.supportdesk.ticket.enums.SlaState;
import com.supportdesk.ticket.dto.SlaSnapshot;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.enums.TicketStep;
import com.supportdesk.ticket.event.TicketCreatedEvent;
import com.supportdesk.ticket.event.TicketStatusChangedEvent;
import com.supportdesk.azure.service.IncidentMembership;
import com.supportdesk.ticket.event.TicketTransitionRejectedEvent;
import com.supportdesk.ticket.exception.CategoryNotFoundException;
import com.supportdesk.ticket.exception.DuplicateTicketException;
import com.supportdesk.ticket.exception.InvalidStatusTransitionException;
import com.supportdesk.ticket.exception.TicketNotFoundException;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;


@Service
@RequiredArgsConstructor
public class TicketService
{

    private static final List<TicketStatus> CLOSED_STATUSES = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final TicketRepository ticketRepository;
    private final TicketCategoryRepository categoryRepository;
    private final TicketValidator validator;
    private final TicketStatusMachine statusMachine;
    private final TicketStepMachine stepMachine;
    private final CustomerLookupService customerLookup;
    private final CallerVerificationService verificationService;
    private final CurrentUserService currentUserService;
    private final SlaService slaService;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final CustomerActivityRepository activityRepository;
    private final GuideMatcher guideMatcher;
    private final GuideRunRepository guideRuns;
    private final IncidentMembership incidentMembership;




    @Transactional
    public TicketDto create(CreateTicketRequest request)
    {
        Customer customer = customerLookup.getByCif(request.cif());
        verificationService.requireVerified(customer);

        TicketCategory category = findCategory(request.categoryCode());
        validator.checkCategory(category);
        String reference = validator.checkReference(category, request.reference());

        if (!request.allowDuplicate()) {
            findOpenDuplicate(customer, category).ifPresent(existing -> {
                throw new DuplicateTicketException(existing.getTicketNumber());
            });
        }


        TicketPriority priority = request.priority() != null ? request.priority() : category.getDefaultPriority();
        String title = isBlank(request.title()) ? category.getName() : request.title().trim();
        Optional<String> customerErrorCode = isBlank(request.errorCode()) ? latestFailureCode(customer, category)
                : Optional.of(request.errorCode().trim().toUpperCase(Locale.ROOT));
        String errorCode = customerErrorCode.orElse(category.getDefaultErrorCode());


        Instant now = clock.instant();
        User agent = currentUserService.getCurrentUserEntity();

        Ticket ticket = new Ticket(ticketRepository.nextTicketNumber(), customer, category, title,
                request.description().trim(), priority, TicketOrigin.MANUAL, request.platform(),
                errorCode, reference, agent, now, slaService.dueAt(priority, now));
        ticket.assignTo(agent);                                              // the creator owns it
        if (customerErrorCode.isEmpty()) {
            ticket.markErrorCodeAsCategoryDefault();
        }
        ticketRepository.save(ticket);


        events.publishEvent(new TicketCreatedEvent(ticket.getId(), ticket.getTicketNumber(),
                customer.getId(), agent.getId()));
        return toDto(ticket);
    }


    /**
     * E6-S1: a ticket opened by the monitor job from a detected error. No caller to verify and no agent:
     * createdBy and assignee stay empty, origin is AUTO_CREATED, and TICKET_CREATED is audited without a user.
     * Joins the caller's transaction so the ticket and the processed error row commit together.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Ticket createSystemTicket(Customer customer, TicketCategory category, String title, String description,
                                     TicketPriority priority, Platform platform, String errorCode, Instant now)
    {
        Ticket ticket = new Ticket(ticketRepository.nextTicketNumber(), customer, category, title,
                description, priority, TicketOrigin.AUTO_CREATED, platform,
                errorCode, null, null, now, slaService.dueAt(priority, now));
        ticketRepository.save(ticket);

        events.publishEvent(new TicketCreatedEvent(ticket.getId(), ticket.getTicketNumber(), customer.getId(), null));
        return ticket;
    }

    /**
     * E8-S1: a ticket from an error code with no rule. It is filed under Unclassified / Unknown error and waits in
     * Triage; TICKET_CREATED is still audited (the same event), and the incident linker leaves it alone.
     */
    public Ticket createTriageTicket(Customer customer, String title, String description, Platform platform,
                                     String errorCode, Instant now)
    {
        TicketCategory category = categoryRepository.findByCodeIgnoreCase(TRIAGE_CATEGORY)
                .orElseThrow(() -> new IllegalStateException("Category " + TRIAGE_CATEGORY + " is missing (V30)"));
        TicketPriority priority = category.getDefaultPriority();
        Ticket ticket = new Ticket(ticketRepository.nextTicketNumber(), customer, category, title,
                description, priority, TicketOrigin.AUTO_CREATED, platform,
                errorCode, null, null, now, slaService.dueAt(priority, now));
        ticket.sendToTriage();
        ticketRepository.save(ticket);

        events.publishEvent(new TicketCreatedEvent(ticket.getId(), ticket.getTicketNumber(), customer.getId(), null));
        return ticket;
    }

    /**
     * E8-S1: a rule now covers this triage ticket's error code: it takes the rule's category, issue and priority, its
     * SLA starts now, and it joins the agent queue.
     */
    public void leaveTriage(Ticket ticket, TicketCategory category, String title, TicketPriority priority, Instant now)
    {
        ticket.leaveTriage(category, title, priority, now, slaService.dueAt(priority, now));
        ticketRepository.save(ticket);
    }

    /** The category triage tickets are filed under (V30; inactive, so agents never pick it). */
    public static final String TRIAGE_CATEGORY = "UNKNOWN_ERROR";


    @Transactional(readOnly = true)
    public List<CategoryDto> categories()
    {
        return categoryRepository.findByActiveTrueOrderByNameAsc().stream()
                .filter(TicketCategory::isUsable)                     // hides a sub-category of an inactive parent
                .map(c -> new CategoryDto(c.getCode(), c.getName(), c.getParent() == null ? null : c.getParent().getCode(),
                        c.getDefaultPriority(), c.isReferenceRequired(), c.getReferenceHint()))
                .toList();
    }

    @Transactional(readOnly = true)   // Spring: read-only transaction
    public PrecheckDto precheck(PrecheckRequest request)
    {
        Customer customer = customerLookup.getByCif(request.cif());
        verificationService.requireVerified(customer);
        TicketCategory category = findCategory(request.categoryCode());
        validator.checkCategory(category);                              // the same refusals create gives

        List<PrecheckDto.Warning> warnings = new ArrayList<>();
        findOpenDuplicate(customer, category).ifPresent(existing -> warnings.add(new PrecheckDto.Warning(
                "DUPLICATE_OPEN_TICKET",
                "Ticket " + existing.displayNumber() + " is already open for this problem.",
                existing.displayNumber())));
        // TODO (E6 incidents): open incident on the same service → warning "Will link to INC-301".
        return new PrecheckDto(warnings);
    }




    /** POST /api/tickets/{number}/steps (agent) and /api/review/tickets/{number}/steps (agent or reviewer). */
    @Transactional
    public TicketDto takeStep(Long ticketNumber, TakeStepRequest request)
    {
        Ticket ticket = getEntity(ticketNumber);
        applyStep(ticket, request.step(), currentActor(), currentUserService.getCurrentUserEntity(), request.reason());
        return toDto(ticket);
    }

    /** The only way a ticket changes status: the step machine says who and from where, the status machine guards the move. */
    @Transactional
    public void applyStep(Ticket ticket, TicketStep step, StepActor actor, User user, String reason)
    {
        stepMachine.checkActor(step, actor);                                   // 422 STEP_NOT_YOURS
        if (step == TicketStep.REVIEWER_REJECTS && isBlank(reason)) {
            throw new BusinessRuleException(ErrorCode.REASON_REQUIRED, "Say why the fix is rejected.");
        }

        TicketStatus from = ticket.getStatus();
        TicketStatus to = step.getTo();
        Long userId = user == null ? null : user.getId();
        if (step.getFrom() != from || !statusMachine.canMove(from, to)) {
            // audit TICKET_TRANSITION_REJECTED, then 422
            events.publishEvent(new TicketTransitionRejectedEvent(ticket.getId(), ticket.getTicketNumber(),
                    from, to, userId));
            throw new InvalidStatusTransitionException(step, from);
        }

        Instant now = clock.instant();
        // A line crossed since the last SLA check is announced here: the state saved below would hide it from that check.
        SlaState previous = ticket.getSlaState();
        SlaSnapshot before = slaService.evaluate(ticket, now);
        if (ticket.isOpen() && !ticket.isTriage() && ticket.updateSlaState(before.state())) {
            SlaScheduler.publishCrossing(events, ticket, previous, before, now);
        }
        ticket.moveTo(to, now);
        ticket.updateSlaState(slaService.evaluate(ticket, now).state());

        events.publishEvent(new TicketStatusChangedEvent(ticket.getId(), ticket.getTicketNumber(),
                from, to, step, isBlank(reason) ? null : reason.trim(), userId));
    }

    /** The review queue: SRE fixes waiting for review (agent or reviewer), oldest first. */
    @Transactional(readOnly = true)
    public List<TicketDto> inReview()
    {
        return ticketRepository.findByStatusOrderByCreatedAtAsc(TicketStatus.IN_REVIEW).stream().map(this::toDto).toList();
    }



    @Transactional(readOnly = true)
    public TicketDto get(Long ticketNumber)
    {
        return toDto(getEntity(ticketNumber));
    }


    @Transactional(readOnly = true)
    public Ticket getEntity(Long ticketNumber)
    {
        return ticketRepository.findByTicketNumber(ticketNumber)
                .orElseThrow(() -> new TicketNotFoundException(ticketNumber));
    }



    private TicketCategory findCategory(String code)
    {
        return categoryRepository.findByCodeIgnoreCase(code.trim())
                .orElseThrow(() -> new CategoryNotFoundException(code));
    }


    private Optional<Ticket> findOpenDuplicate(Customer customer, TicketCategory category)
    {
        return ticketRepository.findFirstByCustomerIdAndCategoryIdAndStatusNotIn(
                customer.getId(), category.getId(), CLOSED_STATUSES);
    }

    private TicketDto toDto(Ticket ticket)
    {
        // Outside Troubleshooting an unfinished run is stale: starting a guide abandons it.
        Long activeRun = ticket.getStatus() != TicketStatus.TROUBLESHOOTING ? null
                : guideRuns.findByTicketIdAndCompletedAtIsNull(ticket.getId()).map(GuideRun::getId).orElse(null);
        StepActor actor = currentActor();
        TicketDto dto = TicketMapper.toDto(ticket, stepMachine.available(ticket.getStatus(), actor), slaService.evaluate(ticket),
                guideMatcher.hasGuideFor(ticket), activeRun, inIncident(ticket), notSentToSre(ticket));
        return actor == StepActor.REVIEWER ? dto.withoutCustomer() : dto;   // E1-S2: the Reviewer never sees customer data
    }

    /** Only With SRE depends on it (E5-S6), so other tickets skip the lookup. */
    private boolean inIncident(Ticket ticket)
    {
        return ticket.getStatus() == TicketStatus.WITH_SRE && incidentMembership.incidentOf(ticket.getId()).isPresent();
    }

    /** Only Escalated depends on it, so other tickets skip the lookup. */
    private boolean notSentToSre(Ticket ticket)
    {
        return ticket.getStatus() == TicketStatus.ESCALATED
                && !incidentMembership.notSentToSre(List.of(ticket.getId())).isEmpty();
    }

    private StepActor currentActor()
    {
        return StepActor.of(currentUserService.getCurrentUser().role());
    }

    /** E3-S1: the error code of the customer's latest failure on this ticket's service. */
    private Optional<String> latestFailureCode(Customer customer, TicketCategory category)
    {
        String service = category.getParent() == null ? category.getCode() : category.getParent().getCode();
        return activityRepository.findFirstByCustomerIdAndServiceAndResultOrderByOccurredAtDesc(
                        customer.getId(), service, ActivityResult.FAILURE)
                .map(CustomerActivity::getErrorCode);
    }

    private static boolean isBlank(String value)
    {
        return value == null || value.isBlank();
    }
}
