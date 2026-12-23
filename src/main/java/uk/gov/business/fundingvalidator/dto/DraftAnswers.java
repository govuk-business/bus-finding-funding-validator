package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

@Schema(
        description =
                "Everything a person has answered about a draft so far. It takes the place of any earlier answers")
public record DraftAnswers(
        @Schema(
                description =
                        "The `version` of the draft that the person was looking at. If the draft has changed since, "
                                + "nothing is saved.",
                requiredMode = REQUIRED)
        Integer version,

        @Schema(
                description = "Each answer, in the funding data API's format, under the data item's name in the API. "
                        + "`null` leaves it blank on purpose, such as a scheme with no deadline. In an amount, a `min` "
                        + "or `max` of `null` is no limit at that end. Leave out a data item that has no answer yet.",
                example = "{\"closesOn\": null, \"amount\": {\"min\": 1000, \"max\": null}, \"type\": \"grant\"}",
                requiredMode = REQUIRED)
        Map<String, JsonNode> answers) {

    // Without both, the body cannot be read. No answers at all is an empty list of them, never a missing one, as they
    // take the place of any earlier answers.
    public DraftAnswers {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(answers, "answers");
    }
}
