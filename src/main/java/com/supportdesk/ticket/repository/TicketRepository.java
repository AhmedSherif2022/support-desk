package com.supportdesk.ticket.repository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;



public interface TicketRepository extends JpaRepository<Ticket, Long>, JpaSpecificationExecutor<Ticket> {


    @EntityGraph(attributePaths = {"customer", "category", "category.parent", "assignedAgent"})
    Optional<Ticket> findByTicketNumber(Long ticketNumber);

    /**
     * Incident grouping: open tickets agents created since {@code since}, with a platform, not in any incident yet.
     * Category and customer come with them, ordered by creation time.
     */
    @Query("""
            SELECT t FROM Ticket t
            JOIN FETCH t.category
            JOIN FETCH t.customer
            WHERE t.origin = com.supportdesk.ticket.enums.TicketOrigin.MANUAL
              AND t.platform IS NOT NULL
              AND t.status NOT IN :closedStatuses
              AND t.createdAt >= :since
              AND NOT EXISTS (SELECT 1 FROM IncidentTicket it WHERE it.ticket = t)
            ORDER BY t.createdAt, t.id
            """)
    List<Ticket> findAgentTicketsForGrouping(@Param("closedStatuses") Collection<TicketStatus> closedStatuses,
                                            @Param("since") Instant since);


    Optional<Ticket> findFirstByCustomerIdAndCategoryIdAndStatusNotIn(Long customerId,
                                                                      Long categoryId,
                                                                      Collection<TicketStatus> closedStatuses);


    long countByCustomerIdAndStatusNotIn(Long customerId, Collection<TicketStatus> closedStatuses);

    @EntityGraph(attributePaths = {"category", "category.parent"})
    List<Ticket> findByCustomerIdOrderByCreatedAtDesc(Long customerId);


    @EntityGraph(attributePaths = {"customer", "category", "category.parent", "assignedAgent"})
    List<Ticket> findByStatusNotIn(Collection<TicketStatus> closedStatuses);

    List<Ticket> findByStatusOrderByCreatedAtAsc(TicketStatus status);

    /** E8-S1: open tickets waiting in Triage, oldest first, with their customer. */
    @EntityGraph(attributePaths = {"customer"})
    List<Ticket> findByTriageTrueAndStatusNotInOrderByCreatedAtAsc(Collection<TicketStatus> closedStatuses);

    /** E8-S1: the open triage tickets of one error code, oldest first, locked: a rule is moving them to the queue. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Ticket> findByTriageTrueAndErrorCodeAndStatusNotInOrderByCreatedAtAsc(String errorCode,
                                                                              Collection<TicketStatus> closedStatuses);

    /** E8-S4: open tickets per error code, as [errorCode, count]. */
    @Query("SELECT t.errorCode, COUNT(t) FROM Ticket t WHERE t.status NOT IN :closed AND t.errorCode IS NOT NULL "
            + "GROUP BY t.errorCode")
    List<Object[]> countOpenByErrorCode(@Param("closed") Collection<TicketStatus> closedStatuses);


    @Query(value = "SELECT nextval('ticket_number_seq')", nativeQuery = true)
    Long nextTicketNumber();


    // E6-S2: open ticket (any origin) for the same customer + error code, opened since the duplicate window began.
    Optional<Ticket> findFirstByCustomerIdAndErrorCodeAndStatusNotInAndCreatedAtAfterOrderByCreatedAtDesc(
            Long customerId, String errorCode, Collection<TicketStatus> closedStatuses, Instant since);


    /** Priority suggestion: how agents prioritised tickets in one sub-category since a date (manual tickets only). */
    @Query("SELECT t.priority AS priority, COUNT(t) AS tickets FROM Ticket t "
            + "WHERE t.category.id = :categoryId AND t.origin = com.supportdesk.ticket.enums.TicketOrigin.MANUAL "
            + "AND t.createdAt >= :since GROUP BY t.priority")
    List<PriorityCount> countManualPrioritiesSince(@Param("categoryId") Long categoryId, @Param("since") Instant since);

    interface PriorityCount
    {
        TicketPriority getPriority();

        long getTickets();
    }

    /**
     * E7-S2 match count: open tickets on these platforms whose customer error code is one of the guide's codes. The
     * same rule as Guide.matchFor: an error code copied from the category is not the customer's, so it never matches.
     * Pass a non-empty list of codes (a placeholder when the guide has none).
     */
    @Query("""
            SELECT count(t) FROM Ticket t
            WHERE t.status NOT IN :closedStatuses
              AND t.platform IN :platforms
              AND t.errorCodeFromCategory = false
              AND t.errorCode IN :errorCodes
            """)
    long countOpenMatchingErrorCodes(@Param("closedStatuses") Collection<TicketStatus> closedStatuses,
                                     @Param("platforms") Collection<com.supportdesk.customer.enums.Platform> platforms,
                                     @Param("errorCodes") Collection<String> errorCodes);

    /** E7-S2 match count: open tickets on these platforms in the guide's category that no error code matched. */
    @Query("""
            SELECT count(t) FROM Ticket t
            WHERE t.status NOT IN :closedStatuses
              AND t.platform IN :platforms
              AND upper(t.category.code) = upper(:categoryCode)
              AND (t.errorCodeFromCategory = true OR t.errorCode IS NULL OR t.errorCode NOT IN :errorCodes)
            """)
    long countOpenMatchingCategoryOnly(@Param("closedStatuses") Collection<TicketStatus> closedStatuses,
                                       @Param("platforms") Collection<com.supportdesk.customer.enums.Platform> platforms,
                                       @Param("categoryCode") String categoryCode,
                                       @Param("errorCodes") Collection<String> errorCodes);
}
