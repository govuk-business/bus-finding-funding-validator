package uk.gov.business.fundingvalidator.service;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.config.DraftProperties;

/**
 * Removes the text from drafts' pages once it has been kept for long enough. It runs when old copies of pages are
 * removed.
 */
@Service
public class DraftTextRemover {

    private static final Logger log = LoggerFactory.getLogger(DraftTextRemover.class);

    private final DraftService draftService;
    private final DraftProperties properties;

    public DraftTextRemover(DraftService draftService, DraftProperties properties) {
        this.draftService = draftService;
        this.properties = properties;
    }

    @Scheduled(
            initialDelayString = "${funding-validator.pages.first-removal-after}",
            fixedDelayString = "${funding-validator.pages.removed-every}")
    public void remove() {
        try {
            var time = ZonedDateTime.now(ZoneOffset.UTC).minus(properties.textKeptFor());
            int drafts = draftService.removeTextFromDraftsStartedBy(time.toInstant());
            log.info("Removed the text from drafts kept for {}. Drafts: {}", properties.textKeptFor(), drafts);
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it. The next run tries again.
            log.error("The text could not be removed from old drafts", e);
        }
    }
}
