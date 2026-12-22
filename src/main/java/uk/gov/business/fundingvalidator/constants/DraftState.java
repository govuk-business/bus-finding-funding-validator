package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Where a draft has got to. */
public enum DraftState {
    /** It can still have pages added, and is built again when its pages are read again. */
    WAITING_FOR_REVIEW("waiting-for-review"),
    APPROVED("approved"),
    REJECTED("rejected");

    private final String code;

    DraftState(String code) {
        this.code = code;
    }

    /** The state as the database and the specification have it. */
    @JsonValue
    public String code() {
        return code;
    }

    public static DraftState of(String code) {
        return Arrays.stream(values())
                .filter(state -> state.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no state " + code));
    }
}
