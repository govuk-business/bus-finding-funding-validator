package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;

/** A page that a member of staff has asked to be checked, and how that is getting on. */
@Entity
@Table(name = "checks")
public class CheckEntity {

    @Id
    private UUID id;

    // Null until it is saved. A change to a check that has changed since it was read is refused.
    @Version
    private @Nullable Integer version;

    private String address;
    private String state;
    private @Nullable String problem;
    private @Nullable UUID pageFetchId;
    private int starts;
    private Instant startAfter;
    private String requestedBy;
    private String requestedByService;
    private String requestedWithToken;
    private Instant requestedAt;
    private @Nullable Instant finishedAt;
    private @Nullable UUID draftId;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected CheckEntity() {}

    public CheckEntity(String address, String person, String service, String tokenId, Instant requestedAt) {
        this(address, person, service, tokenId, requestedAt, null);
    }

    /** @param draftId the draft to add the page to. Null to start a new one */
    public CheckEntity(
            String address,
            String person,
            String service,
            String tokenId,
            Instant requestedAt,
            @Nullable UUID draftId) {
        this.id = UUID.randomUUID();
        this.draftId = draftId;
        this.address = address;
        this.state = CheckState.WAITING.code();
        this.startAfter = requestedAt;
        this.requestedBy = person;
        this.requestedByService = service;
        this.requestedWithToken = tokenId;
        this.requestedAt = requestedAt;
    }

    /** @param time when it can be started again, if nothing has come of it by then */
    public void start(Instant time) {
        state = CheckState.BEING_CHECKED.code();
        startAfter = time;
        starts++;
    }

    public void waitUntil(Instant time, @Nullable UUID pageFetchId) {
        state = CheckState.WAITING.code();
        startAfter = time;
        this.pageFetchId = pageFetchId;
    }

    /** @param draftId the draft the page is now part of */
    public void finish(UUID pageFetchId, UUID draftId, Instant time) {
        this.draftId = draftId;
        state = CheckState.READY_FOR_REVIEW.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    public void giveUp(CheckProblem problem, @Nullable UUID pageFetchId, Instant time) {
        state = CheckState.COULD_NOT_BE_CHECKED.code();
        this.problem = problem.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    public UUID getId() {
        return id;
    }

    /** The page's address, as it is asked for. It can be written differently from what the person entered. */
    public String getAddress() {
        return address;
    }

    public CheckState getState() {
        return CheckState.of(state);
    }

    /** Null unless the page could not be checked. */
    public @Nullable CheckProblem getProblem() {
        return problem == null ? null : CheckProblem.of(problem);
    }

    /** The latest attempt to fetch the page. Null if there has been none. */
    public @Nullable UUID getPageFetchId() {
        return pageFetchId;
    }

    /** How many times it has been started. */
    public int getStarts() {
        return starts;
    }

    public Instant getStartAfter() {
        return startAfter;
    }

    /** The short reference of the person who asked. */
    public String getRequestedBy() {
        return requestedBy;
    }

    public String getRequestedByService() {
        return requestedByService;
    }

    public String getRequestedWithToken() {
        return requestedWithToken;
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }

    public @Nullable Integer getVersion() {
        return version;
    }

    /** The draft the page is for, or is part of once it has been read. Null if it is to start one. */
    public @Nullable UUID getDraftId() {
        return draftId;
    }
}
