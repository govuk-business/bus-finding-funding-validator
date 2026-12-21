package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** How a check is getting on. */
public enum CheckState {
    WAITING("waiting"),
    BEING_CHECKED("being-checked"),
    /** The page has been read. There is no draft to review until FF-254. */
    READY_FOR_REVIEW("ready-for-review"),
    COULD_NOT_BE_CHECKED("could-not-be-checked");

    private final String code;

    CheckState(String code) {
        this.code = code;
    }

    /** The state as the database and the specification have it. */
    @JsonValue
    public String code() {
        return code;
    }

    public static CheckState of(String code) {
        return Arrays.stream(values())
                .filter(state -> state.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no state " + code));
    }
}
