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

    /**
     * E8-S2: runs of every version of each guide started since {@code since}, with how they ended. A row is
     * [guideId, guideTitle, runs, resolved, escalated, followUp, abandoned], most runs first. Only guides with a run in
     * the window appear. A run is abandoned when it finished without an outcome, or when it is still open after the
     * grace period: no completion and started before {@code activeCutoff}.
     */
    @Query(value = """
            SELECT v.guide_id                                              AS guide_id,
                   g.title                                                 AS guide_title,
                   count(s.id)                                             AS runs,
                   count(s.id) FILTER (WHERE s.outcome_type = 'RESOLVED')   AS resolved,
                   count(s.id) FILTER (WHERE s.outcome_type = 'ESCALATE')   AS escalated,
                   count(s.id) FILTER (WHERE s.outcome_type = 'FOLLOW_UP')  AS follow_up,
                   count(s.id) FILTER (WHERE (s.completed_at IS NOT NULL AND s.outcome_type IS NULL)
                                     OR (s.completed_at IS NULL AND s.started_at < :activeCutoff)) AS abandoned
            FROM guide_versions v
            JOIN guides g ON g.id = v.guide_id
            JOIN troubleshooting_sessions s ON s.guide_version_id = v.id
            WHERE s.started_at >= :since
            GROUP BY v.guide_id, g.title
            ORDER BY count(s.id) DESC, g.title
            """, nativeQuery = true)
    List<Object[]> analyticsByGuide(@Param("since") Instant since, @Param("activeCutoff") Instant activeCutoff);

    /**
     * E8-S2: where the abandoned and escalated runs of each guide stopped, per step. A row is
     * [guideId, stepKey, question, abandoned, escalated, ended]. The step is replayed from the run's answers on the
     * version it is pinned to: the step it is sitting on, or, for a run that escalated, the step whose answer led to
     * the outcome; a run with no answer stopped on its tree's start step. The question is the one the agents saw.
     */
    @Query(value = """
            WITH run_rows AS (
                SELECT s.id,
                       s.started_at,
                       s.completed_at,
                       s.outcome_type,
                       v.guide_id,
                       v.tree,
                       (SELECT a.step_key FROM troubleshooting_answers a
                        WHERE a.session_id = s.id ORDER BY a.position DESC LIMIT 1) AS last_step,
                       (SELECT a.answer_key FROM troubleshooting_answers a
                        WHERE a.session_id = s.id ORDER BY a.position DESC LIMIT 1) AS last_answer
                FROM troubleshooting_sessions s
                JOIN guide_versions v ON v.id = s.guide_version_id
                WHERE s.started_at >= :since
            ),
            ended AS (
                SELECT guide_id,
                       tree,
                       CASE
                           WHEN outcome_type = 'ESCALATE' THEN last_step
                           WHEN last_step IS NULL THEN tree->>'start'
                           ELSE coalesce((SELECT answer->>'next'
                                          FROM jsonb_array_elements(tree->'steps'->last_step->'answers') AS answer
                                          WHERE answer->>'key' = last_answer), last_step)
                       END AS step_key,
                       (completed_at IS NOT NULL AND outcome_type IS NULL) AS abandoned_finished,
                       (completed_at IS NULL AND started_at < :activeCutoff) AS abandoned_active,
                       (outcome_type = 'ESCALATE') AS escalated
                FROM run_rows
            )
            SELECT guide_id,
                   step_key,
                   max(tree->'steps'->step_key->>'question') AS question,
                   count(*) FILTER (WHERE abandoned_finished OR abandoned_active) AS abandoned,
                   count(*) FILTER (WHERE escalated) AS escalated,
                   count(*) FILTER (WHERE abandoned_finished OR abandoned_active OR escalated) AS ended
            FROM ended
            WHERE step_key IS NOT NULL
            GROUP BY guide_id, step_key
            """, nativeQuery = true)
    List<Object[]> stoppedStepsByGuide(@Param("since") Instant since, @Param("activeCutoff") Instant activeCutoff);
}
