package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.service.RequestedBy;

/** A scheme read from one or more pages, for a person to review. Its pages are the checks that point to it. */
@Entity
@Table(name = "drafts")
public class DraftEntity {

    @Id
    private UUID id;

    // Null until it is saved. A change to a draft that has changed since it was read is refused.
    @Version
    private @Nullable Integer version;

    private String state;

    // The DraftContent, as JSON.
    @JdbcTypeCode(SqlTypes.JSON)
    private String content;

    // For queries only. The database works it out from the content.
    @Column(insertable = false, updatable = false)
    private @Nullable String schemeName;

    private Instant createdAt;
    private Instant builtAt;

    // What a person decided. All null while it is waiting for review.
    private @Nullable String decidedBy;
    private @Nullable String decidedByService;
    private @Nullable String decidedWithToken;
    private @Nullable Instant decidedAt;
    // Only once it has been approved.
    private @Nullable String schemeId;
    // Only once it has been rejected.
    private @Nullable String rejectionReason;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected DraftEntity() {}

    public DraftEntity(String content, Instant time) {
        this.id = UUID.randomUUID();
        this.state = DraftState.WAITING_FOR_REVIEW.code();
        this.content = content;
        this.createdAt = time;
        this.builtAt = time;
    }

    public void built(String content, Instant time) {
        this.content = content;
        // Always later than before, so that it always counts as a change, and the version goes up. Otherwise a decision
        // made at the same moment as a page with nothing new in it is added would not be seen to clash.
        this.builtAt = time.isAfter(builtAt) ? time : builtAt.plusMillis(1);
    }

    /** A person has approved it, to be published with this ID. */
    public void approve(String schemeId, RequestedBy person, Instant time) {
        decide(DraftState.BEING_PUBLISHED, person, time);
        this.schemeId = schemeId;
    }

    /** The funding data API has the scheme. */
    public void published() {
        this.state = DraftState.APPROVED.code();
    }

    /** The funding data API refused the scheme, so it is waiting for review again. */
    public void notPublished() {
        this.state = DraftState.WAITING_FOR_REVIEW.code();
        this.decidedBy = null;
        this.decidedByService = null;
        this.decidedWithToken = null;
        this.decidedAt = null;
        this.schemeId = null;
    }

    public void reject(String reason, RequestedBy person, Instant time) {
        decide(DraftState.REJECTED, person, time);
        this.rejectionReason = reason;
    }

    private void decide(DraftState state, RequestedBy person, Instant time) {
        this.state = state.code();
        this.decidedBy = person.person();
        this.decidedByService = person.service();
        this.decidedWithToken = person.tokenId();
        this.decidedAt = time;
    }

    public UUID getId() {
        return id;
    }

    /** Goes up with every change. Null until it is saved. */
    public @Nullable Integer getVersion() {
        return version;
    }

    public DraftState getState() {
        return DraftState.of(state);
    }

    public String getContent() {
        return content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getBuiltAt() {
        return builtAt;
    }

    public @Nullable String getDecidedBy() {
        return decidedBy;
    }

    public @Nullable Instant getDecidedAt() {
        return decidedAt;
    }

    public @Nullable String getSchemeId() {
        return schemeId;
    }

    public @Nullable String getRejectionReason() {
        return rejectionReason;
    }
}
