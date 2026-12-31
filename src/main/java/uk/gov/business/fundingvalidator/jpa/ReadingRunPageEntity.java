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
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.PageResult;
import uk.gov.business.fundingvalidator.reading.PageComparison;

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
    private @Nullable String result;
    private @Nullable UUID comparedWithId;
    private @Nullable List<String> changedItems;
    private @Nullable List<String> linesRemoved;
    private @Nullable List<String> linesAdded;
    private @Nullable Instant proposedAt;
    private @Nullable Instant firstGoneAt;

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

    /** Ends the first reading of a page, with nothing to compare it with. */
    public void finish(UUID pageFetchId, Instant time) {
        result = PageResult.FIRST_READING.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    /** @param comparedWithId the fetch from the time before */
    public void finish(UUID pageFetchId, UUID comparedWithId, PageComparison comparison, Instant time) {
        finish(pageFetchId, time);
        this.comparedWithId = comparedWithId;
        if (comparison.hasChanged()) {
            result = PageResult.CHANGED.code();
            changedItems = comparison.items().stream().map(DataItem::apiName).toList();
            PageComparison kept = comparison.shortened();
            linesRemoved = kept.removed();
            linesAdded = kept.added();
        } else {
            result = PageResult.NO_CHANGE.code();
        }
    }

    public void giveUp(CheckProblem problem, @Nullable UUID pageFetchId, Instant time) {
        result = PageResult.COULD_NOT_BE_READ.code();
        this.problem = problem.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    /**
     * The page has gone, and is to be read again before that is believed.
     *
     * @param nextTry when it can be read again
     */
    public void goneForNow(UUID pageFetchId, Instant time, Instant nextTry) {
        firstGoneAt = time;
        waitUntil(nextTry, pageFetchId);
    }

    /** Ends the reading of a page that has gone. */
    public void gone(UUID pageFetchId, Instant time) {
        result = PageResult.GONE.code();
        this.pageFetchId = pageFetchId;
        finishedAt = time;
    }

    /** What the change, or the page having gone, means for the page's schemes has been worked out. */
    public void proposed(Instant time) {
        proposedAt = time;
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

    /** Null if it has not ended, or ended before pages were compared. */
    public @Nullable PageResult getResult() {
        return result == null ? null : PageResult.of(result);
    }

    /** The fetch it was compared with. Null if there was none. */
    public @Nullable UUID getComparedWithId() {
        return comparedWithId;
    }

    /** The data items for which code reads something different. Null unless the page has changed. */
    public @Nullable List<String> getChangedItems() {
        return changedItems;
    }

    /** The lines that were there the time before. Null unless the page has changed, or once that copy is removed. */
    public @Nullable List<String> getLinesRemoved() {
        return linesRemoved;
    }

    /** The lines that were not there the time before. Null unless the page has changed, or once its copy is removed. */
    public @Nullable List<String> getLinesAdded() {
        return linesAdded;
    }

    /** When the page was first found to have gone in this run. Null if it has not been. */
    public @Nullable Instant getFirstGoneAt() {
        return firstGoneAt;
    }

    /** When what the change means for the page's schemes was worked out. Null if it is still to do, or nothing changed. */
    public @Nullable Instant getProposedAt() {
        return proposedAt;
    }
}
