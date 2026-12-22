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
     * Removes the copies of pages fetched at or before a time, except those of a draft's pages. How long a draft's copies
     * are kept is not agreed yet, so they are kept until it is. The rest of each record is kept, with the page's
     * fingerprint.
     *
     * @return how many copies were removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update page_fetches set copy = null, copy_removed_at = now()
            where copy is not null and fetched_at <= :time
            and not exists (
              select 1 from checks
              where checks.page_fetch_id = page_fetches.id
              and checks.draft_id is not null and checks.state = 'ready-for-review')""")
    int removeCopiesFetchedBy(Instant time);
}
