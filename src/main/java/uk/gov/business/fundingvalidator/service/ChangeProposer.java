package uk.gov.business.fundingvalidator.service;

import static java.util.Objects.requireNonNull;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.change.ProposedChangeBuilder;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent;
import uk.gov.business.fundingvalidator.constants.PageResult;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunPageEntity;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;

/**
 * Puts a proposed change on the review list for each published scheme whose page has changed or gone. It never changes a
 * scheme: a person decides.
 *
 * <p>It works from the pages that it has not looked at yet, and not as part of reading them. So a change is not
 * lost if the funding data API is down or the validator stops, and no page is fetched again.
 *
 * <p>A change that a person has decided about does not come back while the page stays the same, because only a page that has
 * changed since the last reading gets here. Nor does a page that has gone come back, until it has been read again.
 */
@Service
public class ChangeProposer {

    static final String PROPOSED_CLOSING = "Proposed closing a scheme";

    private static final Logger log = LoggerFactory.getLogger(ChangeProposer.class);

    // How long to wait if the funding data API could not be read. Work is looked for every few seconds.
    private static final Duration UNTIL_ASKED_AGAIN = Duration.ofMinutes(10);
    // How long to leave a page that caused an error, so that it does not hold up the others.
    private static final Duration LEFT_AFTER_ERROR = Duration.ofHours(1);

    private final ReadingRunPageRepository pages;
    private final PageFetchRepository fetches;
    private final ProposedChangeRepository changes;
    private final FundingDataSource fundingData;
    private final TransactionTemplate transaction;
    private final JsonMapper jsonMapper;

    // Only the one thread that does the work uses these.
    private Instant notAskedBefore = Instant.MIN;
    private final Map<UUID, Instant> leftUntil = new HashMap<>();

    public ChangeProposer(
            ReadingRunPageRepository pages,
            PageFetchRepository fetches,
            ProposedChangeRepository changes,
            FundingDataSource fundingData,
            TransactionTemplate transaction,
            JsonMapper jsonMapper) {
        this.pages = pages;
        this.fetches = fetches;
        this.changes = changes;
        this.fundingData = fundingData;
        this.transaction = transaction;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Works out what the next changed page means for its schemes.
     *
     * @return whether there was one to look at
     */
    public boolean run() {
        var now = Instant.now();
        if (now.isBefore(notAskedBefore)) {
            return false;
        }
        leftUntil.values().removeIf(until -> !until.isAfter(now));
        Optional<ReadingRunPageEntity> next;
        try {
            next = next(pages.findByResultInAndProposedAtIsNullOrderByFinishedAtAscIdAsc(
                    List.of(PageResult.CHANGED.code(), PageResult.GONE.code())));
        } catch (RuntimeException e) {
            // Not thrown again, so that this is the only report of it.
            log.error("The changed pages of published schemes could not be looked for", e);
            return false;
        }
        next.ifPresent(this::propose);
        return next.isPresent();
    }

    // The changes to one page or one scheme are looked at in the order they were found. So while one is left after an
    // error, so are the later ones for the same page or scheme.
    private Optional<ReadingRunPageEntity> next(List<ReadingRunPageEntity> oldestFirst) {
        var addressesLeft = new HashSet<String>();
        var schemesLeft = new HashSet<String>();
        for (ReadingRunPageEntity page : oldestFirst) {
            if (!leftUntil.containsKey(page.getId())
                    && !addressesLeft.contains(page.getAddress())
                    && Collections.disjoint(schemesLeft, page.getSchemeIds())) {
                return Optional.of(page);
            }
            addressesLeft.add(page.getAddress());
            schemesLeft.addAll(page.getSchemeIds());
        }
        return Optional.empty();
    }

    private void propose(ReadingRunPageEntity page) {
        try {
            List<Proposal> proposals = page.getResult() == PageResult.GONE ? forGone(page) : proposals(page);
            transaction.executeWithoutResult(_ -> {
                // First, so that if another copy of the validator has done this page, nothing else is saved.
                page.proposed(now());
                pages.saveAndFlush(page);
                proposals.forEach(proposal -> changes.saveAndFlush(proposal.change()));
            });
            // Only once it is recorded.
            proposals.forEach(proposal -> log.info(
                    "{}. Proposed change: {}, scheme: {}, data items: {}",
                    proposal.whatHappened(),
                    proposal.change().getId(),
                    proposal.change().getSchemeId(),
                    proposal.items()));
        } catch (FundingDataNotSetUpException | FundingDataNotAvailableException e) {
            notAskedBefore = Instant.now().plus(UNTIL_ASKED_AGAIN);
            log.error("No change is proposed yet, as the funding data API could not be read", e);
        } catch (OptimisticLockingFailureException e) {
            // A person decided about the proposal at the same moment, or another copy of the validator did this page.
            log.info("A proposed change was changed at the same moment, so the page is looked at again");
        } catch (RuntimeException e) {
            if (e instanceof DataIntegrityViolationException refused
                    && ProposedChangeRepository.isAlreadyOpen(refused)) {
                log.info("Another proposed change was added at the same moment, so the page is looked at again");
                return;
            }
            leftUntil.put(page.getId(), Instant.now().plus(LEFT_AFTER_ERROR));
            log.error("No change could be proposed for a page that has changed. Page: {}", page.getId(), e);
        }
    }

    private record Proposal(ProposedChangeEntity change, String whatHappened, List<String> items) {}

    // Before the transaction, as the API and comparing a long page can each take seconds.
    private List<Proposal> proposals(ReadingRunPageEntity page) {
        PageFetchEntity now = fetch(requireNonNull(page.getPageFetchId()));
        PageFetchEntity before = fetch(requireNonNull(page.getComparedWithId()));
        if (now.getCopy() == null || before.getCopy() == null) {
            // Its copies are kept until it has been looked at, so only someone who removes one by hand causes this.
            log.warn("A changed page has no copy left, so no change is proposed. Page: {}", page.getId());
            return List.of();
        }
        FundingData data = fundingData.read();
        var proposals = new ArrayList<Proposal>();
        for (String schemeId : page.getSchemeIds()) {
            // One that was removed, closed for good or given another page since is left out.
            fundingData
                    .published(schemeId)
                    .filter(scheme -> page.getAddress().equals(PublishedPageReader.addressToRead(scheme)))
                    .map(scheme -> proposal(data, scheme, page.getAddress(), before, now))
                    .ifPresent(proposals::add);
        }
        return proposals;
    }

    private List<Proposal> forGone(ReadingRunPageEntity page) {
        if (!pages.isGone(page.getAddress())) {
            // It has come back since, while this could not be worked out.
            return List.of();
        }
        var proposals = new ArrayList<Proposal>();
        for (String schemeId : page.getSchemeIds()) {
            fundingData
                    .published(schemeId)
                    .filter(scheme -> page.getAddress().equals(PublishedPageReader.addressToRead(scheme)))
                    .filter(scheme -> !PublishedPageReader.isClosed(scheme))
                    .filter(scheme -> !changes.isDecidedForPageGone(scheme.id(), page.getAddress()))
                    .map(scheme -> forGone(scheme, page))
                    .ifPresent(proposals::add);
        }
        return proposals;
    }

    private @Nullable Proposal forGone(PublishedScheme scheme, ReadingRunPageEntity page) {
        ProposedChangeEntity open = open(scheme);
        if (open != null && open.getPageGoneId() != null && open.getAddress().equals(page.getAddress())) {
            return null;
        }
        Instant now = now();
        ProposedChangeEntity change = open == null ? new ProposedChangeEntity(scheme.id(), now) : open;
        // An earlier change to this page is kept, as it can say why. One to a page the scheme had before is not.
        if (!change.hasPageChange() || !change.getAddress().equals(page.getAddress())) {
            change.noPageChange(scheme.name(), page.getAddress(), withoutChange(scheme), now);
        }
        change.pageGone(requireNonNull(page.getPageFetchId()), now);
        return new Proposal(change, PROPOSED_CLOSING + ", as its page has gone", List.of());
    }

    private @Nullable ProposedChangeEntity open(PublishedScheme scheme) {
        return changes.findBySchemeIdAndState(scheme.id(), ProposedChangeState.WAITING_FOR_REVIEW.code())
                .orElse(null);
    }

    private String withoutChange(PublishedScheme scheme) {
        return jsonMapper.writeValueAsString(ProposedChangeContent.withoutChange(scheme.values()));
    }

    private @Nullable Proposal proposal(
            FundingData data, PublishedScheme scheme, String address, PageFetchEntity before, PageFetchEntity now) {
        ProposedChangeEntity open = open(scheme);
        if (open != null
                && open.getPageFetchId() != null
                && !fetch(open.getPageFetchId()).getFetchedAt().isBefore(now.getFetchedAt())) {
            // Another copy of the validator has already looked at a later reading. This one must not undo it.
            return null;
        }
        // Everything since the page first changed, as nobody has looked at that yet.
        PageFetchEntity first = open != null
                        && open.getComparedWithId() != null
                        && open.getAddress().equals(address)
                ? Optional.of(fetch(open.getComparedWithId()))
                        .filter(fetch -> fetch.getCopy() != null)
                        .orElse(before)
                : before;
        ProposedChangeContent content = ProposedChangeBuilder.build(
                        data, scheme, PublishedPageReader.copy(first), PublishedPageReader.copy(now))
                .orElse(null);
        if (content == null) {
            if (open == null || (!open.hasPageChange() && open.getPageGoneId() == null)) {
                // The rules for what counts as a change are different from when the page was read.
                return null;
            }
            if (open.getClosingDatePassed() != null) {
                open.noPageChange(scheme.name(), address, withoutChange(scheme), now());
                open.pageGone(null, now());
                return new Proposal(
                        open, "Updated a proposed change, as the page went back to what it said", List.of());
            }
            open.withdraw(now());
            return new Proposal(open, "Withdrew a proposed change, as the page went back to what it said", List.of());
        }
        Instant time = now();
        ProposedChangeEntity change = open == null ? new ProposedChangeEntity(scheme.id(), time) : open;
        change.found(scheme.name(), address, jsonMapper.writeValueAsString(content), now.getId(), first.getId(), time);
        return new Proposal(
                change,
                open == null ? "Proposed a change" : "Updated a proposed change",
                List.copyOf(content.items().keySet()));
    }

    private PageFetchEntity fetch(UUID id) {
        return fetches.findById(id).orElseThrow();
    }

    // The database holds a time less exactly than Java does.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
