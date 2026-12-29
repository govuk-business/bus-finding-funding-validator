package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One page of a list of checks, grouped by draft. The group last asked for a check is first")
public record CheckGroupList(
        @Schema(description = "The groups on this page. Empty if the page is after the last.", requiredMode = REQUIRED)
        List<CheckGroup> groups,

        @Schema(description = "How many groups there are on all the pages.", example = "60", requiredMode = REQUIRED)
        long total,

        @Schema(
                description = "How many pages there are. 0 if there are no groups.",
                example = "3",
                requiredMode = REQUIRED)
        int pages) {}
