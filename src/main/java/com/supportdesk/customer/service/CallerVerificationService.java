package com.supportdesk.customer.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import java.util.Map;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.event.UserLoggedOutEvent;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.customer.dto.CustomerDtos.VerificationStatusDto;
import com.supportdesk.customer.entity.CallerVerification;
import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.enums.VerificationCheck;
import com.supportdesk.customer.exception.CallerNotVerifiedException;
import com.supportdesk.customer.repository.CallerVerificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;


@Service
@RequiredArgsConstructor
public class CallerVerificationService
{
    static final int MIN_CHECKS = 2;                                   // E2 rule
    static final Duration VALID_FOR = Duration.ofMinutes(30);          // safety limit if the call is not ended

    private final CallerVerificationRepository verificationRepository;
    private final CustomerLookupService customerLookup;
    private final CurrentUserService currentUserService;
    private final Clock clock;
    private final AuditService auditService;


    @Transactional
    public VerificationStatusDto verify(String cif, Set<VerificationCheck> passedChecks)
    {
        if (passedChecks == null || passedChecks.size() < MIN_CHECKS) {
            throw new BusinessRuleException(ErrorCode.TOO_FEW_CHECKS);
        }
        Customer customer = customerLookup.getByCif(cif);
        User agent = currentUserService.getCurrentUserEntity();
        Instant now = clock.instant();

        endActive(agent.getId(), customer, now);                       // only one active per agent + customer
        CallerVerification verification = verificationRepository.save(
                new CallerVerification(customer, agent, passedChecks, now, now.plus(VALID_FOR)));
        auditService.recordForCurrentUser(AuditAction.CALLER_VERIFIED, "CUSTOMER", customer.getCif(), null,
                Map.of("checks", passedChecks));

        return toDto(customer, verification);
    }


    /** E2-S2 "Caller failed": nothing stays unlocked, and the failure is audited. */
    @Transactional
    public void recordFailed(String cif)
    {
        Customer customer = customerLookup.getByCif(cif);
        endActive(currentUserService.getCurrentUserId(), customer, clock.instant());
        auditService.recordForCurrentUser(AuditAction.CALLER_VERIFICATION_FAILED, "CUSTOMER", customer.getCif(),
                null, null);
    }


    @Transactional
    public void endCall(String cif)
    {
        Customer customer = customerLookup.getByCif(cif);
        endActive(currentUserService.getCurrentUserId(), customer, clock.instant());
    }


    @Transactional(readOnly = true)
    public VerificationStatusDto getStatus(String cif)
    {
        Customer customer = customerLookup.getByCif(cif);
        return findActive(currentUserService.getCurrentUserId(), customer)
                .map(v -> toDto(customer, v))
                .orElse(new VerificationStatusDto(customer.getCif(), false, Set.of(), null, null));
    }


    @Transactional(readOnly = true)
    public CallerVerification requireVerified(Customer customer)
    {
        return findActive(currentUserService.getCurrentUserId(), customer)
                .orElseThrow(CallerNotVerifiedException::new);
    }



    private Optional<CallerVerification> findActive(Long agentId, Customer customer)
    {
        return verificationRepository
                .findFirstByAgentIdAndCustomerIdAndEndedAtIsNullAndExpiresAtAfterOrderByVerifiedAtDesc(
                        agentId, customer.getId(), clock.instant());
    }

    private void endActive(Long agentId, Customer customer, Instant now)
    {
        verificationRepository.endAll(agentId, customer.getId(), now);
    }

    /** E2: a verification lasts for the session, so it ends with it (in the logout transaction). */
    @EventListener
    public void onLogout(UserLoggedOutEvent loggedOut)
    {
        verificationRepository.endAllOfAgent(loggedOut.userId(), clock.instant());
    }

    private static VerificationStatusDto toDto(Customer customer, CallerVerification v)
    {
        return new VerificationStatusDto(customer.getCif(), true, v.getPassedChecks(),
                v.getVerifiedAt(), v.getExpiresAt());
    }
}
