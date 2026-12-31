package uk.gov.business.fundingvalidator.service;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.change.ProposedChangeBuilder;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;
import uk.gov.business.fundingvalidator.dto.ProposedChange;
import uk.gov.business.fundingvalidator.dto.ProposedChangeList;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;
import uk.gov.business.fundingvalidator.reading.PageComparison;
import uk.gov.business.fundingvalidator.reading.PageText;

/** Gives the proposed changes to published schemes, and records what a person decides about one. */
@Service
public class ProposedChangeService {

    private static final Logger log = LoggerFactory.getLogger(ProposedChangeService.class);

    private final ProposedChangeRepository changes;
    private final ReadingRunPageRepository pages;
    private final PageFetchRepository fetches;
    private final FundingDataSource fundingData;
    private final TransactionTemplate transaction;
    private final JsonMapper jsonMapper;

    public ProposedChangeService(
            ProposedChangeRepository changes,
            ReadingRunPageRepository pages,
            PageFetchRepository fetches,
            FundingDataSource fundingData,
            TransactionTemplate transaction,
            JsonMapper jsonMapper) {
        this.changes = changes;
        this.pages = pages;
        this.fetches = fetches;
        this.fundingData = fundingData;
        this.transaction = transaction;
        this.jsonMapper = jsonMapper;
    }

    /** The proposals that are waiting for review. If the funding data API cannot be read, they are still given. */
    public ProposedChangeList waiting() {
        List<ProposedChangeEntity> waiting =
                changes.findByStateOrderByFoundAtAscIdAsc(ProposedChangeState.WAITING_FOR_REVIEW.code());
        @Nullable Map<String, PublishedScheme> published = waiting.isEmpty() ? null : publishedOrNull();
        return new ProposedChangeList(waiting.stream()
                .map(change -> {
                    ProposedChangeContent content = requireNonNull(content(change));
                    return new ProposedChangeList.Summary(
                            change.getId(),
                            change.getSchemeId(),
                            change.getSchemeName(),
                            change.getAddress(),
                            change.getReasons(),
                            change.getClosingDatePassed(),
                            change.getFoundAt(),
                            change.getUpdatedAt(),
                            List.copyOf(content.items().keySet()),
                            published == null ? null : isOutOfDate(content, published.get(change.getSchemeId())));
                })
                .toList());
    }

    /** @throws ProposedChangeNotFoundException if there is none with this identifier */
    public ProposedChange get(UUID id) {
        ProposedChangeEntity change = changes.findById(id).orElseThrow(() -> new ProposedChangeNotFoundException(id));
        ProposedChangeContent content = content(change);
        Boolean outOfDate = null;
        ProposedChange.LastRead lastRead = null;
        if (content != null && change.getState() == ProposedChangeState.WAITING_FOR_REVIEW) {
            outOfDate = isOutOfDateOrNull(content, change.getSchemeId());
            if (change.getPageGoneId() != null || change.getClosingDatePassed() != null) {
                lastRead = pages.findLastReading(change.getAddress())
                        .map(ProposedChangeService::lastRead)
                        .orElse(null);
            }
        }
        return new ProposedChange(
                change.getId(),
                requireNonNull(change.getVersion()),
                change.getState(),
                change.getSchemeId(),
                change.getSchemeName(),
                change.getAddress(),
                change.getReasons(),
                change.getClosingDatePassed(),
                pageGone(change),
                lastRead,
                change.getFoundAt(),
                change.getUpdatedAt(),
                content == null ? null : content.items(),
                content == null ? null : content.linesRemoved(),
                content == null ? null : content.linesAdded(),
                outOfDate,
                decision(change));
    }

    /**
     * Records that a person has approved a proposed change, once the scheme is changed in the funding data API. Unlike a
     * draft, it needs no step before that. The API takes a change only against the version of the scheme the person was
     * shown, so it cannot be made twice. If this is never sent, the proposal stays on the list, marked as out of date.
     *
     * <p>Saying so again changes nothing, and the first person to decide stays on the record.
     *
     * @param version the version the person approved
     * @throws ProposedChangeNotFoundException if there is none with this identifier
     * @throws ProposedChangeNotDecidedException if it has changed since, or was rejected or withdrawn
     */
    public void approve(UUID id, int version, RequestedBy decidedBy) {
        boolean first;
        try {
            first = recordApproval(id, version, decidedBy);
        } catch (ProposedChangeNotDecidedException e) {
            // The same approval may have been sent twice at the same moment. The other has recorded it by now.
            first = recordApproval(id, version, decidedBy);
        }
        if (first) {
            log.info("A proposed change was approved. Proposed change: {}", id);
        }
    }

    // Whether this is what recorded it.
    private boolean recordApproval(UUID id, int version, RequestedBy decidedBy) {
        return change(id, change -> {
            if (change.getState() == ProposedChangeState.APPROVED) {
                return false;
            }
            checkWaiting(change, version);
            change.approve(decidedBy, now());
            changes.saveAndFlush(change);
            return true;
        });
    }

    /**
     * Records that a person has rejected a proposed change, and why. It does not come back unless the page changes again.
     *
     * @param version the version the person rejected
     * @throws ProposedChangeNotFoundException if there is none with this identifier
     * @throws ProposedChangeNotDecidedException if it has changed since, or is not waiting for review
     * @throws DecisionNotAcceptedException if there is no reason, or it is too long
     */
    public void reject(UUID id, int version, String reason, RequestedBy decidedBy) {
        String why = reason.strip();
        if (why.isEmpty() || why.length() > DraftDecisionService.LONGEST_REASON) {
            throw new DecisionNotAcceptedException("Give a reason for rejecting the proposed change, of at most "
                    + DraftDecisionService.LONGEST_REASON + " characters");
        }
        change(id, change -> {
            checkWaiting(change, version);
            change.reject(why, decidedBy, now());
            return changes.saveAndFlush(change);
        });
        log.info("A proposed change was rejected. Proposed change: {}", id);
    }

    private <T> T change(UUID id, Function<ProposedChangeEntity, T> decision) {
        try {
            return requireNonNull(transaction.execute(_ ->
                    decision.apply(changes.findById(id).orElseThrow(() -> new ProposedChangeNotFoundException(id)))));
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ProposedChangeNotDecidedException.changedSince();
        }
    }

    private static void checkWaiting(ProposedChangeEntity change, int version) {
        if (change.getState() != ProposedChangeState.WAITING_FOR_REVIEW) {
            throw ProposedChangeNotDecidedException.notWaiting();
        }
        if (!Objects.equals(version, change.getVersion())) {
            throw ProposedChangeNotDecidedException.changedSince();
        }
    }

    // The database holds a time less exactly than Java does.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private static ProposedChange.@Nullable Decision decision(ProposedChangeEntity change) {
        String decidedBy = change.getDecidedBy();
        Instant decidedAt = change.getDecidedAt();
        return decidedBy == null || decidedAt == null
                ? null
                : new ProposedChange.Decision(decidedBy, decidedAt, change.getRejectionReason());
    }

    private ProposedChange.@Nullable PageGone pageGone(ProposedChangeEntity change) {
        UUID id = change.getPageGoneId();
        return id == null
                ? null
                : fetches.findById(id)
                        .map(fetch -> new ProposedChange.PageGone(
                                fetch.getOutcome() == FetchOutcome.READ, fetch.getFetchedAt()))
                        .orElseThrow();
    }

    // The words are not kept with the proposal, so they go when the copy does.
    private static ProposedChange.LastRead lastRead(PageFetchEntity fetch) {
        String copy = fetch.getCopy();
        return new ProposedChange.LastRead(
                fetch.getFetchedAt(),
                copy == null
                        ? null
                        : PageComparison.shortened(PageText.of(copy).lines().toList()));
    }

    private static boolean isOutOfDate(ProposedChangeContent content, @Nullable PublishedScheme now) {
        return now == null || !ProposedChangeBuilder.isSame(content.scheme(), now.values());
    }

    private @Nullable ProposedChangeContent content(ProposedChangeEntity change) {
        return Optional.ofNullable(change.getContent())
                .map(content -> jsonMapper.readValue(content, ProposedChangeContent.class))
                .orElse(null);
    }

    private @Nullable Boolean isOutOfDateOrNull(ProposedChangeContent content, String schemeId) {
        try {
            return isOutOfDate(content, fundingData.published(schemeId).orElse(null));
        } catch (FundingDataNotSetUpException | FundingDataNotAvailableException e) {
            logNotKnown(e);
            return null;
        }
    }

    private @Nullable Map<String, PublishedScheme> publishedOrNull() {
        try {
            return fundingData.published().stream()
                    .collect(Collectors.toMap(PublishedScheme::id, Function.identity(), (one, _) -> one));
        } catch (FundingDataNotSetUpException | FundingDataNotAvailableException e) {
            logNotKnown(e);
            return null;
        }
    }

    private static void logNotKnown(RuntimeException e) {
        log.warn(
                "The funding data API could not be read, so nobody is told whether a proposed change is out of date",
                e);
    }
}
