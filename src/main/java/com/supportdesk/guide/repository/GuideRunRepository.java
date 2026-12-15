package com.supportdesk.guide.repository;

import com.supportdesk.guide.entity.GuideRun;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface GuideRunRepository extends JpaRepository<GuideRun, Long>
{
    Optional<GuideRun> findByTicketIdAndCompletedAtIsNull(Long ticketId);

    List<GuideRun> findByTicketIdOrderByStartedAtDescIdDesc(Long ticketId);

    // Answer and Previous rewrite the run's answers; two tabs at once would otherwise interleave them.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GuideRun> findLockedById(Long id);

    /**
     * E7-S1: runs and resolve rate per guide, for the library. One grouped query instead of one per guide.
     * A row is [guideId, runs, completed, resolved]; completed counts the runs that finished with an outcome, and
     * resolved the ones whose outcome was RESOLVED.
     */
    @Query(value = """
            SELECT v.guide_id                                                AS guide_id,
                   count(s.id)                                               AS runs,
                   count(s.outcome_type)                                     AS completed,
                   count(s.id) FILTER (WHERE s.outcome_type = 'RESOLVED')     AS resolved
            FROM guide_versions v
            LEFT JOIN troubleshooting_sessions s ON s.guide_version_id = v.id
            GROUP BY v.guide_id
            """, nativeQuery = true)
    List<Object[]> runStatsByGuide();

    /**
     * E7-S5: completed runs of any version of one guide that ended at each outcome since a time. A row is
     * [outcomeKey, runs]. The Reviewer sees how many tickets ended at an outcome whose type is about to change.
     */
    @Query(value = """
            SELECT s.outcome_key AS outcome_key, count(*) AS runs
            FROM troubleshooting_sessions s
            JOIN guide_versions v ON v.id = s.guide_version_id
            WHERE v.guide_id = :guideId AND s.outcome_key IS NOT NULL AND s.completed_at >= :since
            GROUP BY s.outcome_key
            """, nativeQuery = true)
    List<Object[]> countEndingsOfGuideSince(@Param("guideId") Long guideId, @Param("since") Instant since);

    /** E7-S5: runs of any version of one guide started since a time, for the review header's scope. */
    @Query(value = """
            SELECT count(*)
            FROM troubleshooting_sessions s
            JOIN guide_versions v ON v.id = s.guide_version_id
            WHERE v.guide_id = :guideId AND s.started_at >= :since
            """, nativeQuery = true)
    long countRunsOfGuideSince(@Param("guideId") Long guideId, @Param("since") Instant since);
}
