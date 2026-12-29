package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.CheckGroup;
import uk.gov.business.fundingvalidator.dto.CheckGroupList;
import uk.gov.business.fundingvalidator.dto.CheckList;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.StateOfDraft;
import uk.gov.business.fundingvalidator.page.AddressNotAllowedException;
import uk.gov.business.fundingvalidator.page.PageAddress;

/**
 * Takes requests for checks, and says how they are getting on. {@link CheckWorker} does the work.
 *
 * <p>Whatever is read is read as it was at one moment. Otherwise a draft could be deleted after its checks were read and
 * before its state was.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CheckService {

    /** The most checks one person can ask for in an hour. It stops a mistake from keeping the validator busy. */
    public static final int MOST_IN_AN_HOUR = 30;

    /** The most checks on one page of the list. */
    public static final int PAGE_SIZE = 25;

    /** The last page that can be asked for. The database library counts no further. */
    public static final int LAST_PAGE = Integer.MAX_VALUE / PAGE_SIZE;

    private static final Duration HOUR = Duration.ofHours(1);

    private final CheckRepository repository;
    private final DraftRepository drafts;

    public CheckService(CheckRepository repository, DraftRepository drafts) {
        this.repository = repository;
        this.drafts = drafts;
    }

    /**
     * What came of asking for a check.
     *
     * @param isNew false if the address was already waiting or being checked, and this is that check
     */
    public record Requested(Check check, boolean isNew) {}

    /**
     * @param draftId the draft to add the page to, which must be waiting for review. Null to start a new draft
     */
    @Transactional
    public Requested request(String address, RequestedBy requestedBy, @Nullable UUID draftId) {
        String page = page(address);
        // One at a time, so that two requests at once cannot both be new, or both be the last that is allowed.
        repository.holdOtherChanges();
        if (draftId != null) {
            List<CheckEntity> pages = pagesOf(draftId);
            Optional<CheckEntity> same =
                    pages.stream().filter(one -> one.getAddress().equals(page)).findFirst();
            // It is not fetched again.
            if (same.isPresent()) {
                return new Requested(toDto(same.get()), false);
            }
            if (pages.size() >= DraftService.MOST_PAGES) {
                throw new PageNotAddedException(
                        "A draft can have at most " + DraftService.MOST_PAGES + " pages, and this one has that many");
            }
        }
        Optional<CheckEntity> current = repository.findByAddressAndFinishedAtIsNull(page);
        if (current.isPresent()) {
            if (!Objects.equals(current.get().getDraftId(), draftId)) {
                throw new PageNotAddedException(
                        "The page is already being checked for another draft. Ask again once that check has ended");
            }
            return new Requested(toDto(current.get()), false);
        }
        // The database holds a time less exactly than Java does. This way, every answer gives the same one.
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        refuseTooMany(requestedBy.person(), now);
        CheckEntity check = repository.save(new CheckEntity(
                page, requestedBy.person(), requestedBy.service(), requestedBy.tokenId(), now, draftId));
        return new Requested(toDto(check), true);
    }

    public Check get(UUID id) {
        return repository.findById(id).map(this::toDto).orElseThrow(() -> new CheckNotFoundException(id));
    }

    /**
     * @param search part of a page's address or of a draft's scheme name. Blank for every check
     * @param page which page of the list, from 1 to {@link #LAST_PAGE}
     */
    public CheckList list(String search, int page) {
        Page<CheckEntity> found = repository.search(search.strip(), PageRequest.of(page - 1, PAGE_SIZE));
        return new CheckList(toDtos(found.getContent()), found.getTotalElements(), found.getTotalPages());
    }

    /**
     * The same checks, with those for one draft together. A group is never split between two pages of the list.
     *
     * @param search part of the address of any of a group's pages, or of its scheme name. Blank for every group
     * @param page which page of the list, from 1 to {@link #LAST_PAGE}
     */
    public CheckGroupList listGroups(String search, int page) {
        Page<UUID> found = repository.searchGroups(search.strip(), PageRequest.of(page - 1, PAGE_SIZE));
        List<UUID> ids = found.getContent();
        Map<UUID, List<Check>> checks = ids.isEmpty()
                ? Map.of()
                : toDtos(repository.findByGroups(ids)).stream()
                        .collect(
                                Collectors.groupingBy(check -> check.draftId() == null ? check.id() : check.draftId()));
        List<CheckGroup> groups = ids.stream()
                .map(id -> group(Objects.requireNonNull(checks.get(id))))
                .toList();
        return new CheckGroupList(groups, found.getTotalElements(), found.getTotalPages());
    }

    private static CheckGroup group(List<Check> checks) {
        Check any = checks.getFirst();
        return new CheckGroup(any.draftId(), any.draftState(), any.schemeName(), checks);
    }

    // The draft's pages, whether read or still to do, once it is known that more can be added.
    private List<CheckEntity> pagesOf(UUID draftId) {
        DraftEntity draft = drafts.findById(draftId).orElseThrow(() -> new DraftNotFoundException(draftId));
        if (draft.getState() != DraftState.WAITING_FOR_REVIEW) {
            throw new PageNotAddedException("The draft is no longer waiting for review, so no page can be added");
        }
        return repository.findByDraftIdAndStateNot(draftId, CheckState.COULD_NOT_BE_CHECKED.code());
    }

    private static String page(String address) {
        if (address.isBlank()) {
            throw new AddressNotAcceptedException("Give the address of the page to check");
        }
        try {
            return PageAddress.of(address).toString();
        } catch (AddressNotAllowedException e) {
            throw new AddressNotAcceptedException(e.getMessage());
        }
    }

    private void refuseTooMany(String person, Instant now) {
        List<CheckEntity> latest =
                repository.findByRequestedByOrderByRequestedAtDesc(person, Limit.of(MOST_IN_AN_HOUR));
        if (latest.size() == MOST_IN_AN_HOUR) {
            // Once the earliest of these is an hour old, there is room for another.
            var wait = Duration.between(now, latest.getLast().getRequestedAt().plus(HOUR));
            if (wait.isPositive()) {
                throw new TooManyChecksException(MOST_IN_AN_HOUR, wait);
            }
        }
    }

    private Check toDto(CheckEntity check) {
        return toDtos(List.of(check)).getFirst();
    }

    // The drafts' states and names are read together, not one for each check.
    private List<Check> toDtos(List<CheckEntity> checks) {
        Set<UUID> draftIds = checks.stream()
                .flatMap(check -> Stream.ofNullable(check.getDraftId()))
                .collect(Collectors.toSet());
        Map<UUID, StateOfDraft> states = draftIds.isEmpty()
                ? Map.of()
                : drafts.findStates(draftIds).stream()
                        .collect(Collectors.toMap(StateOfDraft::draftId, Function.identity()));
        return checks.stream()
                .map(check -> {
                    UUID draftId = check.getDraftId();
                    // The database does not let a check name a draft that does not exist.
                    return toDto(check, draftId == null ? null : Objects.requireNonNull(states.get(draftId)));
                })
                .toList();
    }

    private static Check toDto(CheckEntity check, @Nullable StateOfDraft draft) {
        return new Check(
                check.getId(),
                check.getAddress(),
                check.getState(),
                check.getProblem(),
                check.getRequestedBy(),
                check.getRequestedAt(),
                check.getFinishedAt(),
                check.getDraftId(),
                draft == null ? null : DraftState.of(draft.state()),
                draft == null ? null : draft.schemeName());
    }
}
