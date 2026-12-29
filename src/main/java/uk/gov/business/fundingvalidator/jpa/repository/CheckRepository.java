package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.RejectedBefore;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;

public interface CheckRepository extends JpaRepository<CheckEntity, UUID> {

    /** Makes any other change to the checks wait until this transaction ends. They can still be read. */
    @Modifying
    @Query(nativeQuery = true, value = "lock table checks in share row exclusive mode")
    void holdOtherChanges();

    /** The check of this address that is waiting or being checked, if there is one. */
    Optional<CheckEntity> findByAddressAndFinishedAtIsNull(String address);

    List<CheckEntity> findByRequestedByOrderByRequestedAtDesc(String person, Limit limit);

    /** Every check for the draft, whatever came of it. */
    List<CheckEntity> findByDraftId(UUID draftId);

    /** The draft's pages that have been read, in the order they were added. */
    List<CheckEntity> findByDraftIdAndStateOrderByFinishedAtAscIdAsc(UUID draftId, String state);

    /** Every check for the draft that has not ended without its page being read, including those still to do. */
    List<CheckEntity> findByDraftIdAndStateNot(UUID draftId, String state);

    /** The address and time of each of the draft's pages, without their copies. */
    @Query("""
            select new uk.gov.business.fundingvalidator.dto.Draft$Page(
                check.id, coalesce(fetch.finalAddress, fetch.requestedAddress), fetch.fetchedAt)
            from CheckEntity check join PageFetchEntity fetch on fetch.id = check.pageFetchId
            where check.draftId = :draftId and check.state = :state
            order by check.finishedAt, check.id""")
    List<Draft.Page> findPagesOfDraft(UUID draftId, String state);

    /** The addresses of the pages of these drafts, in the order they were added. */
    @Query("""
            select new uk.gov.business.fundingvalidator.jpa.repository.DraftPageAddress(
                check.draftId, coalesce(fetch.finalAddress, fetch.requestedAddress))
            from CheckEntity check join PageFetchEntity fetch on fetch.id = check.pageFetchId
            where check.draftId in :draftIds and check.state = :state
            order by check.finishedAt, check.id""")
    List<DraftPageAddress> findPageAddressesOfDrafts(Collection<UUID> draftIds, String state);

    /** Every page of every draft that has been rejected, with the decision, the latest first. */
    @Query("""
            select new uk.gov.business.fundingvalidator.dto.RejectedBefore(
                draft.id, coalesce(fetch.finalAddress, fetch.requestedAddress),
                draft.decidedBy, draft.decidedAt, draft.rejectionReason)
            from CheckEntity check
                join DraftEntity draft on draft.id = check.draftId
                join PageFetchEntity fetch on fetch.id = check.pageFetchId
            where draft.state = :draftState and check.state = :checkState
            order by draft.decidedAt desc, draft.id, check.finishedAt, check.id""")
    List<RejectedBefore> findPagesOfDecidedDrafts(String draftState, String checkState);

    /**
     * The checks whose address, or whose draft's scheme name, has this text somewhere in it, newest first. Capital and
     * small letters are the same.
     *
     * @param search empty for every check
     */
    @Query("""
            select check from CheckEntity check left join DraftEntity draft on draft.id = check.draftId
            where :search = ''
                or locate(lower(:search), lower(check.address)) > 0
                or locate(lower(:search), lower(draft.schemeName)) > 0
            order by check.requestedAt desc, check.id desc""")
    Page<CheckEntity> search(String search, Pageable page);

    /**
     * What the checks are grouped by: the identifier of each draft, and of each check that has no draft. The one that
     * was last asked for a check is first. It is there if the address of any of its checks, or its scheme's name, has
     * this text somewhere in it.
     *
     * <p>Every check of a group that matches is kept, and not only those that match, so that the order is the same as
     * without a search. The count needs only those that match.
     *
     * @param search empty for every one
     */
    @Query(value = """
            select coalesce(check.draftId, check.id)
            from CheckEntity check left join DraftEntity draft on draft.id = check.draftId
            where :search = ''
                or locate(lower(:search), lower(draft.schemeName)) > 0
                or exists (
                    select page.id from CheckEntity page
                    where (page.id = check.id or page.draftId = check.draftId)
                        and locate(lower(:search), lower(page.address)) > 0)
            group by coalesce(check.draftId, check.id)
            order by max(check.requestedAt) desc, coalesce(check.draftId, check.id) desc""", countQuery = """
            select count(distinct coalesce(check.draftId, check.id))
            from CheckEntity check left join DraftEntity draft on draft.id = check.draftId
            where :search = ''
                or locate(lower(:search), lower(draft.schemeName)) > 0
                or locate(lower(:search), lower(check.address)) > 0""")
    Page<UUID> searchGroups(String search, Pageable page);

    /** Every check in these groups, in the order they were asked for. */
    @Query("""
            select check from CheckEntity check
            where coalesce(check.draftId, check.id) in :groups
            order by check.requestedAt, check.id""")
    List<CheckEntity> findByGroups(Collection<UUID> groups);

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
