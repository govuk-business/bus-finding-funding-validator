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
     * Removes the copies of pages fetched at or before a time. The rest of each record is kept, with the page's
     * fingerprint.
     *
     * @return how many copies were removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update page_fetches set copy = null, copy_removed_at = now()
            where copy is not null and fetched_at <= :time""")
    int removeCopiesFetchedBy(Instant time);
}
