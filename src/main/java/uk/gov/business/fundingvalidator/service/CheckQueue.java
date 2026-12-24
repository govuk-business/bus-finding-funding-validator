package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;

/**
 * Hands out the checks to work on, one at a time, and records what came of each. Each change is a short transaction of
 * its own, so none is open while a page is fetched.
 */
@Service
@Transactional
public class CheckQueue {

    private static final Logger log = LoggerFactory.getLogger(CheckQueue.class);

    // How long to wait before each further try. So a page is tried three times in all.
    private static final List<Duration> WAITS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5));

    // How long after a check is started it is taken to have been left part way through. A page takes two minutes at
    // most. Reading the funding data API takes a minute at most, and building the draft seconds. The made-up AI reader
    // takes no time. A reader that asks a model must have a time limit that fits within what is left.
    // Until then, a second copy of the validator does not start it as well, as when a new version takes over.
    private static final Duration HELD_FOR = Duration.ofMinutes(4);

    // A check that was left part way through is started again, but not for ever: it could be what stops the validator.
    private static final int MOST_STARTS = 5;

    private final CheckRepository repository;

    public CheckQueue(CheckRepository repository) {
        this.repository = repository;
    }

    /** Starts the next check, if there is one to do now. */
    public Optional<CheckEntity> startNext() {
        var now = Instant.now();
        Optional<CheckEntity> next = repository.findNext(now);
        next.ifPresent(check -> {
            if (check.getStarts() >= MOST_STARTS) {
                giveUp(check, CheckProblem.INTERRUPTED, check.getPageFetchId());
            } else {
                check.start(now.plus(HELD_FOR));
            }
        });
        return next.filter(check -> check.getFinishedAt() == null);
    }

    /** Records that the page was read, and added to its draft. Part of the transaction that builds the draft. */
    public void finish(CheckEntity check, UUID pageFetchId, UUID draftId) {
        check.finish(pageFetchId, draftId, Instant.now());
        // Sent to the database at once, so that the draft is built from it. The draft service logs it once recorded.
        repository.saveAndFlush(check);
    }

    /** Records that the page could not be read. It is tried again later if that might help. */
    public void fail(CheckEntity check, CheckProblem problem, @Nullable UUID pageFetchId) {
        if (problem.canPass() && check.getStarts() <= WAITS.size()) {
            Duration wait = WAITS.get(check.getStarts() - 1);
            check.waitUntil(Instant.now().plus(wait), pageFetchId);
            repository.saveAndFlush(check);
            log.info("A page will be tried again. Check: {}, problem: {}, in: {}", check.getId(), problem.code(), wait);
        } else {
            giveUp(check, problem, pageFetchId);
        }
    }

    private void giveUp(CheckEntity check, CheckProblem problem, @Nullable UUID pageFetchId) {
        check.giveUp(problem, pageFetchId, Instant.now());
        repository.saveAndFlush(check);
        log.info("Could not check a page. Check: {}, problem: {}", check.getId(), problem.code());
    }
}
