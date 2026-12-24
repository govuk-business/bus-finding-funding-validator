package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.draft.DraftContent;

@Schema(description = "A scheme read from one or more pages, in the funding data API's format, for a person to review")
public record Draft(
        @Schema(requiredMode = REQUIRED) UUID id,

        @Schema(
                description =
                        "Goes up with every change to the draft. Send it back with a person's answers or decision.",
                requiredMode = REQUIRED)
        int version,

        @Schema(
                description = "`waiting-for-review`: pages can be added, and it is built again when they are read "
                        + "again. `being-published`: a person has approved it, and the funding data API is "
                        + "not yet known to have the scheme. Nothing about it can change. `approved`, which is "
                        + "published, and `rejected` are final.",
                requiredMode = REQUIRED)
        DraftState state,

        @Schema(description = "The pages it was read from, in the order they were added.", requiredMode = REQUIRED)
        List<Page> pages,

        @Schema(description = "When it was last built from its pages.", requiredMode = REQUIRED)
        Instant builtAt,

        @Schema(
                description = "Every data item the funding data API has for a scheme, under its name in the API. "
                        + "`mark` is `clear`, `unclear`, `page-does-not-say` or `for-person-to-decide`. A value "
                        + "whose evidence has `readBy` of `ai` was suggested by the AI reader. It is never the "
                        + "value of a data item that is clear, and a person must answer for it.",
                requiredMode = REQUIRED)
        Map<String, DraftContent.Item> items,

        @Schema(
                description = "Parts of the pages for a person to read, for the data items that need judgement.",
                requiredMode = REQUIRED)
        List<DraftContent.Part> parts,

        @Schema(description = "An identifier made from the provider and the name. The person can change it.") @Nullable String suggestedId,

        @Schema(
                description =
                        "The data items a scheme must have before it can be published, and that have no value yet.",
                requiredMode = REQUIRED)
        List<String> missing,

        @Schema(
                description = "What came of the AI reader reading each page, in the order the pages were added. "
                        + "It is left out unless the AI reader was asked to read a page of the draft, so it is never "
                        + "there while the AI reader is switched off.")
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        List<DraftContent.AiReading> aiReadings,

        @Schema(description = "Schemes that may be the same, for a person to check. Null once a person has decided.")
        @Nullable LikelyMatches likelyMatches,

        @Schema(
                description = "Earlier drafts that were rejected and were read from one of the same pages, the latest "
                        + "first, and at most " + RejectedBefore.MOST + ". Null once a person has decided.")
        @Nullable List<RejectedBefore> rejectedBefore,

        @Schema(description = "What a person decided. Null while the draft is waiting for review.") @Nullable Decision decision) {

    public Draft {
        // It is left out of what is sent when there are none.
        aiReadings = aiReadings == null ? List.of() : aiReadings;
    }

    /**
     * @param schemeId only if it was approved
     * @param reason only if it was rejected
     */
    @Schema(description = "What a person decided about a draft. The draft's `state` says which it was")
    public record Decision(
            @Schema(description = "The short reference of the person who decided.", requiredMode = REQUIRED)
            String decidedBy,

            @Schema(requiredMode = REQUIRED) Instant decidedAt,

            @Schema(description = "The scheme's ID in the funding data API. Only if the draft was approved.") @Nullable String schemeId,

            @Schema(description = "Why it was rejected. Only if it was.") @Nullable String reason) {}

    /** @param checkId the check that read it */
    @Schema(description = "A page a draft was read from")
    public record Page(
            @Schema(requiredMode = REQUIRED) UUID checkId,
            @Schema(requiredMode = REQUIRED) String address,
            @Schema(requiredMode = REQUIRED) Instant fetchedAt) {}
}
