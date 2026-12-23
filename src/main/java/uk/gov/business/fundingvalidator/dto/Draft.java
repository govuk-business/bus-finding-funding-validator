package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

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
                description = "Goes up with every change to the draft. Send it back with a person's answers.",
                requiredMode = REQUIRED)
        int version,

        @Schema(
                description = "`waiting-for-review`: pages can be added, and it is built again when they are read "
                        + "again. `approved` and `rejected` are final.",
                requiredMode = REQUIRED)
        DraftState state,

        @Schema(description = "The pages it was read from, in the order they were added.", requiredMode = REQUIRED)
        List<Page> pages,

        @Schema(description = "When it was last built from its pages.", requiredMode = REQUIRED)
        Instant builtAt,

        @Schema(
                description = "Every data item the funding data API has for a scheme, under its name in the API. "
                        + "`mark` is `clear`, `unclear`, `page-does-not-say` or `for-person-to-decide`.",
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
                description = "Schemes that may be the same, for a person to check. Null once the draft has been "
                        + "approved or rejected.")
        @Nullable LikelyMatches likelyMatches) {

    /** @param checkId the check that read it */
    @Schema(description = "A page a draft was read from")
    public record Page(
            @Schema(requiredMode = REQUIRED) UUID checkId,
            @Schema(requiredMode = REQUIRED) String address,
            @Schema(requiredMode = REQUIRED) Instant fetchedAt) {}
}
