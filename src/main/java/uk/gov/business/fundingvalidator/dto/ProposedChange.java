package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent;
import uk.gov.business.fundingvalidator.constants.ProposedChangeReason;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;

@Schema(
        description = "A change to a published scheme for a person to decide about, because its page has "
                + "changed, its page has gone or its closing date has passed. The last two are reasons to close it")
public record ProposedChange(
        @Schema(requiredMode = REQUIRED) UUID id,

        @Schema(description = "Goes up with every change. Send it back with a decision.", requiredMode = REQUIRED)
        int version,

        @Schema(
                description = "`waiting-for-review`: it is updated if the page changes again. `approved`: a person has "
                        + "approved it, and the scheme is changed. `rejected`: a person has decided against it. "
                        + "`withdrawn`: the reason for it no longer applied before anyone decided. The last three are "
                        + "final.",
                requiredMode = REQUIRED)
        ProposedChangeState state,

        @Schema(description = "The scheme's ID in the funding data API.", requiredMode = REQUIRED)
        String schemeId,

        @Schema(description = "The scheme's name when the change was found.", requiredMode = REQUIRED)
        String schemeName,

        @Schema(description = "The scheme's page.", requiredMode = REQUIRED)
        String address,

        @Schema(
                description = "Why there is something to decide. There is always at least one.",
                requiredMode = REQUIRED)
        List<ProposedChangeReason> reasons,

        @Schema(
                description = "The closing date that is published for the scheme, for `closing-date-passed`. Otherwise "
                        + "null.")
        @Nullable LocalDate closingDatePassed,

        @Schema(description = "How it is known that the page has gone, for `page-gone`. Otherwise null.") @Nullable PageGone pageGone,

        @Schema(
                description = "What the page said the last time it was read, for a proposal that is waiting for review "
                        + "and has a reason to close the scheme. Null otherwise, or if it was never read.")
        @Nullable LastRead lastRead,

        @Schema(description = "When the first reason was found.", requiredMode = REQUIRED)
        Instant foundAt,

        @Schema(
                description = "When it was last updated, as there can be another reason, or the page can change again.",
                requiredMode = REQUIRED)
        Instant updatedAt,

        @Schema(
                description =
                        "The data items that code reads differently from before and that differ from what is "
                                + "published, under their names in the funding data API. Empty if only other words of the page "
                                + "have changed, or without the reason `page-changed`. Null once it has ended and the copies of the page have been removed.")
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

    @Schema(name = "ProposedChangePageGone", description = "How it is known that a page has gone")
    public record PageGone(
            @Schema(
                    description =
                            "Whether the site sends the reader to its home page. If not, it says that there is no "
                                    + "such page.",
                    requiredMode = REQUIRED)
            boolean sentToHomePage,

            @Schema(
                    description =
                            "When it was found to have gone. It is not updated each time the page is looked for again.",
                    requiredMode = REQUIRED)
            Instant foundAt) {}

    @Schema(name = "ProposedChangeLastRead", description = "What a page said the last time it was read")
    public record LastRead(
            @Schema(requiredMode = REQUIRED) Instant readAt,

            @Schema(
                    description = "The first lines of the page. They are the words of an outside page, so show them as "
                            + "plain text only. Null if the copy has been removed.")
            @Nullable List<String> lines) {}

    @Schema(name = "ProposedChangeDecision", description = "A person's decision about a proposed change")
    public record Decision(
            @Schema(description = "The short reference of the person who decided.", requiredMode = REQUIRED)
            String decidedBy,

            @Schema(requiredMode = REQUIRED) Instant decidedAt,

            @Schema(description = "Why it was rejected. Null if it was approved.") @Nullable String reason) {}
}
