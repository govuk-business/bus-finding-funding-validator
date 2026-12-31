package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent;
import uk.gov.business.fundingvalidator.config.PublishedPagesProperties;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;

/**
 * Looks once a day for published schemes that are not closed and whose closing date has passed, and puts a proposal to
 * close each on the review list. It reads no page, and never closes a scheme: a person decides.
 *
 * <p>It also takes back each reason to close a scheme that no longer applies: the scheme has been closed or given a later
 * date, or its page has come back.
 *
 * <p>Like reading the pages, it does nothing unless a setting says how often to read them. A closing date that a person has
 * decided about is not proposed again.
 */
@Service
public class ClosingDateChecker {

    private static final Logger log = LoggerFactory.getLogger(ClosingDateChecker.class);

    // How long to wait after a failure. Work is looked for every few seconds.
    private static final Duration UNTIL_TRIED_AGAIN = Duration.ofMinutes(10);

    private final ProposedChangeRepository changes;
    private final ReadingRunPageRepository pages;
    private final FundingDataSource fundingData;
    private final JsonMapper jsonMapper;
    private final boolean switchedOn;

    // Only the one thread that does the work uses these. After a restart the day is looked at again, which changes
    // nothing.
    private Instant notTriedBefore = Instant.MIN;
    private @Nullable LocalDate lastLooked;

    public ClosingDateChecker(
            ProposedChangeRepository changes,
            ReadingRunPageRepository pages,
            FundingDataSource fundingData,
            JsonMapper jsonMapper,
            PublishedPagesProperties properties) {
        this.changes = changes;
        this.pages = pages;
        this.fundingData = fundingData;
        this.jsonMapper = jsonMapper;
        this.switchedOn = properties.readEvery() != null;
    }

    /** Looks at every published scheme, if that has not been done today. */
    public void run() {
        var now = Instant.now();
        LocalDate today = PublishedPageReader.day(now);
        if (!switchedOn || today.equals(lastLooked) || now.isBefore(notTriedBefore)) {
            return;
        }
        notTriedBefore = now.plus(UNTIL_TRIED_AGAIN);
        List<PublishedScheme> published;
        Map<String, ProposedChangeEntity> open;
        try {
            published = fundingData.published();
            open = changes.findByStateOrderByFoundAtAscIdAsc(ProposedChangeState.WAITING_FOR_REVIEW.code()).stream()
                    .collect(Collectors.toMap(ProposedChangeEntity::getSchemeId, Function.identity()));
        } catch (FundingDataNotSetUpException | FundingDataNotAvailableException e) {
            log.error("Closing dates are not looked at yet, as the funding data API could not be read", e);
            return;
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it.
            log.error("Closing dates could not be looked at", e);
            return;
        }
        boolean allDone = true;
        for (PublishedScheme scheme : published) {
            allDone &= look(scheme, open.get(scheme.id()), today);
        }
        if (allDone) {
            lastLooked = today;
        }
    }

    /** Has the schemes looked at again now, though they have been today. */
    public void lookAgain() {
        lastLooked = null;
        notTriedBefore = Instant.MIN;
    }

    // One that fails is tried again with the rest, and does not hold them up.
    private boolean look(PublishedScheme scheme, @Nullable ProposedChangeEntity open, LocalDate today) {
        try {
            decide(scheme, open, today);
            return true;
        } catch (OptimisticLockingFailureException e) {
            // A person decided about it at the same moment.
            log.info("A proposed change was changed at the same moment, so its scheme is looked at again");
        } catch (RuntimeException e) {
            if (e instanceof DataIntegrityViolationException refused
                    && ProposedChangeRepository.isAlreadyOpen(refused)) {
                log.info("Another proposed change was added at the same moment, so its scheme is looked at again");
                return false;
            }
            log.error("The closing date of a scheme could not be looked at. Scheme: {}", scheme.id(), e);
        }
        return false;
    }

    private void decide(PublishedScheme scheme, @Nullable ProposedChangeEntity open, LocalDate today) {
        LocalDate already = open == null ? null : open.getClosingDatePassed();
        LocalDate passed = datePassed(scheme, today);
        if (passed != null && !passed.equals(already) && changes.isDecidedForClosingDate(scheme.id(), passed)) {
            passed = null;
        }
        if (open == null) {
            if (passed != null && scheme.url() != null) {
                propose(scheme, scheme.url(), passed);
            }
            return;
        }
        boolean wasGone = open.getPageGoneId() != null;
        boolean isGone = wasGone
                && !PublishedPageReader.isClosed(scheme)
                && open.getAddress().equals(PublishedPageReader.addressToRead(scheme))
                && pages.isGone(open.getAddress());
        if (Objects.equals(passed, already) && isGone == wasGone) {
            return;
        }
        if (passed == null && !isGone && !open.hasPageChange()) {
            open.withdraw(now());
            changes.saveAndFlush(open);
            log.info(
                    "Withdrew a proposal to close a scheme, as the reason no longer applies. Proposed change: {}, scheme: {}",
                    open.getId(),
                    scheme.id());
            return;
        }
        if (!open.hasPageChange()) {
            // The scheme may have been given another page.
            String address = PublishedPageReader.addressToRead(scheme);
            open.noPageChange(scheme.name(), address == null ? open.getAddress() : address, content(scheme), now());
        }
        open.closingDatePassed(passed, now());
        open.pageGone(isGone ? open.getPageGoneId() : null, now());
        changes.saveAndFlush(open);
        log.info("Updated a proposed change. Proposed change: {}, scheme: {}", open.getId(), scheme.id());
    }

    private void propose(PublishedScheme scheme, String url, LocalDate passed) {
        Instant now = now();
        var change = new ProposedChangeEntity(scheme.id(), now);
        String address = PublishedPageReader.addressToRead(scheme);
        change.noPageChange(scheme.name(), address == null ? url : address, content(scheme), now);
        change.closingDatePassed(passed, now);
        changes.saveAndFlush(change);
        log.info(
                "{}, as its closing date has passed. Proposed change: {}, scheme: {}",
                ChangeProposer.PROPOSED_CLOSING,
                change.getId(),
                scheme.id());
    }

    // A scheme can still be applied for on its closing date.
    private static @Nullable LocalDate datePassed(PublishedScheme scheme, LocalDate today) {
        JsonNode closesOn = scheme.values().get(DataItem.CLOSES_ON.apiName());
        if (closesOn == null || !closesOn.isString() || PublishedPageReader.isClosed(scheme)) {
            return null;
        }
        LocalDate date = LocalDate.parse(closesOn.asString());
        return date.isBefore(today) ? date : null;
    }

    private String content(PublishedScheme scheme) {
        return jsonMapper.writeValueAsString(ProposedChangeContent.withoutChange(scheme.values()));
    }

    // The database holds a time less exactly than Java does.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
