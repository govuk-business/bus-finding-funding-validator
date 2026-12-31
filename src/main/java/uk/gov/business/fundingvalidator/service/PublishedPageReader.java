package uk.gov.business.fundingvalidator.service;

import static java.util.Objects.requireNonNull;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import uk.gov.business.fundingvalidator.config.PageProperties;
import uk.gov.business.fundingvalidator.config.PublishedPagesProperties;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.constants.PageResult;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunPageEntity;
import uk.gov.business.fundingvalidator.page.AddressNotAllowedException;
import uk.gov.business.fundingvalidator.page.FetchStoppedException;
import uk.gov.business.fundingvalidator.page.PageAddress;
import uk.gov.business.fundingvalidator.reading.PageComparison;

/**
 * Reads the page of every published scheme, again and again, and records whether it has changed. If it has not, the funding
 * data API is told, and publishes the day. Otherwise it changes nothing and proposes nothing. It does nothing at all
 * unless a setting says how often to read them.
 */
@Service
public class PublishedPageReader {

    private static final Logger log = LoggerFactory.getLogger(PublishedPageReader.class);

    // A scheme that has closed for good will not change again. One that is closed until its next round will.
    private static final String CLOSED_FOR_GOOD = "closed-permanent";

    // How long to wait before asking for the schemes again, if they could not be had. Work is looked for every few
    // seconds, which is too often to ask.
    private static final Duration UNTIL_ASKED_AGAIN = Duration.ofMinutes(10);

    // The API takes a day as it is in the United Kingdom.
    private static final ZoneId UNITED_KINGDOM = ZoneId.of("Europe/London");

    private final PublishedPageQueue queue;
    private final PageFetchService pageFetchService;
    private final FundingDataSource fundingData;
    private final ClosingDateChecker closingDates;
    private final @Nullable Period readEvery;

    // Only the one thread that does the work uses it.
    private Instant notAskedBefore = Instant.MIN;

    public PublishedPageReader(
            PublishedPageQueue queue,
            PageFetchService pageFetchService,
            FundingDataSource fundingData,
            ClosingDateChecker closingDates,
            PublishedPagesProperties properties,
            PageProperties pageProperties) {
        this.queue = queue;
        this.pageFetchService = pageFetchService;
        this.fundingData = fundingData;
        this.closingDates = closingDates;
        boolean canFetch = !pageProperties.contact().isEmpty();
        this.readEvery = canFetch ? properties.readEvery() : null;
        if (properties.readEvery() != null && !canFetch) {
            log.warn("The pages of published schemes are not read, because SITE_CONTACT is not set");
        }
    }

    /** Reads the next page of the run that is under way, or starts a run if it is time to. */
    public void run() {
        if (readEvery == null) {
            return;
        }
        try {
            queue.startNext().ifPresentOrElse(this::read, () -> startRunIfDue(readEvery));
        } catch (OptimisticLockingFailureException e) {
            // This one took so long that the page was started again, so what came of it is not wanted.
            log.info("The page of a published scheme was started again before this ended");
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it. A page left part way through is started again.
            log.error("The page of a published scheme could not be read, or what came of it recorded", e);
        }
    }

    private void startRunIfDue(Period every) {
        if (Instant.now().isBefore(notAskedBefore) || !queue.isRunDue(every)) {
            return;
        }
        notAskedBefore = Instant.now().plus(UNTIL_ASKED_AGAIN);
        Map<String, List<String>> schemesByAddress;
        try {
            // It gives up within seconds, as a person's check could be waiting for this to end.
            schemesByAddress = schemesByAddress(fundingData.published());
        } catch (FundingDataNotSetUpException e) {
            log.error("The pages of published schemes are not read. {}", e.getMessage());
            return;
        } catch (FundingDataNotAvailableException e) {
            log.error("The pages of published schemes are not read yet, as there is no list of them", e);
            return;
        }
        // If nothing is published, the first schemes are not left until the next run is due.
        if (!schemesByAddress.isEmpty()) {
            queue.startRun(schemesByAddress);
        }
    }

    private static Map<String, List<String>> schemesByAddress(List<PublishedScheme> schemes) {
        var schemesByAddress = new LinkedHashMap<String, List<String>>();
        for (PublishedScheme scheme : schemes) {
            String address = addressToRead(scheme);
            if (address != null) {
                schemesByAddress
                        .computeIfAbsent(address, _ -> new ArrayList<>())
                        .add(scheme.id());
            }
        }
        return schemesByAddress;
    }

    /** Whether it has closed, for good or until its next round. */
    static boolean isClosed(PublishedScheme scheme) {
        return scheme.status() != null && scheme.status().startsWith("closed-");
    }

    /** The day as it is in the United Kingdom, which is what a date in the funding data API means. */
    static LocalDate day(Instant time) {
        return LocalDate.ofInstant(time, UNITED_KINGDOM);
    }

    /** The page to read for a scheme. Null if it has none, or has closed for good. */
    static @Nullable String addressToRead(PublishedScheme scheme) {
        return scheme.url() == null || CLOSED_FOR_GOOD.equals(scheme.status()) ? null : asItIsAskedFor(scheme.url());
    }

    // Two schemes can have the same page written in two ways. An address that cannot be asked for is kept as it is, so
    // that the run records why its page was not read.
    private static String asItIsAskedFor(String address) {
        try {
            return PageAddress.of(address).toString();
        } catch (AddressNotAllowedException _) {
            return address;
        }
    }

    private void read(ReadingRunPageEntity page) {
        PageFetchEntity fetch;
        PageFetchEntity last = null;
        PageComparison comparison = null;
        boolean gone;
        boolean hadGone;
        try {
            fetch = pageFetchService.fetch(page.getAddress());
            if (fetch.getOutcome() == FetchOutcome.READ) {
                last = queue.lastReading(page).orElse(null);
            }
            gone = hasGone(page.getAddress(), fetch, last);
            if (last != null && !gone) {
                comparison = PageComparison.between(copy(last), copy(fetch));
            }
            hadGone = queue.hadGone(page);
        } catch (FetchStoppedException e) {
            // Nothing is recorded, so the page is started again once the validator is running.
            log.info("Stopped part way through the page of a published scheme. Page: {}", page.getId());
            return;
        } catch (RuntimeException e) {
            log.error("Unexpected error with the page of a published scheme. Page: {}", page.getId(), e);
            queue.fail(page, CheckProblem.VALIDATOR_FAILED, null);
            return;
        }
        if (gone) {
            queue.gone(page, fetch.getId());
            return;
        }
        if (fetch.getOutcome() != FetchOutcome.READ) {
            queue.fail(page, CheckProblem.of(fetch.getOutcome().code()), fetch.getId());
            return;
        }
        if (last == null || comparison == null) {
            queue.finish(page, fetch.getId());
        } else {
            queue.finish(page, fetch.getId(), last.getId(), comparison);
            if (page.getResult() == PageResult.NO_CHANGE) {
                recordUnchanged(page, day(fetch.getFetchedAt()));
            }
        }
        if (hadGone) {
            // It has come back, so a proposal to close its schemes for that reason should not wait until tomorrow.
            closingDates.lookAgain();
        }
    }

    // Only what the site itself says counts. If the name of the site cannot be looked up, there is no status, and the
    // fault could be ours. A page that has always led to the home page has not gone.
    private static boolean hasGone(String address, PageFetchEntity fetch, @Nullable PageFetchEntity last) {
        if (fetch.getOutcome() == FetchOutcome.NOT_FOUND) {
            return fetch.getStatusCode() != null;
        }
        if (fetch.getOutcome() != FetchOutcome.READ || last == null) {
            return false;
        }
        URI asked = URI.create(address);
        URI before = URI.create(requireNonNull(last.getFinalAddress()));
        URI now = URI.create(requireNonNull(fetch.getFinalAddress()));
        return isHomePage(now)
                && !isHomePage(asked)
                && !isHomePage(before)
                && (isSameSite(now, asked) || isSameSite(now, before));
    }

    private static boolean isHomePage(URI address) {
        return "/".equals(address.getRawPath()) && address.getRawQuery() == null;
    }

    // A page can move to the front of a site of its own, which is not the home page of the site it was on.
    private static boolean isSameSite(URI one, URI other) {
        return withoutWww(one).equals(withoutWww(other));
    }

    private static String withoutWww(URI address) {
        String host = address.getHost();
        return host.startsWith("www.") ? host.substring("www.".length()) : host;
    }

    // The result is already recorded here, so a failure loses only the day in the API. The next run sends a later one.
    private void recordUnchanged(ReadingRunPageEntity page, LocalDate readOn) {
        for (String schemeId : page.getSchemeIds()) {
            // The page is the same as the last time, but it changed before that and nobody has decided what that means.
            if (queue.isChangeWaiting(page, schemeId)) {
                continue;
            }
            try {
                // Asked for again, as it could have been closed or given another page since the run began.
                fundingData
                        .published(schemeId)
                        .filter(scheme -> page.getAddress().equals(addressToRead(scheme)))
                        .ifPresent(scheme ->
                                fundingData.recordPageUnchanged(schemeId, requireNonNull(scheme.url()), readOn));
            } catch (FundingDataNotSetUpException | FundingDataNotAvailableException e) {
                log.warn(
                        "Could not tell the funding data API that a scheme's page has not changed. Scheme: {}",
                        schemeId,
                        e);
            }
        }
    }

    static PageComparison.Copy copy(PageFetchEntity fetch) {
        return new PageComparison.Copy(
                requireNonNull(fetch.getCopy()), requireNonNull(fetch.getFinalAddress()), fetch.getFetchedAt());
    }
}
