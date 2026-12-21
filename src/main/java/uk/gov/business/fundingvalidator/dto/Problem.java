package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;

@Schema(description = "An error, in the format set out in RFC 9457.")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Problem(
        @Schema(example = "about:blank", requiredMode = REQUIRED)
        String type,

        @Schema(description = "A short summary of the problem", example = "Token required", requiredMode = REQUIRED)
        String title,

        @Schema(description = "The HTTP status code", example = "401", requiredMode = REQUIRED)
        int status,

        @Schema(description = "More about this occurrence of the problem") @Nullable String detail) {

    // RFC 9457's value for a problem that has no page of its own describing it.
    private static final String NO_TYPE = "about:blank";

    public Problem(HttpStatus status, String title, @Nullable String detail) {
        this(NO_TYPE, title, status.value(), detail);
    }

    public Problem(HttpStatus status, String title) {
        this(status, title, null);
    }
}
