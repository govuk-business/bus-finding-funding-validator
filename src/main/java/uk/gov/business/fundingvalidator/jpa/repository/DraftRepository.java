package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;

public interface DraftRepository extends JpaRepository<DraftEntity, UUID> {

    /** The identifiers of the drafts in this state, oldest first. */
    @Query("select d.id from DraftEntity d where d.state = :state order by d.createdAt, d.id")
    List<UUID> findIdsByState(String state);

    /** The identifiers of the drafts started at or before a time that still have the text from their pages. */
    @Query("select d.id from DraftEntity d where d.textRemovedAt is null and d.createdAt <= :time order by d.createdAt")
    List<UUID> findIdsWithTextStartedBy(Instant time);
}
