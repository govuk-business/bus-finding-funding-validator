package uk.gov.business.fundingvalidator.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.jpa.DraftEntity;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;

/**
 * Records what a person decides about a draft. The validator never publishes a scheme: the Funding admin does that, and
 * says here what came of it.
 *
 * <p>An approval is recorded in two steps, so that one draft cannot become two schemes. The first is before the scheme is
 * published. It fixes the scheme's ID, and nothing about the draft can change after it. If it is not known whether the
 * scheme was published, for example because the answer never came, it can only be sent again with the same ID, and the
 * funding data API takes an ID once. The second step is when the scheme is known to be published, or known not to be.
 */
@Service
public class DraftDecisionService {

    /** The longest reason for rejecting a draft, in characters. */
    public static final int LONGEST_REASON = 500;

    // Far longer than the funding data API takes. Its rules for an ID are checked there, when the scheme is published.
    private static final int LONGEST_SCHEME_ID = 500;

    // The index in the database.
    private static final String ONE_DRAFT_FOR_A_SCHEME = "drafts_by_scheme";

    private static final Logger log = LoggerFactory.getLogger(DraftDecisionService.class);

    private final DraftRepository drafts;
    private final TransactionTemplate transaction;

    public DraftDecisionService(DraftRepository drafts, TransactionTemplate transaction) {
        this.drafts = drafts;
        this.transaction = transaction;
    }

    /**
     * Records that a person has approved a draft, before it is published. Whether everything has an answer is for the
     * Funding admin to check, as it shows the person what is missing.
     *
     * @param version the version of the draft the person approved
     * @return the draft's version now, which says which approval this is
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws DraftNotChangedException if the draft has changed since, or is not waiting for review
     * @throws DecisionNotAcceptedException if there is no ID, or it is another draft's
     */
    public int approve(UUID id, int version, String schemeId, RequestedBy decidedBy) {
        if (schemeId.isBlank() || schemeId.length() > LONGEST_SCHEME_ID) {
            throw new DecisionNotAcceptedException(
                    "Give the ID to publish the scheme with, of at most " + LONGEST_SCHEME_ID + " characters");
        }
        int approved;
        try {
            approved = change(id, draft -> {
                checkWaiting(draft, version);
                // The database refuses it too. Looking first keeps an ordinary mistake out of the log of errors.
                if (drafts.existsBySchemeId(schemeId)) {
                    throw alreadyUsed();
                }
                draft.approve(schemeId, decidedBy, now());
                return drafts.saveAndFlush(draft).getVersion();
            });
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException refused
                    && ONE_DRAFT_FOR_A_SCHEME.equals(refused.getConstraintName())) {
                // Another draft was approved with the same ID at the same moment.
                throw alreadyUsed();
            }
            throw e;
        }
        log.info("A draft was approved, and is being published. Draft: {}", id);
        return approved;
    }

    /**
     * Records that the funding data API has the scheme. Saying so again changes nothing.
     *
     * @param version the draft's version since it was approved
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws DraftNotChangedException if the draft is not being published, or has been approved again since
     */
    public void published(UUID id, int version) {
        boolean first;
        try {
            first = recordPublished(id, version);
        } catch (DraftNotChangedException e) {
            // Two people may have finished publishing at the same moment. The other has recorded it by now.
            first = recordPublished(id, version);
        }
        if (first) {
            log.info("A draft was published. Draft: {}", id);
        }
    }

    // Whether this is what recorded it.
    private boolean recordPublished(UUID id, int version) {
        return change(id, draft -> {
            if (draft.getState() == DraftState.APPROVED) {
                return false;
            }
            checkBeingPublished(draft, version);
            draft.published();
            drafts.saveAndFlush(draft);
            return true;
        });
    }

    /**
     * Records that the funding data API refused the scheme, so that the draft can be changed. The approval is forgotten.
     *
     * @param version the draft's version since it was approved. A message about an earlier approval that arrives late must
     *     not undo this one, because its scheme may be published by now
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws DraftNotChangedException if the draft is not being published, or has been approved again since
     */
    public void notPublished(UUID id, int version) {
        change(id, draft -> {
            checkBeingPublished(draft, version);
            draft.notPublished();
            return drafts.saveAndFlush(draft);
        });
        log.info("A draft was not published, and is waiting for review again. Draft: {}", id);
    }

    /**
     * Records that a person has rejected a draft, and why.
     *
     * @param version the version of the draft the person rejected
     * @throws DraftNotFoundException if there is no draft with this identifier
     * @throws DraftNotChangedException if the draft has changed since, or is not waiting for review
     * @throws DecisionNotAcceptedException if there is no reason, or it is too long
     */
    public void reject(UUID id, int version, String reason, RequestedBy decidedBy) {
        String why = reason.strip();
        if (why.isEmpty() || why.length() > LONGEST_REASON) {
            throw new DecisionNotAcceptedException(
                    "Give a reason for rejecting the draft, of at most " + LONGEST_REASON + " characters");
        }
        change(id, draft -> {
            checkWaiting(draft, version);
            draft.reject(why, decidedBy, now());
            return drafts.saveAndFlush(draft);
        });
        log.info("A draft was rejected. Draft: {}", id);
    }

    private <T> T change(UUID id, Function<DraftEntity, T> change) {
        try {
            return Objects.requireNonNull(transaction.execute(
                    _ -> change.apply(drafts.findById(id).orElseThrow(() -> new DraftNotFoundException(id)))));
        } catch (ObjectOptimisticLockingFailureException e) {
            throw DraftNotChangedException.changedSince();
        }
    }

    private static void checkWaiting(DraftEntity draft, int version) {
        if (draft.getState() != DraftState.WAITING_FOR_REVIEW) {
            throw DraftNotChangedException.notWaiting();
        }
        if (!Objects.equals(version, draft.getVersion())) {
            throw DraftNotChangedException.changedSince();
        }
    }

    private static void checkBeingPublished(DraftEntity draft, int version) {
        if (draft.getState() != DraftState.BEING_PUBLISHED) {
            throw new DraftNotChangedException("The draft is not being published");
        }
        if (!Objects.equals(version, draft.getVersion())) {
            throw new DraftNotChangedException("The draft has been approved again since");
        }
    }

    private static DecisionNotAcceptedException alreadyUsed() {
        return new DecisionNotAcceptedException("Another draft has been approved with this ID. Choose another ID");
    }

    // The database holds a time less exactly than Java does.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
