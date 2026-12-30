package uk.gov.business.fundingvalidator.service;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.config.PageProperties;
import uk.gov.business.fundingvalidator.jpa.repository.AiReadingRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;

/**
 * Removes the copies of pages once they have been kept for long enough, and with each copy what the AI reader replied
 * about it, the lines that had changed, and what is held of a proposed change that has ended, as they all have words of
 * the page in them. It runs by itself soon after the validator starts, and then several times a day, so that one failure does not keep anything for a day too long.
 */
@Service
public class PageCopyRemover {

    private static final Logger log = LoggerFactory.getLogger(PageCopyRemover.class);

    private final PageFetchRepository repository;
    private final AiReadingRepository aiReadings;
    private final ReadingRunPageRepository runPages;
    private final ProposedChangeRepository proposedChanges;
    private final PageProperties properties;

    public PageCopyRemover(
            PageFetchRepository repository,
            AiReadingRepository aiReadings,
            ReadingRunPageRepository runPages,
            ProposedChangeRepository proposedChanges,
            PageProperties properties) {
        this.repository = repository;
        this.aiReadings = aiReadings;
        this.runPages = runPages;
        this.proposedChanges = proposedChanges;
        this.properties = properties;
    }

    @Scheduled(
            initialDelayString = "${funding-validator.pages.first-removal-after}",
            fixedDelayString = "${funding-validator.pages.removed-every}")
    public void remove() {
        try {
            var time = ZonedDateTime.now(ZoneOffset.UTC).minus(properties.copiesKeptFor());
            int copies = repository.removeCopiesFetchedBy(time.toInstant());
            // After the copies, so that a reply is never kept for longer than its copy. One left by a failure here is
            // removed by the next run.
            int replies = aiReadings.removeRepliesOfRemovedCopies();
            int changes = runPages.removeLinesOfRemovedCopies();
            int proposals = proposedChanges.removeContentOfRemovedCopies();
            log.info(
                    "Removed copies of pages kept for {}. Copies removed: {}, replies of the AI reader removed: {}, "
                            + "pages with lines removed: {}, proposed changes with details removed: {}",
                    properties.copiesKeptFor(),
                    copies,
                    replies,
                    changes,
                    proposals);
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it. The next run tries again.
            log.error("Old copies of pages could not be removed", e);
        }
    }
}
