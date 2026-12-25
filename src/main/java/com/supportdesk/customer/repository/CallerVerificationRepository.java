package com.supportdesk.customer.repository;

import com.supportdesk.customer.entity.CallerVerification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;


public interface CallerVerificationRepository extends JpaRepository<CallerVerification, Long>
{

    Optional<CallerVerification> findFirstByAgentIdAndCustomerIdAndEndedAtIsNullAndExpiresAtAfterOrderByVerifiedAtDesc(
            Long agentId, Long customerId, Instant now);

    /** Every open one, not just the newest: a double-clicked Confirm leaves two. */
    @Modifying
    @Query("update CallerVerification v set v.endedAt = :now where v.agent.id = :agentId "
            + "and v.customer.id = :customerId and v.endedAt is null")
    int endAll(Long agentId, Long customerId, Instant now);

    @Modifying
    @Query("update CallerVerification v set v.endedAt = :now where v.agent.id = :agentId and v.endedAt is null")
    int endAllOfAgent(Long agentId, Instant now);
}
