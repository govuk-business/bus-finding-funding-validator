package uk.gov.business.fundingvalidator.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Fetches pages in the background, one after another. Each run does at most one, and the next run is a moment after it
 * ends. So no site is ever read for two things at once.
 *
 * <p>A check that a person asked for always comes before a page of a published scheme, so it waits for one page at most.
 */
@Service
public class BackgroundWorker {

    private final CheckWorker checks;
    private final PublishedPageReader publishedPages;

    public BackgroundWorker(CheckWorker checks, PublishedPageReader publishedPages) {
        this.checks = checks;
        this.publishedPages = publishedPages;
    }

    @Scheduled(
            initialDelayString = "${funding-validator.checks.first-looked-for-after}",
            fixedDelayString = "${funding-validator.checks.looked-for-every}")
    public void run() {
        if (!checks.run()) {
            publishedPages.run();
        }
    }
}
