package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

/** Which approval of a draft is being published. A draft can be approved again after the API has refused it. */
@Schema(description = "A draft that has been approved and is being published")
public record Publishing(
        @Schema(
                description =
                        "The draft's `version` since it was approved. It says which approval this is about, so that "
                                + "a message that arrives late cannot undo a later one.",
                requiredMode = REQUIRED)
        Integer version) {

    // Without it, the body cannot be read.
    public Publishing {
        Objects.requireNonNull(version, "version");
    }
}
