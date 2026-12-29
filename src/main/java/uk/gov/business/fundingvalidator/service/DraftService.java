package uk.gov.business.fundingvalidator.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.constants.MatchReason;
import uk.gov.business.fundingvalidator.draft.DraftBuilder;
import uk.gov.business.fundingvalidator.draft.DraftContent;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.dto.LikelyMatches;
import uk.gov.business.fundingvalidator.dto.RejectedBefore;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataSource;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat.Property;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftPageAddress;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.matching.SameScheme;
import uk.gov.business.fundingvalidator.matching.SameScheme.Listed;
import uk.gov.business.fundingvalidator.reading.SchemeReader;

/**
 * Builds drafts from the pages that have been read. A draft is built again from all of its pages whenever one is added,
 * or when they are read again after a data item or a reading rule is added. What a person has corrected is kept.
 *
 * <p>The copies of a draft's pages are kept, so that it can always be built again. How long they are kept is not
 * agreed yet.
 *
 * <p>The funding data API is read before any transaction starts, as it can take seconds. So is the AI reader asked, when
 * a page is added, as it can take longer. Building a draft again uses what the reader said then, and never asks it
 * again: a person may be waiting. Two things can change a draft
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
    private final AiReadingService aiReadings;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    public DraftService(
            FundingDataSource fundingData,
            DraftRepository drafts,
            CheckRepository checks,
            PageFetchRepository fetches,
            CheckQueue queue,
            AiReadingService aiReadings,
            JsonMapper jsonMapper,
            TransactionTemplate transaction) {
        this.fundingData = fundingData;
        this.drafts = drafts;
        this.checks = checks;
        this.fetches = fetches;
        this.queue = queue;
        this.aiReadings = aiReadings;
        this.jsonMapper = jsonMapper;
        this.transaction = transaction;
        this.reading = new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager()));
        this.reading.setReadOnly(true);
        // Everything as it was at one moment, so that a draft is never shown without pages that are deleted meanwhile.
        this.reading.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * Adds a page that has been read to the draft it was asked for, or to a new one, and builds the draft again. The
     * check is then ready for review. If a person has decided about the draft it was asked for since, the page starts a
     * new one.
     *
     * <p>If the AI reader is switched on, it is asked to read the page first. Whatever comes of that, the draft is
     * built.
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
        // After the funding data, so that the reader is not asked about a page whose draft cannot be built.
        aiReadings.read(fetch, data);
        UUID draftId = onceMoreIfDraftChanged(() -> transaction.execute(_ -> {
            CheckEntity current = checks.findById(check.getId())
                    .filter(found -> Objects.equals(found.getVersion(), check.getVersion()))
                    .orElseThrow(() -> new ObjectOptimisticLockingFailureException(CheckEntity.class, check.getId()));
            DraftEntity draft = current.getDraftId() == null
                    ? null
                    : drafts.findById(current.getDraftId())
                            .filter(one -> one.getState() == DraftState.WAITING_FOR_REVIEW)
                            .orElse(null);
            if (draft == null) {
                draft = drafts.save(new DraftEntity("{}", now()));
            }
            queue.finish(current, fetch.getId(), draft.getId());
            build(draft, data);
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
                Boolean done = onceMoreIfDraftChanged(() -> transaction.execute(_ -> drafts.findById(id)
                        // It may have been approved or rejected since the list was made.
                        .filter(draft -> draft.getState() == DraftState.WAITING_FOR_REVIEW)
                        .map(draft -> {
                            build(draft, data);
                            return true;
                        })
                        .orElse(false)));
                built += Boolean.TRUE.equals(done) ? 1 : 0;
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

    /**
     * A draft. One waiting for review has the schemes that may be the same as it: on the published list, and among the
     * other drafts that are not published yet. It also has the earlier drafts from the same pages that were rejected. If the
     * published list cannot be read, the draft is still given, without it. A draft that has been decided has none of
     * these, as they no longer help.
     */
    public Draft get(UUID id) {
        boolean waiting = drafts.findById(id)
                        .orElseThrow(() -> new DraftNotFoundException(id))
                        .getState()
                == DraftState.WAITING_FOR_REVIEW;
        // Before the transaction, as the API can take seconds.
        @Nullable List<PublishedScheme> published = waiting ? publishedOrNull(id) : null;
        Read read = Objects.requireNonNull(reading.execute(_ -> {
            DraftEntity draft = drafts.findById(id).orElseThrow(() -> new DraftNotFoundException(id));
            List<Draft.Page> pages = pagesOfDraft(draft.getId());
            boolean stillWaiting = draft.getState() == DraftState.WAITING_FOR_REVIEW;
            return new Read(
                    draft,
                    content(draft),
                    pages,
                    stillWaiting ? othersNotPublished(draft.getId()) : null,
                    stillWaiting ? rejectedBefore(pages) : null);
        }));
        // The comparing needs nothing more from the database.
        @Nullable LikelyMatches likelyMatches = read.others() == null
                ? null
                : new LikelyMatches(
                        published == null ? null : onPublishedList(read.listed(), published),
                        waitingForReview(read.listed(), read.others()));
        return new Draft(
                read.draft().getId(),
                Objects.requireNonNull(read.draft().getVersion()),
                read.draft().getState(),
                read.pages(),
                read.draft().getBuiltAt(),
                read.content().items(),
                read.content().parts(),
                read.content().suggestedId(),
                read.content().missing(),
                read.content().aiReadings(),
                likelyMatches,
                read.rejectedBefore(),
                decision(read.draft()));
    }

    private static Draft.@Nullable Decision decision(DraftEntity draft) {
        String decidedBy = draft.getDecidedBy();
        Instant decidedAt = draft.getDecidedAt();
        return decidedBy == null || decidedAt == null
                ? null
                : new Draft.Decision(decidedBy, decidedAt, draft.getSchemeId(), draft.getRejectionReason());
    }

    // Once for each draft, with the first of its pages that is the same as one of these. The addresses are compared
    // here
    // and not in the database, so that the same page is the same everywhere.
    private List<RejectedBefore> rejectedBefore(List<Draft.Page> pages) {
        Set<String> keys = pages.stream()
                .flatMap(page -> SameScheme.pageKey(page.address()).stream())
                .collect(Collectors.toSet());
        var found = new LinkedHashMap<UUID, RejectedBefore>();
        checks.findPagesOfDecidedDrafts(DraftState.REJECTED.code(), CheckState.READY_FOR_REVIEW.code()).stream()
                .filter(rejected -> SameScheme.pageKey(rejected.address())
                        .filter(keys::contains)
                        .isPresent())
                .forEach(rejected -> found.putIfAbsent(rejected.draftId(), rejected));
        return found.values().stream().limit(RejectedBefore.MOST).toList();
    }

    // A draft as read, and the other drafts waiting for review if it is waiting too.
    private record Read(
            DraftEntity draft,
            DraftContent content,
            List<Draft.Page> pages,
            @Nullable List<Other> others,
            @Nullable List<RejectedBefore> rejectedBefore) {

        Listed listed() {
            return DraftService.listed(
                    content, pages.stream().map(Draft.Page::address).toList());
        }
    }

    private record Other(UUID id, Listed listed, List<String> addresses) {}

    // The other drafts that are not published yet, oldest first, with their pages in one query. One that is being
    // published
    // may not be on the published list.
    private List<Other> othersNotPublished(UUID draftId) {
        List<DraftEntity> waiting = drafts
                .findByStateInOrderByCreatedAtAscIdAsc(
                        List.of(DraftState.WAITING_FOR_REVIEW.code(), DraftState.BEING_PUBLISHED.code()))
                .stream()
                .filter(other -> !other.getId().equals(draftId))
                .toList();
        if (waiting.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<String>> addresses = new HashMap<>();
        for (DraftPageAddress page : checks.findPageAddressesOfDrafts(
                waiting.stream().map(DraftEntity::getId).toList(), CheckState.READY_FOR_REVIEW.code())) {
            addresses.computeIfAbsent(page.draftId(), _ -> new ArrayList<>()).add(page.address());
        }
        return waiting.stream()
                .map(other -> {
                    List<String> pages = addresses.getOrDefault(other.getId(), List.of());
                    return new Other(other.getId(), listed(content(other), pages), pages);
                })
                .toList();
    }

    private @Nullable List<PublishedScheme> publishedOrNull(UUID draftId) {
        try {
            return fundingData.published();
        } catch (FundingDataNotSetUpException e) {
            log.warn(
                    "The published list could not be read, so a draft is shown without it. Draft: {}, reason: {}",
                    draftId,
                    e.getMessage());
            return null;
        } catch (FundingDataNotAvailableException e) {
            log.warn(
                    "The published list could not be read, so a draft is shown without it. Draft: {}, reason: {}",
                    draftId,
                    e.getMessage(),
                    e);
            return null;
        }
    }

    private static List<LikelyMatches.Published> onPublishedList(Listed draft, List<PublishedScheme> published) {
        var found = new ArrayList<Found<LikelyMatches.Published>>();
        for (PublishedScheme scheme : published) {
            var listed = new Listed(
                    scheme.url() == null ? List.of() : List.of(scheme.url()),
                    List.of(scheme.name()),
                    List.of(scheme.provider()));
            SameScheme.compare(draft, listed)
                    .ifPresent(likeness -> found.add(new Found<>(
                            likeness,
                            scheme.name(),
                            scheme.id(),
                            new LikelyMatches.Published(
                                    scheme.id(), scheme.name(), scheme.provider(), scheme.url(), likeness.reason()))));
        }
        return mostAlike(found);
    }

    private static List<LikelyMatches.WaitingForReview> waitingForReview(Listed draft, List<Other> others) {
        var found = new ArrayList<Found<LikelyMatches.WaitingForReview>>();
        for (Other other : others) {
            SameScheme.compare(draft, other.listed()).ifPresent(likeness -> {
                String name = other.listed().names().isEmpty()
                        ? null
                        : other.listed().names().getFirst();
                String provider = other.listed().providers().isEmpty()
                        ? null
                        : other.listed().providers().getFirst();
                found.add(new Found<>(
                        likeness,
                        Objects.requireNonNullElse(name, ""),
                        other.id().toString(),
                        new LikelyMatches.WaitingForReview(
                                other.id(), name, provider, other.addresses(), likeness.reason())));
            });
        }
        return mostAlike(found);
    }

    private record Found<T>(SameScheme.Likeness likeness, String name, String id, T match) {}

    // The strongest reason first, then the most alike names, then by name and identifier so that the order is always
    // the same.
    private static <T> List<T> mostAlike(List<Found<T>> found) {
        return found.stream()
                .sorted(Comparator.<Found<T>, MatchReason>comparing(
                                one -> one.likeness().reason())
                        .thenComparing(one -> one.likeness().score(), Comparator.reverseOrder())
                        .thenComparing(Found::name)
                        .thenComparing(Found::id))
                .limit(LikelyMatches.MOST)
                .map(Found::match)
                .toList();
    }

    // What a draft says of itself: its pages and the page it gives as its own, and its names and providers.
    private static Listed listed(DraftContent content, List<String> pages) {
        var addresses = new ArrayList<String>(pages);
        addresses.addAll(texts(content.items().get("url")));
        return new Listed(
                addresses,
                texts(content.items().get("name")),
                texts(content.items().get("provider")));
    }

    // A person's correction if there is one, or else every value the pages give, in words.
    private static List<String> texts(DraftContent.@Nullable Item item) {
        if (item == null) {
            return List.of();
        }
        if (item.answered()) {
            JsonNode corrected = item.correction();
            return corrected != null && corrected.isString() ? List.of(corrected.asString()) : List.of();
        }
        return item.values().stream()
                .map(found -> found.value() != null && found.value().isString()
                        ? found.value().asString()
                        : found.asRead())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private List<Draft.Page> pagesOfDraft(UUID draftId) {
        return checks.findPagesOfDraft(draftId, CheckState.READY_FOR_REVIEW.code());
    }

    /**
     * Keeps everything a person has answered so far, in place of any earlier answers, and builds the draft again with
     * them. A review can then be left and picked up again, by them or by someone else.
     *
     * @param version the version of the draft the person was looking at
     * @param answers each answer under the data item's name in the funding data API. A node that holds null leaves it
     *     blank on purpose
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws DraftNotChangedException if the draft has changed since, or is not waiting for review
     * @throws AnswersNotAcceptedException if an answer is not for a data item the API has, or is not of its kind
     */
    public void answer(UUID id, int version, Map<String, JsonNode> answers) {
        if (!drafts.existsById(id)) {
            throw new DraftNotFoundException(id);
        }
        FundingData data = fundingData.readWhileSomeoneWaits();
        answers.forEach((name, answer) -> {
            Property property = data.format().properties().get(name);
            if (property == null) {
                throw new AnswersNotAcceptedException("There is an answer for something that is not a data item");
            }
            if (!isOfKind(property.kind(), answer)) {
                throw new AnswersNotAcceptedException(
                        "The answer for %s is not the kind of value it takes".formatted(name));
            }
        });
        try {
            transaction.executeWithoutResult(_ -> {
                DraftEntity draft = drafts.findById(id).orElseThrow(() -> new DraftNotFoundException(id));
                if (draft.getState() != DraftState.WAITING_FOR_REVIEW) {
                    throw DraftNotChangedException.notWaiting();
                }
                if (!Objects.equals(version, draft.getVersion())) {
                    throw DraftNotChangedException.changedSince();
                }
                build(draft, data, answers);
            });
        } catch (ObjectOptimisticLockingFailureException e) {
            // It changed while the answers were being saved. They were given for the draft as it was.
            throw DraftNotChangedException.changedSince();
        }
    }

    // The API checks every rule when a scheme is published. This keeps out what could not be shown again, and an empty
    // value, as a blank left on purpose is always null.
    private static boolean isOfKind(SchemeFormat.Kind kind, JsonNode answer) {
        return answer.isNull()
                || switch (kind) {
                    case TEXT, ADDRESS, DATE ->
                        answer.isString() && !answer.asString().isBlank();
                    case WHOLE_NUMBER -> answer.isIntegralNumber();
                    case YES_OR_NO -> answer.isBoolean();
                    case LIST -> answer.isArray() && !answer.isEmpty();
                    case AREAS -> answer.isObject() && !answer.isEmpty();
                    case AMOUNT ->
                        answer.isObject()
                                && !answer.isEmpty()
                                && answer.valueStream().allMatch(end -> end.isNull() || end.isIntegralNumber());
                    case OTHER -> true;
                };
    }

    private void build(DraftEntity draft, FundingData data) {
        build(
                draft,
                data,
                draft.getContent().equals("{}") ? Map.of() : content(draft).answers());
    }

    // The answers are kept, and everything else is read afresh.
    private void build(DraftEntity draft, FundingData data, Map<String, JsonNode> answers) {
        List<CheckEntity> pages = pagesOf(draft.getId());
        Map<UUID, PageFetchEntity> fetched =
                fetches
                        .findAllById(pages.stream()
                                .map(CheckEntity::getPageFetchId)
                                .filter(Objects::nonNull)
                                .toList())
                        .stream()
                        .collect(Collectors.toMap(PageFetchEntity::getId, Function.identity()));
        Map<UUID, DraftBuilder.AiRead> readByAi = aiReadings.savedFor(fetched.values(), data);
        var read = new ArrayList<DraftBuilder.Page>();
        for (CheckEntity check : pages) {
            PageFetchEntity fetch = fetched.get(check.getPageFetchId());
            if (fetch == null) {
                // The draft was deleted after its checks were read, and its pages with it.
                throw new ObjectOptimisticLockingFailureException(DraftEntity.class, draft.getId());
            }
            String copy = fetch.getCopy();
            if (copy == null) {
                // A draft's copies are never removed, so this would be a fault in the validator.
                throw new IllegalStateException("A page of a draft has no copy. Check: " + check.getId());
            }
            String address = Objects.requireNonNullElse(fetch.getFinalAddress(), fetch.getRequestedAddress());
            read.add(new DraftBuilder.Page(
                    address, SchemeReader.read(copy, address, fetch.getFetchedAt()), readByAi.get(fetch.getId())));
        }
        draft.built(jsonMapper.writeValueAsString(DraftBuilder.build(data, read, answers)), now());
        drafts.saveAndFlush(draft);
    }

    private List<CheckEntity> pagesOf(UUID draftId) {
        return checks.findByDraftIdAndStateOrderByFinishedAtAscIdAsc(draftId, CheckState.READY_FOR_REVIEW.code());
    }

    // A draft that changed meanwhile is read afresh and built once more. A check that changed is not: another run of
    // the worker has taken it over.
    private static <T> T onceMoreIfDraftChanged(Supplier<@Nullable T> work) {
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
