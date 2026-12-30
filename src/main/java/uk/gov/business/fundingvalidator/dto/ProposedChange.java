package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;

@Schema(description = "A change to a published scheme for a person to decide about, because its page has changed")
public record ProposedChange(
        @Schema(requiredMode = REQUIRED) UUID id,

        @Schema(description = "Goes up with every change. Send it back with a decision.", requiredMode = REQUIRED)
        int version,

        @Schema(
                description = "`waiting-for-review`: it is updated if the page changes again. `approved`: a person has "
                        + "approved it, and the scheme is changed. `rejected`: a person has decided against it. "
                        + "`withdrawn`: the page went back to what it said before anyone decided. The last three are "
                        + "final.",
                requiredMode = REQUIRED)
        ProposedChangeState state,

        @Schema(description = "The scheme's ID in the funding data API.", requiredMode = REQUIRED)
        String schemeId,

        @Schema(description = "The scheme's name when the change was found.", requiredMode = REQUIRED)
        String schemeName,

        @Schema(description = "The page that changed.", requiredMode = REQUIRED)
        String address,

        @Schema(description = "When the page was first found to have changed.", requiredMode = REQUIRED)
        Instant foundAt,

        @Schema(description = "When it was last updated, as the page can change again.", requiredMode = REQUIRED)
        Instant updatedAt,

        @Schema(
                description = "The data items that code reads differently from before and that differ from what is "
                        + "published, under their names in the funding data API. Empty if only other words of the page "
                        + "have changed. Null once it has ended and the copies of the page have been removed.")
        @Nullable Map<String, ProposedChangeContent.Item> items,

        @Schema(
                description = "The lines that are no longer on the page. They are the words of an outside page, so "
                        + "show them as plain text only. Null when `items` is.")
        @Nullable List<String> linesRemoved,

        @Schema(description = "The lines that were not on the page before. The same applies to them.") @Nullable List<String> linesAdded,

        @Schema(
                description =
                        "Whether the scheme has been changed or removed in the funding data API since this was "
                                + "found, so what it says is published may be wrong. Null if the API could not be read, or if this is no longer waiting for review.")
        @Nullable Boolean outOfDate,

        @Schema(description = "What a person decided. Null until they have, and if it was withdrawn.") @Nullable Decision decision) {

    @Schema(name = "ProposedChangeDecision", description = "A person's decision about a proposed change")
    public record Decision(
            @Schema(description = "The short reference of the person who decided.", requiredMode = REQUIRED)
            String decidedBy,

            @Schema(requiredMode = REQUIRED) Instant decidedAt,

            @Schema(description = "Why it was rejected. Null if it was approved.") @Nullable String reason) {}
}
