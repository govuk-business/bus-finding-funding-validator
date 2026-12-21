package uk.gov.business.fundingvalidator.service;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.PageReading;

/**
 * Fetches a page and records what came of it.
 *
 * <p>It is not in a transaction, unlike the other services. A page can take minutes, and a transaction would hold a
 * database connection for all of that time. The one save has a transaction of its own.
 */
@Service
public class PageFetchService {

    private static final Logger log = LoggerFactory.getLogger(PageFetchService.class);

    private final PageReader pageReader;
    private final PageFetchRepository repository;

    public PageFetchService(PageReader pageReader, PageFetchRepository repository) {
        this.pageReader = pageReader;
        this.repository = repository;
    }

    /** Fetches a page, which can take minutes. A page that cannot be read is recorded too, with the reason. */
    public PageFetchEntity fetch(String address) {
        PageReading reading = pageReader.read(address);
        PageFetchEntity fetch = repository.save(new PageFetchEntity(address, reading, Instant.now()));
        // The address is not logged, as anything could have been put in it. The record has it.
        log.info(
                "Fetched a page. Record: {}, outcome: {}, status: {}",
                fetch.getId(),
                reading.outcome().code(),
                reading.statusCode());
        return fetch;
    }
}
