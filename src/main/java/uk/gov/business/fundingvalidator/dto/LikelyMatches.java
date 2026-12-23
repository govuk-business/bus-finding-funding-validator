package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.MatchReason;

/**
 * Schemes that may be the same as a draft waiting for review, for a person to check. Nothing is joined or dropped
 * without a person deciding. Worked out each time the draft is read, as the published list and the other drafts
 * change.
 *
 * @param published on the funding data API's published list, or null if it could not be read
 * @param waitingForReview other drafts waiting for review or being published
 */
@Schema(
        description = "Schemes that may be the same as the draft's, for a person to check. Each list has the most "
                + "alike first, and at most " + LikelyMatches.MOST + ". `reason` is `same-address`, "
                + "`same-provider-and-similar-name` or `similar-name`.")
public record LikelyMatches(
        @Schema(description = "On the funding data API's published list. Null if the list could not be read.") @Nullable List<Published> published,

        @Schema(
                description = "Other drafts that are waiting for review, or approved and being published.",
                requiredMode = REQUIRED)
        List<WaitingForReview> waitingForReview) {

    /** The most in each list. */
    public static final int MOST = 10;

    /** @param url the scheme's own page, if it has one */
    @Schema(description = "A published scheme that may be the same")
    public record Published(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String provider,
            @Nullable String url,
            @Schema(requiredMode = REQUIRED) MatchReason reason) {}

    /**
     * @param name what its pages give as the name, if anything
     * @param provider what its pages give as the provider, if anything
     * @param addresses the pages it was read from
     */
    @Schema(description = "Another draft, not published yet, that may be the same")
    public record WaitingForReview(
            @Schema(requiredMode = REQUIRED) UUID draftId,
            @Nullable String name,
            @Nullable String provider,
            @Schema(requiredMode = REQUIRED) List<String> addresses,
            @Schema(requiredMode = REQUIRED) MatchReason reason) {}
}
