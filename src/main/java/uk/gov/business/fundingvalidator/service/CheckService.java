package uk.gov.business.fundingvalidator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.CheckList;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.page.AddressNotAllowedException;
import uk.gov.business.fundingvalidator.page.PageAddress;

/** Takes requests for checks, and says how they are getting on. {@link CheckWorker} does the work. */
@Service
@Transactional(readOnly = true)
public class CheckService {

    /** The most checks one person can ask for in an hour. It stops a mistake from keeping the validator busy. */
    public static final int MOST_IN_AN_HOUR = 30;

    /** The most checks a list holds. */
    public static final int LONGEST_LIST = 100;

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
        return repository.findById(id).map(CheckService::toDto).orElseThrow(() -> new CheckNotFoundException(id));
    }

    public CheckList list() {
        return new CheckList(repository.findByOrderByRequestedAtDescIdDesc(Limit.of(LONGEST_LIST)).stream()
                .map(CheckService::toDto)
                .toList());
    }

    // The draft's pages, whether read or still to do, once it is known that more can be added.
    private List<CheckEntity> pagesOf(UUID draftId) {
        DraftEntity draft = drafts.findById(draftId).orElseThrow(() -> new DraftNotFoundException(draftId));
        if (draft.getState() != DraftState.WAITING_FOR_REVIEW) {
            throw new PageNotAddedException(
                    "The draft has been " + draft.getState().code() + ", so no page can be added");
        }
        if (draft.getTextRemovedAt() != null) {
            throw new PageNotAddedException(
                    "The text from the draft's pages has been removed, so it cannot be built again. Start a new draft");
        }
        if (repository.draftHasRemovedCopies(draftId)) {
            throw new PageNotAddedException(
                    "The copies of the draft's pages have been removed, so it cannot be built again. Start a new draft");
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

    private static Check toDto(CheckEntity check) {
        return new Check(
                check.getId(),
                check.getAddress(),
                check.getState(),
                check.getProblem(),
                check.getRequestedBy(),
                check.getRequestedAt(),
                check.getFinishedAt(),
                check.getDraftId());
    }
}
