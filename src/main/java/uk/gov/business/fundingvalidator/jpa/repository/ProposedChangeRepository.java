package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;

public interface ProposedChangeRepository extends JpaRepository<ProposedChangeEntity, UUID> {

    /** The scheme's proposal in this state. Only for waiting for review, as a scheme has at most one of those. */
    Optional<ProposedChangeEntity> findBySchemeIdAndState(String schemeId, String state);

    /**
     * Whether an error is that the scheme already has an open proposal. During a deploy, two copies of the validator can
     * each add one at the same moment. The one that is refused can look again, and finds the other's.
     */
    static boolean isAlreadyOpen(DataIntegrityViolationException error) {
        return NestedExceptionUtils.getMostSpecificCause(error).getMessage() instanceof String message
                && message.contains("proposed_changes_one_open_for_scheme");
    }

    /** Whether a change to the scheme's page is waiting for a person to decide about. */
    @Query("""
            select count(change) > 0 from ProposedChangeEntity change
            where change.schemeId = :schemeId and change.state = 'waiting-for-review'
            and change.comparedWithId is not null""")
    boolean isPageChangeWaiting(String schemeId);

    /** Whether a person has decided about the scheme when this closing date had passed. */
    @Query("""
            select count(change) > 0 from ProposedChangeEntity change
            where change.schemeId = :schemeId and change.state in ('approved', 'rejected')
            and change.closingDatePassed = :closingDate""")
    boolean isDecidedForClosingDate(String schemeId, LocalDate closingDate);

    /** Whether a person has decided about the scheme when this page had gone, and the page has not been read since. */
    @Query(nativeQuery = true, value = """
            select exists (
              select 1 from proposed_changes change
              join page_fetches gone on gone.id = change.page_gone_id
              where change.scheme_id = :schemeId and change.address = :address
              and change.state in ('approved', 'rejected')
              and not exists (
                select 1 from reading_run_pages page
                where page.address = change.address and page.finished_at > gone.fetched_at
                and page.problem is null and page.result is distinct from 'gone'))""")
    boolean isDecidedForPageGone(String schemeId, String address);

    /** The proposals in this state, the one found first at the top. */
    List<ProposedChangeEntity> findByStateOrderByFoundAtAscIdAsc(String state);

    /**
     * Removes what is held of each proposal that has ended, once either copy of the page it is from has been removed, as
     * it has words of both. Who decided, when and why are kept. One that was never about a change to the page has no words
     * of it.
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
