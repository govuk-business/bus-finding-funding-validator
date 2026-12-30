package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.CheckProblem;

/** One page to read in a run through the pages of the published schemes, and what came of it. */
@Entity
@Table(name = "reading_run_pages")
public class ReadingRunPageEntity {

    @Id
    private UUID id;

    // Null until it is saved. A change to one that has changed since it was read is refused.
    @Version
    private @Nullable Integer version;

    private UUID runId;
    private String address;
    private List<String> schemeIds;
    private int starts;
    private Instant startAfter;
    private @Nullable UUID pageFetchId;
    private @Nullable String problem;
    private @Nullable Instant finishedAt;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected ReadingRunPageEntity() {}

    /** @param schemeIds the published schemes whose page it is */
    public ReadingRunPageEntity(UUID runId, String address, List<String> schemeIds, Instant startAfter) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.address = address;
        this.schemeIds = List.copyOf(schemeIds);
        this.startAfter = startAfter;
    }

    /** @param time when it can be started again, if nothing has come of it by then */
    public void start(Instant time) {
        startAfter = time;
        starts++;
    }

    public void waitUntil(Instant time, @Nullable UUID pageFetchId) {
        startAfter = time;
        this.pageFetchId = pageFetchId;
    }

    public void finish(UUID pageFetchId, Instant time) {
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    public void giveUp(CheckProblem problem, @Nullable UUID pageFetchId, Instant time) {
        this.problem = problem.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRunId() {
        return runId;
    }

    public String getAddress() {
        return address;
    }

    public List<String> getSchemeIds() {
        return List.copyOf(schemeIds);
    }

    public int getStarts() {
        return starts;
    }

    public Instant getStartAfter() {
        return startAfter;
    }

    /** The latest attempt to fetch the page. Null if there has been none. */
    public @Nullable UUID getPageFetchId() {
        return pageFetchId;
    }

    /** Why the page could not be read. Null if it was, or if it has not ended. */
    public @Nullable CheckProblem getProblem() {
        return problem == null ? null : CheckProblem.of(problem);
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }
}
