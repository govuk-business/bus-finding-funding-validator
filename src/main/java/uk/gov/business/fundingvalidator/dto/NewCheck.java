package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "A page to check")
public record NewCheck(
        @Schema(
                description = "The address of the page. It must be a secure web address, which starts with `https://`.",
                example = "https://www.example.org/growth-grant",
                maxLength = 2048,
                requiredMode = REQUIRED)
        String address) {

    // The client may not have sent one, and that is refused in the same way as an empty one.
    public NewCheck {
        address = Objects.requireNonNullElse(address, "");
    }
}
