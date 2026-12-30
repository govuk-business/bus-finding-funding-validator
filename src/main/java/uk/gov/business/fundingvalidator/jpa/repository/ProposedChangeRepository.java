package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;

public interface ProposedChangeRepository extends JpaRepository<ProposedChangeEntity, UUID> {

    /** The scheme's proposal in this state. Only for waiting for review, as a scheme has at most one of those. */
    Optional<ProposedChangeEntity> findBySchemeIdAndState(String schemeId, String state);

    boolean existsBySchemeIdAndState(String schemeId, String state);

    /** The proposals in this state, the one found first at the top. */
    List<ProposedChangeEntity> findByStateOrderByFoundAtAscIdAsc(String state);

    /**
     * Removes what is held of each proposal that has ended, once either copy of the page it is from has been removed, as
     * it has words of both. Who decided, when and why are kept.
     *
     * @return how many proposals had it removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update proposed_changes change set content = null
            from page_fetches earlier, page_fetches later
            where earlier.id = change.compared_with_id and later.id = change.page_fetch_id
            and change.state <> 'waiting-for-review' and change.content is not null
            and (earlier.copy is null or later.copy is null)""")
    int removeContentOfRemovedCopies();
}
