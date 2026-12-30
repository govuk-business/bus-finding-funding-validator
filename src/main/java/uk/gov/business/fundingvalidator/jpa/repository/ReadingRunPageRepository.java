package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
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

    long countByRunId(UUID runId);

    long countByRunIdAndFinishedAtIsNull(UUID runId);

    long countByRunIdAndProblemIsNotNull(UUID runId);
}
