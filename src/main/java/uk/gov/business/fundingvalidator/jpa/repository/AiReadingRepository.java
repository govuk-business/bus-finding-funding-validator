package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.AiReadingEntity;

public interface AiReadingRepository extends JpaRepository<AiReadingEntity, UUID> {

    boolean existsByPageFetchIdAndReader(UUID pageFetchId, String reader);

    List<AiReadingEntity> findByPageFetchIdInAndReader(Collection<UUID> pageFetchIds, String reader);

    /** Deletes what the AI reader replied about these copies, without reading it first. */
    @Modifying
    @Query("delete from AiReadingEntity reading where reading.pageFetchId in :pageFetchIds")
    void deleteByPageFetchIdIn(Collection<UUID> pageFetchIds);

    /**
     * Removes the replies that were read from copies that have since been removed, as a reply has sentences of the page
     * in it. The rest of each record is kept.
     *
     * @return how many replies were removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update ai_readings set reply = null, reply_removed_at = now()
            where reply is not null
            and exists (
              select 1 from page_fetches
              where page_fetches.id = ai_readings.page_fetch_id and page_fetches.copy is null)""")
    int removeRepliesOfRemovedCopies();
}
