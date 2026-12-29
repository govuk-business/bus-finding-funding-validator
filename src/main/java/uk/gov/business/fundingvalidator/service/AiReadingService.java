package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.aireading.AiAnswer;
import uk.gov.business.fundingvalidator.aireading.AiNotReadException;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.AiReply;
import uk.gov.business.fundingvalidator.aireading.AiReplyCheck;
import uk.gov.business.fundingvalidator.aireading.AiRequest;
import uk.gov.business.fundingvalidator.config.AiReaderProperties;
import uk.gov.business.fundingvalidator.constants.AiOutcome;
import uk.gov.business.fundingvalidator.draft.DraftBuilder;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.jpa.AiCallEntity;
import uk.gov.business.fundingvalidator.jpa.AiReadingEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.AiCallRepository;
import uk.gov.business.fundingvalidator.jpa.repository.AiReadingRepository;
import uk.gov.business.fundingvalidator.reading.PageText;

/**
 * Asks the AI reader to read the copy of a page, once for each copy, and keeps what came of it. A draft is built from
 * what is kept, so building it again asks the reader nothing.
 *
 * <p>It is not in a transaction, as the reader can take as long as a call to a model. The one save has a transaction of
 * its own. Nothing here stops a check: if the reader fails, the draft is built from what code read alone.
 */
@Service
public class AiReadingService {

    private static final Logger log = LoggerFactory.getLogger(AiReadingService.class);

    private final AiReader reader;
    private final AiReaderProperties properties;
    private final AiReadingRepository repository;
    private final AiCallRepository calls;
    private final JsonMapper jsonMapper;

    public AiReadingService(
            AiReader reader,
            AiReaderProperties properties,
            AiReadingRepository repository,
            AiCallRepository calls,
            JsonMapper jsonMapper) {
        this.reader = reader;
        this.properties = properties;
        this.repository = repository;
        this.calls = calls;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Asks the AI reader to read a page that was fetched, unless it has been asked before, and saves what came of it.
     * While the reader is switched off, nothing is done here at all. A page with no words is not sent.
     *
     * @param data for the list of sectors the reader chooses from
     */
    public void read(PageFetchEntity fetch, FundingData data) {
        if (!reader.switchedOn()) {
            return;
        }
        try {
            String copy = fetch.getCopy();
            if (copy == null || repository.existsByPageFetchIdAndReader(fetch.getId(), reader.name())) {
                return;
            }
            var request = new AiRequest(PageText.of(copy), data.sectors());
            if (request.text().isBlank()) {
                return;
            }
            Instant readAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
            long started = System.nanoTime();
            AiAnswer answer;
            try {
                answer = ask(request);
            } catch (AiNotReadException e) {
                log.warn(
                        "The AI reader did not read a page. Page fetch: {}, outcome: {}. {}",
                        fetch.getId(),
                        e.why().code(),
                        e.getMessage());
                recordCost(readAt, e.costMicrodollars());
                repository.save(
                        AiReadingEntity.notRead(fetch.getId(), reader.name(), e.why(), readAt, tookMs(started)));
                return;
            } catch (RuntimeException e) {
                log.error(
                        "The AI reader could not read a page. Page fetch: {}, error: {}",
                        fetch.getId(),
                        withoutItsMessage(e));
                repository.save(AiReadingEntity.notRead(
                        fetch.getId(), reader.name(), AiOutcome.FAILED, readAt, tookMs(started)));
                return;
            }
            recordCost(readAt, answer.costMicrodollars());
            long tookMs = tookMs(started);
            AiReadingEntity reading = repository.save(AiReadingEntity.read(
                    fetch.getId(),
                    reader.name(),
                    answer,
                    jsonMapper.writeValueAsString(answer.reply()),
                    readAt,
                    tookMs));
            // Nothing of the page or the reply is logged. The record has them.
            log.info(
                    "The AI reader read a page. Record: {}, page fetch: {}, model: {}, instructions: {}, took: {} ms, "
                            + "request size: {}, reply size: {}, cost: {} millionths of a dollar",
                    reading.getId(),
                    fetch.getId(),
                    reading.getModel(),
                    reading.getInstructionsVersion(),
                    tookMs,
                    reading.getRequestSize(),
                    reading.getReplySize(),
                    answer.costMicrodollars());
        } catch (RuntimeException e) {
            // Not thrown again, so that the check goes on without it.
            log.error(
                    "What the AI reader made of a page could not be kept. Page fetch: {}, error: {}",
                    fetch.getId(),
                    withoutItsMessage(e));
        }
    }

    // An error's message can have words of the page or the reply in it: the database, for one, repeats what it would
    // not
    // save. So only the kind of error and where it came from are logged.
    private static String withoutItsMessage(RuntimeException e) {
        StackTraceElement[] trace = e.getStackTrace();
        return e.getClass().getName() + " at " + (trace.length == 0 ? "an unknown place" : trace[0]);
    }

    // The page is not sent if it is too long, or if the month's limit has been reached. Checks are done one at a time,
    // so the most that can be spent over the limit is the cost of one call.
    private AiAnswer ask(AiRequest request) {
        int length = request.text().length();
        if (length > properties.longestPage()) {
            throw new AiNotReadException(
                    AiOutcome.PAGE_TOO_LONG,
                    "It has %d characters, and the most is %d".formatted(length, properties.longestPage()),
                    0);
        }
        // By the month in UTC, as suppliers count it.
        Instant monthStarted = OffsetDateTime.now(ZoneOffset.UTC)
                .with(TemporalAdjusters.firstDayOfMonth())
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();
        if (calls.costSince(monthStarted) >= properties.monthlyLimitMicrodollars()) {
            throw new AiNotReadException(AiOutcome.MONTHLY_LIMIT_REACHED, "No more calls are made until next month", 0);
        }
        return reader.read(request);
    }

    // Kept apart from the reading, which is deleted with its draft. What was spent has still been spent.
    private void recordCost(Instant calledAt, long costMicrodollars) {
        if (costMicrodollars > 0) {
            calls.save(new AiCallEntity(calledAt, reader.name(), costMicrodollars));
        }
    }

    /**
     * What the AI reader made of each of these pages, under the identifier of its fetch. Only the pages it was asked to
     * read are here. Each reply is checked again against the copy of its page and the list of sectors as it is now.
     *
     * <p>While the reader is switched off there are none, so that switching it off takes what it suggested out of each
     * draft the next time the draft is built. What was saved is kept, and is used again if the reader is switched back
     * on. The same goes for changing to another reader or model: only what the one that is set has read is here.
     */
    public Map<UUID, DraftBuilder.AiRead> savedFor(Collection<PageFetchEntity> fetches, FundingData data) {
        if (!reader.switchedOn()) {
            return Map.of();
        }
        Map<UUID, PageFetchEntity> byId = new HashMap<>();
        fetches.forEach(fetch -> byId.put(fetch.getId(), fetch));
        var saved = new HashMap<UUID, DraftBuilder.AiRead>();
        for (AiReadingEntity reading : repository.findByPageFetchIdInAndReader(byId.keySet(), reader.name())) {
            PageFetchEntity fetch = byId.get(reading.getPageFetchId());
            if (fetch != null) {
                saved.put(fetch.getId(), saved(reading, fetch, data));
            }
        }
        return saved;
    }

    private DraftBuilder.AiRead saved(AiReadingEntity reading, PageFetchEntity fetch, FundingData data) {
        String copy = fetch.getCopy();
        String reply = reading.getReply();
        if (reading.getOutcome() == AiOutcome.READ && copy != null && reply != null) {
            try {
                String address =
                        fetch.getFinalAddress() == null ? fetch.getRequestedAddress() : fetch.getFinalAddress();
                return new DraftBuilder.AiRead(
                        AiOutcome.READ,
                        fetch.getFetchedAt(),
                        reading.getReadAt(),
                        reading.getModel(),
                        AiReplyCheck.check(
                                jsonMapper.readValue(reply, AiReply.class),
                                PageText.of(copy),
                                address,
                                fetch.getFetchedAt(),
                                data.sectors()));
            } catch (JacksonException e) {
                // A reply kept in a format from before a change to it. There is nothing of it to use. Why it could
                // not be read is not logged, as that could repeat words of the reply.
                log.error("A reply the AI reader gave could not be read back. Record: {}", reading.getId());
            }
        }
        AiOutcome why = reading.getOutcome() == AiOutcome.READ ? AiOutcome.FAILED : reading.getOutcome();
        return new DraftBuilder.AiRead(why, fetch.getFetchedAt(), reading.getReadAt(), null, null);
    }

    private static long tookMs(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }
}
