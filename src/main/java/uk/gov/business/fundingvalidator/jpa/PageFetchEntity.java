package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.page.PageReading;

/** One attempt to fetch a page, with the copy of the page if it was read. It is saved once and never changed. */
@Entity
@Table(name = "page_fetches")
public class PageFetchEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    private String requestedAddress;
    private String outcome;
    private @Nullable Integer statusCode;
    private Instant fetchedAt;
    private @Nullable String finalAddress;
    private @Nullable String fingerprint;
    private @Nullable String copy;

    // Set by the query that removes old copies.
    @Column(insertable = false, updatable = false)
    private @Nullable Instant copyRemovedAt;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected PageFetchEntity() {}

    public PageFetchEntity(String requestedAddress, PageReading reading, Instant fetchedAt) {
        this.id = UUID.randomUUID();
        // The database cannot hold this character. An address with one in it is never allowed, but is still recorded.
        this.requestedAddress = requestedAddress.replace("\0", "");
        this.outcome = reading.outcome().code();
        this.statusCode = reading.statusCode();
        this.fetchedAt = fetchedAt;
        PageReading.Page page = reading.page();
        if (page != null) {
            this.finalAddress = page.address();
            this.fingerprint = page.fingerprint();
            this.copy = page.copy();
        }
    }

    @Override
    public UUID getId() {
        return id;
    }

    // It is only ever saved when it is made, so there is no need to look for it in the database first. Because of this,
    // the repository's delete and deleteAll do nothing, without saying so. deleteAllInBatch does work.
    @Override
    public boolean isNew() {
        return true;
    }

    public String getRequestedAddress() {
        return requestedAddress;
    }

    public FetchOutcome getOutcome() {
        return FetchOutcome.of(outcome);
    }

    public @Nullable Integer getStatusCode() {
        return statusCode;
    }

    public Instant getFetchedAt() {
        return fetchedAt;
    }

    /** Where the page came from, after any redirects. Null if it was not read. */
    public @Nullable String getFinalAddress() {
        return finalAddress;
    }

    public @Nullable String getFingerprint() {
        return fingerprint;
    }

    /** Null if the page was not read, or if the copy has been kept for long enough and removed. */
    public @Nullable String getCopy() {
        return copy;
    }

    public @Nullable Instant getCopyRemovedAt() {
        return copyRemovedAt;
    }
}
