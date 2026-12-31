package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunPageEntity;

public interface ReadingRunPageRepository extends JpaRepository<ReadingRunPageEntity, UUID> {

    /**
     * The page to read next: a new one, one that is due to be tried again, or one that was started so long ago that it
     * must have been left part way through. One that another copy of the validator is starting at this moment is left out.
     */
    @Query(nativeQuery = true, value = """
            select * from reading_run_pages
            where finished_at is null and start_after <= :now
            order by start_after, address
            limit 1
            for update skip locked""")
    Optional<ReadingRunPageEntity> findNext(Instant now);

    List<ReadingRunPageEntity> findByRunIdOrderByAddress(UUID runId);

    /** The last fetch of this address, in any run, that read the page. One that found it had gone did not. */
    @Query("""
            select fetch from ReadingRunPageEntity page join PageFetchEntity fetch on fetch.id = page.pageFetchId
            where page.address = :address and page.finishedAt is not null and page.problem is null
            and (page.result is null or page.result <> 'gone')
            order by page.finishedAt desc
            limit 1""")
    Optional<PageFetchEntity> findLastReading(String address);

    /**
     * Whether the page had gone the last time anything could be told about it, in any run. A time when the page could not
     * be read tells nothing.
     */
    @Query(nativeQuery = true, value = """
            select coalesce((
              select result = 'gone' from reading_run_pages
              where address = :address and finished_at is not null and problem is null
              order by finished_at desc
              limit 1), false)""")
    boolean isGone(String address);

    long countByRunIdAndResult(UUID runId, String result);

    /**
     * Removes the lines that differ once the copy they are from has been removed, as they are words of the page. The rest
     * of each record is kept.
     *
     * @return how many pages of runs had lines removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update reading_run_pages page set
              lines_removed = case when earlier.copy is null then null else page.lines_removed end,
              lines_added = case when later.copy is null then null else page.lines_added end
            from page_fetches earlier, page_fetches later
            where earlier.id = page.compared_with_id and later.id = page.page_fetch_id
            and ((earlier.copy is null and page.lines_removed is not null)
              or (later.copy is null and page.lines_added is not null))""")
    int removeLinesOfRemovedCopies();

    /** The pages with one of these results for which what it means for their schemes has not been worked out, oldest first. */
    List<ReadingRunPageEntity> findByResultInAndProposedAtIsNullOrderByFinishedAtAscIdAsc(List<String> results);

    boolean existsByAddressAndResultAndProposedAtIsNull(String address, String result);

    long countByRunIdAndFinishedAtIsNull(UUID runId);
}
