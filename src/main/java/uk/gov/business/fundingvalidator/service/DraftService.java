package uk.gov.business.fundingvalidator.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.draft.DraftBuilder;
import uk.gov.business.fundingvalidator.draft.DraftContent;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.reading.SchemeReader;

/**
 * Builds drafts from the pages that have been read. A draft is built again from all of its pages whenever one is added,
 * or when they are read again after a data item or a reading rule is added. What a person has corrected is kept.
 *
 * <p>A draft is never built again once the copy of any of its pages has been removed, as what that page said would be
 * lost, or once the text from its pages has been removed from it. It is left as it is.
 *
 * <p>The funding data API is read before any transaction starts, as it can take seconds. Two things can change a draft
 * at once, such as a page being added while drafts are read again. The draft's version stops one undoing the other,
 * and the one that finds it changed tries once more.
 */
@Service
public class DraftService {

    /** The most pages a draft can have. Each is read again whenever one is added. */
    public static final int MOST_PAGES = 10;

    private static final Logger log = LoggerFactory.getLogger(DraftService.class);

    private final FundingDataSource fundingData;
    private final DraftRepository drafts;
    private final CheckRepository checks;
    private final PageFetchRepository fetches;
    private final CheckQueue queue;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    public DraftService(
            FundingDataSource fundingData,
            DraftRepository drafts,
            CheckRepository checks,
            PageFetchRepository fetches,
            CheckQueue queue,
            JsonMapper jsonMapper,
            TransactionTemplate transaction) {
        this.fundingData = fundingData;
        this.drafts = drafts;
        this.checks = checks;
        this.fetches = fetches;
        this.queue = queue;
        this.jsonMapper = jsonMapper;
        this.transaction = transaction;
        this.reading = new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager()));
        this.reading.setReadOnly(true);
    }

    /**
     * Adds a page that has been read to the draft it was asked for, or to a new one, and builds the draft again. The
     * check is then ready for review. If the draft it was asked for has been approved or rejected since, or the copies
     * of its pages have been removed, the page starts a new one.
     *
     * <p>The check given is not changed, so that what came of it can still be recorded if this fails.
     *
     * @throws uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException if there is no funding data API
     *     to read
     * @throws uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException if it could not be read
     * @throws ObjectOptimisticLockingFailureException for the check if another run of the worker has taken it over
     */
    public UUID addPage(CheckEntity check, PageFetchEntity fetch) {
        FundingData data = fundingData.read();
        UUID draftId = onceMoreIfDraftChanged(() -> transaction.execute(_ -> {
            CheckEntity current = checks.findById(check.getId())
                    .filter(found -> Objects.equals(found.getVersion(), check.getVersion()))
                    .orElseThrow(() -> new ObjectOptimisticLockingFailureException(CheckEntity.class, check.getId()));
            DraftEntity draft = current.getDraftId() == null
                    ? null
                    : drafts.findById(current.getDraftId())
                            .filter(one -> one.getState() == DraftState.WAITING_FOR_REVIEW)
                            .filter(one -> one.getTextRemovedAt() == null)
                            .filter(one -> !checks.draftHasRemovedCopies(one.getId()))
                            .orElse(null);
            if (draft == null) {
                draft = drafts.save(new DraftEntity("{}", now()));
            }
            queue.finish(current, fetch.getId(), draft.getId());
            if (!build(draft, data)) {
                // A copy was removed since the draft was chosen. Tried once more, when the page starts a new draft.
                throw new ObjectOptimisticLockingFailureException(DraftEntity.class, draft.getId());
            }
            return draft.getId();
        }));
        // Only once it is recorded.
        log.info("Checked a page. Check: {}, draft: {}", check.getId(), draftId);
        return draftId;
    }

    /**
     * Builds every draft that is waiting for review again from its pages, as they are read now. A developer starts it
     * after a data item or a reading rule is added.
     *
     * @return how many drafts were built again, and how many were left as they were
     */
    public DraftsReadAgain readAgain() {
        FundingData data = fundingData.read();
        int built = 0;
        int left = 0;
        for (UUID id : drafts.findIdsByState(DraftState.WAITING_FOR_REVIEW.code())) {
            // Each in a transaction of its own, so that one that has changed meanwhile does not stop the rest.
            try {
                Outcome done = onceMoreIfDraftChanged(() -> transaction.execute(_ -> drafts.findById(id)
                        // It may have been approved or rejected since the list was made.
                        .filter(draft -> draft.getState() == DraftState.WAITING_FOR_REVIEW)
                        .map(draft -> build(draft, data) ? Outcome.BUILT : Outcome.LEFT)
                        .orElse(Outcome.DECIDED)));
                built += done == Outcome.BUILT ? 1 : 0;
                left += done == Outcome.LEFT ? 1 : 0;
            } catch (ObjectOptimisticLockingFailureException e) {
                log.warn("A draft kept changing, so it was not read again. Draft: {}", id);
                left++;
            }
        }
        log.info(
                "Read the pages of the drafts waiting for review again. Drafts: {}, left as they were: {}",
                built,
                left);
        return new DraftsReadAgain(built, left);
    }

    public Draft get(UUID id) {
        return Objects.requireNonNull(reading.execute(_ -> {
            DraftEntity draft = drafts.findById(id).orElseThrow(() -> new DraftNotFoundException(id));
            DraftContent content = content(draft);
            return new Draft(
                    draft.getId(),
                    draft.getState(),
                    checks.findPagesOfDraft(draft.getId(), CheckState.READY_FOR_REVIEW.code()),
                    draft.getBuiltAt(),
                    draft.getTextRemovedAt(),
                    content.items(),
                    content.parts(),
                    content.suggestedId(),
                    content.missing());
        }));
    }

    /**
     * Takes the text from their pages out of the drafts started at or before a time, whether or not they have been
     * decided. A draft that changes meanwhile is left for the next time.
     *
     * @return how many drafts it was taken out of
     */
    public int removeTextFromDraftsStartedBy(Instant time) {
        int removed = 0;
        for (UUID id : drafts.findIdsWithTextStartedBy(time)) {
            try {
                Boolean done = transaction.execute(_ -> drafts.findById(id)
                        .filter(draft -> draft.getTextRemovedAt() == null)
                        .map(draft -> {
                            String content = draft.getContent().equals("{}")
                                    ? draft.getContent()
                                    : jsonMapper.writeValueAsString(
                                            content(draft).withoutText());
                            draft.textRemoved(content, now());
                            drafts.saveAndFlush(draft);
                            return true;
                        })
                        .orElse(false));
                removed += Boolean.TRUE.equals(done) ? 1 : 0;
            } catch (ObjectOptimisticLockingFailureException e) {
                log.info(
                        "A draft changed while its text was being removed, so it is left for next time. Draft: {}", id);
            }
        }
        return removed;
    }

    // False, with nothing saved, if the text has been removed from it or the copy of any of its pages has been removed.
    private boolean build(DraftEntity draft, FundingData data) {
        if (draft.getTextRemovedAt() != null) {
            return false;
        }
        List<CheckEntity> pages = pagesOf(draft.getId());
        Map<UUID, PageFetchEntity> fetched =
                fetches
                        .findAllById(pages.stream()
                                .map(CheckEntity::getPageFetchId)
                                .filter(Objects::nonNull)
                                .toList())
                        .stream()
                        .collect(Collectors.toMap(PageFetchEntity::getId, Function.identity()));
        var read = new ArrayList<DraftBuilder.Page>();
        for (CheckEntity check : pages) {
            PageFetchEntity fetch = fetched.get(check.getPageFetchId());
            String copy = fetch == null ? null : fetch.getCopy();
            if (fetch == null || copy == null) {
                return false;
            }
            String address = Objects.requireNonNullElse(fetch.getFinalAddress(), fetch.getRequestedAddress());
            read.add(new DraftBuilder.Page(address, SchemeReader.read(copy, address, fetch.getFetchedAt())));
        }
        DraftContent before = draft.getContent().equals("{}") ? null : content(draft);
        draft.built(jsonMapper.writeValueAsString(DraftBuilder.build(data, read, before)), now());
        drafts.saveAndFlush(draft);
        return true;
    }

    private enum Outcome {
        BUILT,
        LEFT,
        DECIDED
    }

    private List<CheckEntity> pagesOf(UUID draftId) {
        return checks.findByDraftIdAndStateOrderByFinishedAtAscIdAsc(draftId, CheckState.READY_FOR_REVIEW.code());
    }

    // A draft that changed meanwhile is read afresh and built once more. A check that changed is not: another run of
    // the worker has taken it over.
    private static <T> T onceMoreIfDraftChanged(Supplier<@org.jspecify.annotations.Nullable T> work) {
        try {
            return Objects.requireNonNull(work.get());
        } catch (ObjectOptimisticLockingFailureException e) {
            if (!DraftEntity.class.getName().equals(e.getPersistentClassName())) {
                throw e;
            }
            return Objects.requireNonNull(work.get());
        }
    }

    private DraftContent content(DraftEntity draft) {
        return jsonMapper.readValue(draft.getContent(), DraftContent.class);
    }

    // The database holds a time less exactly than Java does. This way, every answer gives the same one.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
