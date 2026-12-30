package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.jpa.ReadingRunEntity;

public interface ReadingRunRepository extends JpaRepository<ReadingRunEntity, UUID> {

    Optional<ReadingRunEntity> findFirstByOrderByStartedAtDesc();

    /**
     * Ends a run, unless another copy of the validator has just done so.
     *
     * @return how many runs were ended: one or none
     */
    @Modifying
    @Query("update ReadingRunEntity run set run.finishedAt = :time where run.id = :id and run.finishedAt is null")
    int finish(UUID id, Instant time);
}
