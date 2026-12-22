package uk.gov.business.fundingvalidator.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.page.FetchStoppedException;
import uk.gov.business.fundingvalidator.page.NoSiteContactException;

/**
 * Does the checks, in the background and one after another. Each run does at most one, and the next run is a moment
 * after it ends. So no site is ever read for two checks at once.
 */
@Service
public class CheckWorker {

    private static final Logger log = LoggerFactory.getLogger(CheckWorker.class);

    private final CheckQueue queue;
    private final PageFetchService pageFetchService;
    private final DraftService draftService;

    public CheckWorker(CheckQueue queue, PageFetchService pageFetchService, DraftService draftService) {
        this.queue = queue;
        this.pageFetchService = pageFetchService;
        this.draftService = draftService;
    }

    @Scheduled(
            initialDelayString = "${funding-validator.checks.first-looked-for-after}",
            fixedDelayString = "${funding-validator.checks.looked-for-every}")
    public void run() {
        try {
            queue.startNext().ifPresent(this::check);
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it. A check left part way through is started again
            // by a later run.
            log.error("A check could not be started, or what came of it could not be recorded", e);
        }
    }

    private void check(CheckEntity check) {
        PageFetchEntity fetch;
        try {
            fetch = pageFetchService.fetch(check.getAddress());
        } catch (NoSiteContactException e) {
            log.error("A page could not be fetched. Check: {}", check.getId(), e);
            queue.fail(check, CheckProblem.FETCHING_NOT_SET_UP, null);
            return;
        } catch (FetchStoppedException e) {
            // Nothing is recorded, so the check is started again once the validator is running.
            log.info("Stopped part way through a check. Check: {}", check.getId());
            return;
        } catch (RuntimeException e) {
            log.error("Unexpected error in a check. Check: {}", check.getId(), e);
            queue.fail(check, CheckProblem.VALIDATOR_FAILED, null);
            return;
        }
        if (fetch.getOutcome() == FetchOutcome.READ) {
            addToDraft(check, fetch);
        } else {
            queue.fail(check, CheckProblem.of(fetch.getOutcome().code()), fetch.getId());
        }
    }

    // The check is ready for review only once its draft is built. If the draft cannot be built, the page is fetched
    // again when the check is tried again, as the copy may be out of date by then.
    private void addToDraft(CheckEntity check, PageFetchEntity fetch) {
        try {
            draftService.addPage(check, fetch);
        } catch (FundingDataNotSetUpException e) {
            log.error("A draft could not be built. Check: {}. {}", check.getId(), e.getMessage());
            queue.fail(check, CheckProblem.FUNDING_DATA_NOT_SET_UP, fetch.getId());
        } catch (FundingDataNotAvailableException e) {
            log.error("A draft could not be built. Check: {}", check.getId(), e);
            queue.fail(check, CheckProblem.FUNDING_DATA_NOT_AVAILABLE, fetch.getId());
        } catch (ObjectOptimisticLockingFailureException e) {
            if (CheckEntity.class.getName().equals(e.getPersistentClassName())) {
                // Another run of the worker has taken the check over, so it records what comes of it.
                log.info("A check was taken over part way through. Check: {}", check.getId());
            } else {
                log.error("A draft could not be built. Check: {}", check.getId(), e);
                queue.fail(check, CheckProblem.VALIDATOR_FAILED, fetch.getId());
            }
        } catch (RuntimeException e) {
            log.error("A draft could not be built. Check: {}", check.getId(), e);
            queue.fail(check, CheckProblem.VALIDATOR_FAILED, fetch.getId());
        }
    }
}
