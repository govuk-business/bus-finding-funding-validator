package uk.gov.business.fundingvalidator.service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.repository.AiReadingRepository;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;

/**
 * Deletes what a person no longer wants to see: a check whose page could not be read, or a draft with everything it was
 * built from. Nothing is kept, and it cannot be undone.
 *
 * <p>Other changes to the checks wait while one is deleted, so no page can be added to a draft that is going.
 */
@Service
public class DeletionService {

    private static final Logger log = LoggerFactory.getLogger(DeletionService.class);

    private final CheckRepository checks;
    private final DraftRepository drafts;
    private final PageFetchRepository fetches;
    private final AiReadingRepository aiReadings;
    private final TransactionTemplate transaction;

    public DeletionService(
            CheckRepository checks,
            DraftRepository drafts,
            PageFetchRepository fetches,
            AiReadingRepository aiReadings,
            TransactionTemplate transaction) {
        this.checks = checks;
        this.drafts = drafts;
        this.fetches = fetches;
        this.aiReadings = aiReadings;
        this.transaction = transaction;
    }

    /**
     * Deletes a check whose page could not be read. If the page was for a draft, the draft stays as it is.
     *
     * @throws CheckNotFoundException if there is no check with this identifier
     * @throws NotDeletedException if the check has not ended, or its page was read. That page goes with its draft
     */
    public void deleteCheck(UUID id) {
        transaction.executeWithoutResult(_ -> {
            checks.holdOtherChanges();
            CheckEntity check = checks.findById(id).orElseThrow(() -> new CheckNotFoundException(id));
            if (check.getState() != CheckState.COULD_NOT_BE_CHECKED) {
                throw new NotDeletedException("Only a check whose page could not be read can be deleted");
            }
            delete(List.of(check));
        });
        log.info("A check was deleted. Check: {}", id);
    }

    /**
     * Deletes a draft that is waiting for review or was rejected, with its checks, the copies of its pages and what the AI
     * reader replied about them. An approved draft stays, as it is the record of who approved a scheme and from what.
     *
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws NotDeletedException if the draft has been approved, a page is still being checked for it, or it changed at
     *     the same moment
     */
    public void deleteDraft(UUID id) {
        try {
            transaction.executeWithoutResult(_ -> {
                checks.holdOtherChanges();
                DraftEntity draft = drafts.findById(id).orElseThrow(() -> new DraftNotFoundException(id));
                if (draft.getState() != DraftState.WAITING_FOR_REVIEW && draft.getState() != DraftState.REJECTED) {
                    throw new NotDeletedException("A draft that has been approved cannot be deleted");
                }
                List<CheckEntity> pages = checks.findByDraftId(id);
                if (pages.stream().anyMatch(page -> page.getFinishedAt() == null)) {
                    throw new NotDeletedException("A page is still being checked for the draft");
                }
                delete(pages);
                drafts.delete(draft);
                // Sent to the database at once, so that a draft approved at the same moment is found here.
                drafts.flush();
            });
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new NotDeletedException("The draft changed as it was being deleted");
        }
        log.info("A draft was deleted. Draft: {}", id);
    }

    // The checks point to the fetches, and so do the AI reader's replies, so the fetches go last.
    private void delete(List<CheckEntity> ended) {
        List<UUID> fetchIds = ended.stream()
                .map(CheckEntity::getPageFetchId)
                .flatMap(Stream::ofNullable)
                .toList();
        checks.deleteAllInBatch(ended);
        aiReadings.deleteByPageFetchIdIn(fetchIds);
        fetches.deleteAllByIdInBatch(fetchIds);
    }
}
