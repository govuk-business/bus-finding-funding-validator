package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.ProposedChangeReason;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;
import uk.gov.business.fundingvalidator.service.RequestedBy;

/**
 * A change to a published scheme for a person to decide about, because its page has changed, its page has gone or its
 * closing date has passed. The last two are reasons to close it.
 */
@Entity
@Table(name = "proposed_changes")
public class ProposedChangeEntity {

    @Id
    private UUID id;

    // Null until it is saved. A change to one that has changed since it was read is refused.
    @Version
    private @Nullable Integer version;

    private String schemeId;
    private String schemeName;
    private String address;
    private String state;

    // The ProposedChangeContent, as JSON.
    @JdbcTypeCode(SqlTypes.JSON)
    private @Nullable String content;

    // Both null if the page has not changed.
    private @Nullable UUID pageFetchId;
    private @Nullable UUID comparedWithId;

    private @Nullable UUID pageGoneId;
    private @Nullable LocalDate closingDatePassed;
    private Instant foundAt;
    private Instant updatedAt;

    // What a person decided. All null unless they have. The reason is only for a rejection.
    private @Nullable String decidedBy;
    private @Nullable String decidedByService;
    private @Nullable String decidedWithToken;
    private @Nullable Instant decidedAt;
    private @Nullable String rejectionReason;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected ProposedChangeEntity() {}

    public ProposedChangeEntity(String schemeId, Instant time) {
        this.id = UUID.randomUUID();
        this.schemeId = schemeId;
        this.state = ProposedChangeState.WAITING_FOR_REVIEW.code();
        this.foundAt = time;
    }

    /**
     * The page has changed. As it was read, it has not gone.
     *
     * @param pageFetchId the copy of the page it was read from
     * @param comparedWithId the copy from before the page first changed
     */
    public void found(
            String schemeName, String address, String content, UUID pageFetchId, UUID comparedWithId, Instant time) {
        about(schemeName, address, content, time);
        this.pageFetchId = pageFetchId;
        this.comparedWithId = comparedWithId;
        this.pageGoneId = null;
    }

    /**
     * There is no change to the page to decide about.
     *
     * @param content only the scheme as it is published
     */
    public void noPageChange(String schemeName, String address, String content, Instant time) {
        about(schemeName, address, content, time);
        this.pageFetchId = null;
        this.comparedWithId = null;
    }

    private void about(String schemeName, String address, String content, Instant time) {
        this.schemeName = schemeName;
        this.address = address;
        this.content = content;
        this.updatedAt = time;
    }

    /** @param pageGoneId the fetch that found that the page had gone. Null if it has not, or has come back */
    public void pageGone(@Nullable UUID pageGoneId, Instant time) {
        this.pageGoneId = pageGoneId;
        this.updatedAt = time;
    }

    /** @param closingDate the date that is published. Null if it has not passed */
    public void closingDatePassed(@Nullable LocalDate closingDate, Instant time) {
        this.closingDatePassed = closingDate;
        this.updatedAt = time;
    }

    /** There is no longer a reason for it. What the last ones were stays on the record. */
    public void withdraw(Instant time) {
        this.state = ProposedChangeState.WITHDRAWN.code();
        this.updatedAt = time;
    }

    public void approve(RequestedBy person, Instant time) {
        decide(ProposedChangeState.APPROVED, person, time);
    }

    public void reject(String reason, RequestedBy person, Instant time) {
        decide(ProposedChangeState.REJECTED, person, time);
        this.rejectionReason = reason;
    }

    private void decide(ProposedChangeState decision, RequestedBy person, Instant time) {
        this.state = decision.code();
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

    public String getSchemeId() {
        return schemeId;
    }

    public String getSchemeName() {
        return schemeName;
    }

    public String getAddress() {
        return address;
    }

    public ProposedChangeState getState() {
        return ProposedChangeState.of(state);
    }

    /** Never null while it is waiting for review. Null once it has ended and a copy of the page has been removed. */
    public @Nullable String getContent() {
        return content;
    }

    /** Never empty. */
    public List<ProposedChangeReason> getReasons() {
        var reasons = new ArrayList<ProposedChangeReason>();
        if (hasPageChange()) {
            reasons.add(ProposedChangeReason.PAGE_CHANGED);
        }
        if (pageGoneId != null) {
            reasons.add(ProposedChangeReason.PAGE_GONE);
        }
        if (closingDatePassed != null) {
            reasons.add(ProposedChangeReason.CLOSING_DATE_PASSED);
        }
        return reasons;
    }

    public boolean hasPageChange() {
        return comparedWithId != null;
    }

    /** The copy the change was read from. Null if the page has not changed. */
    public @Nullable UUID getPageFetchId() {
        return pageFetchId;
    }

    /** The copy from before the page first changed. Null if it has not. */
    public @Nullable UUID getComparedWithId() {
        return comparedWithId;
    }

    /** The fetch that found that the page had gone. Null if it has not. */
    public @Nullable UUID getPageGoneId() {
        return pageGoneId;
    }

    /** The closing date that was published, and that has passed. Null if none has. */
    public @Nullable LocalDate getClosingDatePassed() {
        return closingDatePassed;
    }

    public Instant getFoundAt() {
        return foundAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public @Nullable String getDecidedBy() {
        return decidedBy;
    }

    public @Nullable Instant getDecidedAt() {
        return decidedAt;
    }

    public @Nullable String getRejectionReason() {
        return rejectionReason;
    }
}
