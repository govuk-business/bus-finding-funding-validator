package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;

public interface CheckRepository extends JpaRepository<CheckEntity, UUID> {

    /** Makes any other change to the checks wait until this transaction ends. They can still be read. */
    @Modifying
    @Query(nativeQuery = true, value = "lock table checks in share row exclusive mode")
    void holdOtherChanges();

    /** The check of this address that is waiting or being checked, if there is one. */
    Optional<CheckEntity> findByAddressAndFinishedAtIsNull(String address);

    List<CheckEntity> findByRequestedByOrderByRequestedAtDesc(String person, Limit limit);

    List<CheckEntity> findByOrderByRequestedAtDescIdDesc(Limit limit);

    /**
     * The check to work on next: a new one, one that is due to be tried again, or one that was started so long ago that
     * it must have been left part way through.
     */
    @Query(nativeQuery = true, value = """
            select * from checks
            where finished_at is null and start_after <= :now
            order by start_after, requested_at
            limit 1""")
    Optional<CheckEntity> findNext(Instant now);
}
