package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Where a proposed change to a published scheme has got to. */
public enum ProposedChangeState {
    /** It is updated if the page changes again or there is another reason. Nothing changes it after this. */
    WAITING_FOR_REVIEW("waiting-for-review"),
    /** A person has approved it, and the scheme is changed in the funding data API. */
    APPROVED("approved"),
    REJECTED("rejected"),
    /** The reason for it no longer applied before anyone decided. */
    WITHDRAWN("withdrawn");

    private final String code;

    ProposedChangeState(String code) {
        this.code = code;
    }

    /** The state as the database and the specification have it. */
    @JsonValue
    public String code() {
        return code;
    }

    public static ProposedChangeState of(String code) {
        return Arrays.stream(values())
                .filter(state -> state.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no state " + code));
    }
}
