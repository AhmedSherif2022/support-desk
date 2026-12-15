package com.supportdesk.guide.entity;

import com.supportdesk.auth.entity.User;
import com.supportdesk.common.entity.BaseEntity;
import com.supportdesk.guide.enums.GuideVersionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "guide_versions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuideVersion extends BaseEntity
{
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "guide_id")
    private Guide guide;

    @Column(nullable = false)
    private int versionNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private GuideVersionState state;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private GuideTree tree;

    private Instant publishedAt;

    // E7 review trail (V28). Member 2 fills the author's side; Member 4 the reviewer's.

    /** Who started this version. Null on versions written before E7. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    private User author;

    /** Why the author changed the guide, written on submit. */
    @Column(length = 500)
    private String changeReason;

    private Instant submittedAt;

    /** The version this one was copied from; null for a guide's first version. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "based_on_version_id")
    private GuideVersion basedOnVersion;

    /** The draft's own match rules. Null on versions written before E7: the guide's own rules apply. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private GuideMatchRules matchRules;

    /** The Reviewer who decided on this version (approve, schedule or send back). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by_id")
    private User reviewedBy;

    private Instant reviewedAt;

    /** The Reviewer's note: required when sending back, optional on approval. */
    @Column(length = 1000)
    private String reviewNote;

    /** When a SCHEDULED version goes live (ScheduledPublishJob). */
    private Instant publishAt;

    /** E7-S2: a new DRAFT, either a guide's first version or a copy of another version (basedOn). */
    public static GuideVersion draft(Guide owner, int number, GuideTree draftTree, GuideMatchRules rules,
                                     User writer, GuideVersion basedOn)
    {
        GuideVersion version = new GuideVersion();
        version.guide = owner;
        version.versionNumber = number;
        version.state = GuideVersionState.DRAFT;
        version.tree = draftTree;
        version.matchRules = rules;
        version.author = writer;
        version.basedOnVersion = basedOn;
        return version;
    }

    public boolean isDraft()
    {
        return state == GuideVersionState.DRAFT;
    }

    /** True when this user started the version. A version with no author (before E7, or the seed) is nobody's. */
    public boolean isAuthoredBy(User user)
    {
        return author != null && user != null && author.getId().equals(user.getId());
    }

    /** The rules this version would be matched by once live: its own, or the guide's for a pre-E7 version. */
    public GuideMatchRules effectiveMatchRules()
    {
        return this.matchRules != null ? this.matchRules : GuideMatchRules.of(this.guide);
    }

    /** E7-S2: saves the editor's tree and rules. The caller has checked the version is a DRAFT. */
    public void edit(GuideTree newTree, GuideMatchRules newRules)
    {
        this.tree = newTree;
        this.matchRules = newRules;
    }

    /** E7-S2: hands the draft to a Reviewer. The caller has checked it is a DRAFT with no problems. */
    public void submit(String reason, Instant now)
    {
        this.state = GuideVersionState.IN_REVIEW;
        this.changeReason = reason;
        this.submittedAt = now;
    }

    /** E7-S6: back to the author as a DRAFT, with what to change; a SCHEDULED version loses its publish time. */
    public void sendBack(User reviewer, String note, Instant now)
    {
        this.state = GuideVersionState.DRAFT;
        this.publishAt = null;
        review(reviewer, note, now);
    }

    /** E7-S6: approved to go live at a set time; ScheduledPublishJob publishes it then. */
    public void schedule(User reviewer, String note, Instant at, Instant now)
    {
        this.state = GuideVersionState.SCHEDULED;
        this.publishAt = at;
        review(reviewer, note, now);
    }

    /** E7-S6: approved to go live now; GuidePublisher makes it LIVE in the same transaction. */
    public void approve(User reviewer, String note, Instant now)
    {
        review(reviewer, note, now);
    }

    /** E7-S6: what agents run from now on. Its rules are stored on it, so a later rollback brings back these rules. */
    public void goLive(Instant now)
    {
        this.matchRules = effectiveMatchRules();
        this.state = GuideVersionState.LIVE;
        this.publishedAt = now;
    }

    /** E7-S6: replaced by a newer version. Keeps its rules first: the guide's own columns are about to change. */
    public void retire()
    {
        this.matchRules = effectiveMatchRules();
        this.state = GuideVersionState.RETIRED;
    }

    private void review(User reviewer, String note, Instant now)
    {
        this.reviewedBy = reviewer;
        this.reviewedAt = now;
        this.reviewNote = note;
    }
}
