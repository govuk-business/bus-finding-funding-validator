package uk.gov.business.fundingvalidator.service;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.config.PageProperties;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;

/**
 * Removes the copies of pages once they have been kept for long enough. It runs by itself soon after the validator
 * starts, and then several times a day, so that one failure does not keep anything for a day too long.
 */
@Service
public class PageCopyRemover {

    private static final Logger log = LoggerFactory.getLogger(PageCopyRemover.class);

    private final PageFetchRepository repository;
    private final PageProperties properties;

    public PageCopyRemover(PageFetchRepository repository, PageProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Scheduled(
            initialDelayString = "${funding-validator.pages.first-removal-after}",
            fixedDelayString = "${funding-validator.pages.removed-every}")
    public void remove() {
        try {
            var now = ZonedDateTime.now(ZoneOffset.UTC);
            int copies = repository.removeCopiesFetchedBy(
                    now.minus(properties.copiesKeptFor()).toInstant(),
                    now.minus(properties.draftCopiesKeptFor()).toInstant());
            log.info(
                    "Removed copies of pages kept for {}, or {} for a draft's pages. Copies removed: {}",
                    properties.copiesKeptFor(),
                    properties.draftCopiesKeptFor(),
                    copies);
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it. The next run tries again.
            log.error("Old copies of pages could not be removed", e);
        }
    }
}
