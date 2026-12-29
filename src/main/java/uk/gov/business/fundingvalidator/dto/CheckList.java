package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One page of a list of checks, newest first")
public record CheckList(
        @Schema(description = "The checks on this page. Empty if the page is after the last.", requiredMode = REQUIRED)
        List<Check> checks,

        @Schema(description = "How many checks there are on all the pages.", example = "60", requiredMode = REQUIRED)
        long total,

        @Schema(
                description = "How many pages there are. 0 if there are no checks.",
                example = "3",
                requiredMode = REQUIRED)
        int pages) {}
