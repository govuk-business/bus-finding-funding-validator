package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;

public interface PageFetchRepository extends JpaRepository<PageFetchEntity, UUID> {

    /**
     * Removes the copies of pages fetched at or before a time, and of a draft's pages fetched at or before another. The
     * rest of each record is kept, with the page's fingerprint.
     *
     * @param time for the copy of a page that is not part of a draft
     * @param draftTime for the copy of a page that is part of a draft, whether or not the draft has been decided
     * @return how many copies were removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update page_fetches set copy = null, copy_removed_at = now()
            where copy is not null
            and fetched_at <= case
              when exists (
                select 1 from checks
                where checks.page_fetch_id = page_fetches.id
                and checks.draft_id is not null and checks.state = 'ready-for-review')
              then cast(:draftTime as timestamptz)
              else cast(:time as timestamptz)
            end""")
    int removeCopiesFetchedBy(Instant time, Instant draftTime);
}
