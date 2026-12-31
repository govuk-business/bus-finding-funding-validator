package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.PageResult;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunPageEntity;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunRepository;
import uk.gov.business.fundingvalidator.reading.PageComparison;

/**
 * Starts and ends the runs through the pages of the published schemes, hands out the pages of a run one at a time, and
 * records what came of each. Each change is a short transaction of its own, so none is open while a page is fetched.
 * How often a page is tried is the same as for a check: see {@link CheckQueue}.
 */
@Service
@Transactional
public class PublishedPageQueue {

    private static final Logger log = LoggerFactory.getLogger(PublishedPageQueue.class);

    // A page can be missing for an hour while a site is changed.
    private static final Duration UNTIL_GONE_IS_BELIEVED = Duration.ofDays(1);

    private final ReadingRunRepository runs;
    private final ReadingRunPageRepository pages;
    private final ProposedChangeRepository changes;

    public PublishedPageQueue(
            ReadingRunRepository runs, ReadingRunPageRepository pages, ProposedChangeRepository changes) {
        this.runs = runs;
        this.pages = pages;
        this.changes = changes;
    }

    /** Whether it is time to start a run. Never while one is under way. */
    @Transactional(readOnly = true)
    public boolean isRunDue(Period every) {
        return runs.findFirstByOrderByStartedAtDesc()
                .map(run -> run.getFinishedAt() != null
                        && !run.getStartedAt()
                                .atOffset(ZoneOffset.UTC)
                                .plus(every)
                                .toInstant()
                                .isAfter(Instant.now()))
                .orElse(true);
    }

    /** @param schemesByAddress the address of each page to read, with the IDs of the schemes whose page it is */
    public void startRun(Map<String, List<String>> schemesByAddress) {
        var now = Instant.now();
        ReadingRunEntity run = runs.saveAndFlush(new ReadingRunEntity(now));
        pages.saveAll(schemesByAddress.entrySet().stream()
                .map(page -> new ReadingRunPageEntity(run.getId(), page.getKey(), page.getValue(), now))
                .toList());
        log.info(
                "Started to read the pages of published schemes. Run: {}, pages: {}",
                run.getId(),
                schemesByAddress.size());
    }

    /** Starts the next page, if there is one to read now. If none is left in the run, the run is ended. */
    public Optional<ReadingRunPageEntity> startNext() {
        var now = Instant.now();
        Optional<ReadingRunPageEntity> next = pages.findNext(now);
        if (next.isEmpty()) {
            finishRun(now);
        }
        next.ifPresent(page -> {
            if (page.getStarts() >= CheckQueue.MOST_STARTS) {
                giveUp(page, CheckProblem.INTERRUPTED, page.getPageFetchId());
            } else {
                page.start(now.plus(CheckQueue.HELD_FOR));
            }
        });
        return next.filter(page -> page.getFinishedAt() == null);
    }

    private void finishRun(Instant now) {
        runs.findFirstByOrderByStartedAtDesc()
                .filter(run -> run.getFinishedAt() == null && pages.countByRunIdAndFinishedAtIsNull(run.getId()) == 0)
                .filter(run -> runs.finish(run.getId(), now) == 1)
                .ifPresent(run -> {
                    log.info(
                            "Finished reading the pages of published schemes. Run: {}, first reading: {}, no change: {},"
                                    + " changed: {}, could not be read: {}, gone: {}",
                            run.getId(),
                            count(run, PageResult.FIRST_READING),
                            count(run, PageResult.NO_CHANGE),
                            count(run, PageResult.CHANGED),
                            count(run, PageResult.COULD_NOT_BE_READ),
                            count(run, PageResult.GONE));
                });
    }

    private long count(ReadingRunEntity run, PageResult result) {
        return pages.countByRunIdAndResult(run.getId(), result.code());
    }

    /** The fetch from the last time this page was read. None if it has not been, or if its copy has been removed. */
    @Transactional(readOnly = true)
    public Optional<PageFetchEntity> lastReading(ReadingRunPageEntity page) {
        return pages.findLastReading(page.getAddress()).filter(fetch -> fetch.getCopy() != null);
    }

    /**
     * Whether an earlier change to this page is still waiting: for a person to decide what it means for the scheme, or
     * for the validator to propose it.
     */
    @Transactional(readOnly = true)
    public boolean isChangeWaiting(ReadingRunPageEntity page, String schemeId) {
        // In this order, so that one that is proposed between the two is not missed.
        return pages.existsByAddressAndResultAndProposedAtIsNull(page.getAddress(), PageResult.CHANGED.code())
                || changes.isPageChangeWaiting(schemeId);
    }

    /** Whether the page had gone the last time anything could be told about it. */
    public boolean hadGone(ReadingRunPageEntity page) {
        return pages.isGone(page.getAddress());
    }

    /** Records that the page was read for the first time. */
    public void finish(ReadingRunPageEntity page, UUID pageFetchId) {
        page.finish(pageFetchId, Instant.now());
        pages.saveAndFlush(page);
    }

    /** Records that the page was read, and what came of comparing it with the time before. */
    public void finish(ReadingRunPageEntity page, UUID pageFetchId, UUID comparedWithId, PageComparison comparison) {
        page.finish(pageFetchId, comparedWithId, comparison, Instant.now());
        pages.saveAndFlush(page);
    }

    /**
     * Records that the page has gone. It is read again a day later before that is its result, unless it had gone the last
     * time as well.
     */
    public void gone(ReadingRunPageEntity page, UUID pageFetchId) {
        var now = Instant.now();
        if (page.getFirstGoneAt() == null && !hadGone(page)) {
            page.goneForNow(pageFetchId, now, now.plus(UNTIL_GONE_IS_BELIEVED));
        } else {
            page.gone(pageFetchId, now);
            log.info("The page of a published scheme has gone. Schemes: {}", page.getSchemeIds());
        }
        pages.saveAndFlush(page);
    }

    /** Records that the page could not be read. It is tried again later if that might help. */
    public void fail(ReadingRunPageEntity page, CheckProblem problem, @Nullable UUID pageFetchId) {
        if (problem.canPass() && page.getStarts() <= CheckQueue.WAITS.size()) {
            Duration wait = CheckQueue.WAITS.get(page.getStarts() - 1);
            page.waitUntil(Instant.now().plus(wait), pageFetchId);
            pages.saveAndFlush(page);
        } else {
            giveUp(page, problem, pageFetchId);
        }
    }

    private void giveUp(ReadingRunPageEntity page, CheckProblem problem, @Nullable UUID pageFetchId) {
        page.giveUp(problem, pageFetchId, Instant.now());
        pages.saveAndFlush(page);
        log.info(
                "Could not read the page of a published scheme. Schemes: {}, problem: {}",
                page.getSchemeIds(),
                problem.code());
    }
}
