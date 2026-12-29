package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.jpa.AiCallEntity;

public interface AiCallRepository extends JpaRepository<AiCallEntity, UUID> {

    /** What calls have cost since then, in millionths of a US dollar. */
    @Query("select coalesce(sum(call.costMicrodollars), 0) from AiCallEntity call where call.calledAt >= :since")
    long costSince(Instant since);
}
