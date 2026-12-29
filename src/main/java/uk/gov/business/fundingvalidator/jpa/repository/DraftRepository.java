package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;

public interface DraftRepository extends JpaRepository<DraftEntity, UUID> {

    /** The identifiers of the drafts in this state, oldest first. */
    @Query("select d.id from DraftEntity d where d.state = :state order by d.createdAt, d.id")
    List<UUID> findIdsByState(String state);

    /** The drafts in any of these states, oldest first. */
    List<DraftEntity> findByStateInOrderByCreatedAtAscIdAsc(Collection<String> states);

    /** Where each of these drafts has got to and the name of its scheme, without reading the drafts themselves. */
    @Query("""
            select new uk.gov.business.fundingvalidator.jpa.repository.StateOfDraft(
                d.id, d.state, d.schemeName)
            from DraftEntity d where d.id in :draftIds""")
    List<StateOfDraft> findStates(Collection<UUID> draftIds);

    /** Whether a draft has been approved with this scheme ID. */
    boolean existsBySchemeId(String schemeId);
}
