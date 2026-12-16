package com.supportdesk.monitor.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.incident.service.OpenIncidentLinker;
import com.supportdesk.monitor.dto.ErrorRuleDtos.CreateErrorRuleRequest;
import com.supportdesk.monitor.dto.ErrorRuleDtos.ErrorRuleDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.RuleSavedDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.UpdateErrorRuleRequest;
import com.supportdesk.monitor.entity.ErrorRule;
import com.supportdesk.monitor.repository.DetectedErrorEventRepository;
import com.supportdesk.monitor.repository.ErrorRuleRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.repository.TicketRepository;
import com.supportdesk.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * E8-S1 "Map to a rule" and E8-S4 rules: the Guide Admin decides how an error code becomes a ticket. Saving an active
 * rule moves every open triage ticket with its code to the agent queue in the same transaction: they take the rule's
 * category, issue and priority, their SLA starts then, and an OPEN incident for the code picks them up.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErrorRuleAdminService
{
    public static final String ENTITY = "ERROR_RULE";
    static final Duration EVENT_WINDOW = Duration.ofDays(7);
    private static final List<TicketStatus> CLOSED = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final ErrorRuleRepository rules;
    private final TicketCategoryRepository categories;
    private final TicketRepository tickets;
    private final DetectedErrorEventRepository events;
    private final TicketService ticketService;
    private final OpenIncidentLinker incidentLinker;
    private final AuditService auditService;
    private final Clock clock;

    /** GET /api/admin/error-rules */
    @Transactional(readOnly = true)
    public List<ErrorRuleDto> list()
    {
        Instant now = clock.instant();
        Map<String, Long> eventCounts = counts(events.countByErrorCodeSince(now.minus(EVENT_WINDOW)));
        Map<String, Long> openCounts = counts(tickets.countOpenByErrorCode(CLOSED));
        return rules.findAllByOrderByErrorCodeAsc().stream()
                .map(rule -> dto(rule, eventCounts, openCounts))
                .toList();
    }

    /** POST /api/admin/error-rules: Map to a rule. */
    @Transactional
    public RuleSavedDto create(CreateErrorRuleRequest request)
    {
        String code = request.errorCode().trim().toUpperCase(Locale.ROOT);
        if (rules.findByErrorCode(code).isPresent()) {
            throw new BusinessRuleException(ErrorCode.ERROR_RULE_EXISTS,
                    "Error code " + code + " already has a rule. Edit it with PUT /api/admin/error-rules/" + code + ".");
        }
        TicketCategory category = usableCategory(request.categoryCode());
        Instant now = clock.instant();
        ErrorRule rule = rules.save(new ErrorRule(code, category, request.issue(), request.priority(),
                request.autoEscalate(), now));
        List<String> moved = moveTriageTickets(rule, now);

        Map<String, Object> after = state(rule);
        after.put("movedTickets", moved);
        auditService.recordForCurrentUser(AuditAction.ERROR_RULE_CREATED, ENTITY, code, null, after);
        log.info("Error rule {} created; {} triage ticket(s) moved to the queue", code, moved.size());
        return new RuleSavedDto(single(rule), moved.size(), moved);
    }

    /** PUT /api/admin/error-rules/{code}: edit, deactivate, or turn back on. */
    @Transactional
    public RuleSavedDto update(String errorCode, UpdateErrorRuleRequest request)
    {
        String code = errorCode.trim().toUpperCase(Locale.ROOT);
        ErrorRule rule = rules.findByErrorCode(code).orElseThrow(() -> new ApiException(ErrorCode.ERROR_RULE_NOT_FOUND,
                "There is no rule for error code " + code + "."));
        TicketCategory category = usableCategory(request.categoryCode());
        Instant now = clock.instant();
        Map<String, Object> before = state(rule);

        rule.update(category, request.issue(), request.priority(), request.autoEscalate(), now);
        if (request.active() && !rule.isActive()) {
            rule.activate(now);
        } else if (!request.active() && rule.isActive()) {
            rule.deactivate(now);
        }
        // Active again (or never off): a ticket that reached Triage while it was off now has a rule.
        List<String> moved = rule.isActive() ? moveTriageTickets(rule, now) : List.of();

        Map<String, Object> after = state(rule);
        after.put("movedTickets", moved);
        auditService.recordForCurrentUser(AuditAction.ERROR_RULE_UPDATED, ENTITY, code, before, after);
        return new RuleSavedDto(single(rule), moved.size(), moved);
    }

    /** Moves the code's open triage tickets to the agent queue with the rule's values; returns their numbers. */
    private List<String> moveTriageTickets(ErrorRule rule, Instant now)
    {
        List<Ticket> waiting = tickets.findByTriageTrueAndErrorCodeAndStatusNotInOrderByCreatedAtAsc(
                rule.getErrorCode(), CLOSED);
        for (Ticket ticket : waiting) {
            ticketService.leaveTriage(ticket, rule.getCategory(), rule.getIssue(), rule.getPriority(), now);
            incidentLinker.linkIfOpenIncident(ticket);
        }
        return waiting.stream().map(Ticket::displayNumber).toList();
    }

    private TicketCategory usableCategory(String categoryCode)
    {
        TicketCategory category = categories.findByCodeIgnoreCase(categoryCode.trim())
                .filter(TicketCategory::isUsable)
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.CATEGORY_NOT_FOUND,
                        "There is no active category with the code '" + categoryCode + "'."));
        if (!category.isSubCategory()) {                       // the same rule as an agent's ticket
            throw new BusinessRuleException(ErrorCode.SUBCATEGORY_REQUIRED,
                    "'" + category.getCode() + "' is a top-level category; choose one of its sub-categories.");
        }
        return category;
    }

    private ErrorRuleDto single(ErrorRule rule)
    {
        Instant since = clock.instant().minus(EVENT_WINDOW);
        return dto(rule, counts(events.countByErrorCodeSince(since)), counts(tickets.countOpenByErrorCode(CLOSED)));
    }

    private static ErrorRuleDto dto(ErrorRule rule, Map<String, Long> eventCounts, Map<String, Long> openCounts)
    {
        TicketCategory category = rule.getCategory();
        return new ErrorRuleDto(rule.getErrorCode(), category.getCode(), category.fullName(), rule.getIssue(),
                rule.getPriority(), rule.isAutoEscalate(), rule.isActive(),
                eventCounts.getOrDefault(rule.getErrorCode(), 0L), openCounts.getOrDefault(rule.getErrorCode(), 0L),
                rule.getCreatedAt(), rule.getUpdatedAt());
    }

    private static Map<String, Long> counts(List<Object[]> rows)
    {
        return rows.stream().collect(Collectors.toMap(row -> ((String) row[0]).toUpperCase(Locale.ROOT),
                row -> ((Number) row[1]).longValue(), Long::sum));
    }

    private static Map<String, Object> state(ErrorRule rule)
    {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("errorCode", rule.getErrorCode());
        state.put("categoryCode", rule.getCategory().getCode());
        state.put("issue", rule.getIssue());
        state.put("priority", rule.getPriority().name());
        state.put("autoEscalate", rule.isAutoEscalate());
        state.put("active", rule.isActive());
        return state;
    }
}
