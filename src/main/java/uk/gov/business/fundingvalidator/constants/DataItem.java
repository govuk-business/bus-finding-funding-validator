package uk.gov.business.fundingvalidator.constants;

import java.util.Arrays;
import java.util.Optional;

/**
 * The data items of a scheme that the reading rules deal with, under their names in the funding data API. It is not the
 * full list of a scheme's data items, which only the API holds.
 */
public enum DataItem {
    NAME("name"),
    TYPE("type"),
    PROVIDER("provider"),
    SUMMARY("summary"),
    URL("url"),
    APPLICATION_URL("applicationUrl"),
    WHO_CAN_APPLY("whoCanApply"),
    STATUS("status"),
    AREAS("areas"),
    AMOUNT("amount"),
    CLOSES_ON("closesOn"),
    DECISION_TIME("decisionTime"),
    INTEREST_RATE("interestRate"),
    REPAYMENT_TERM("repaymentTerm"),
    FEES("fees"),

    // To leave one of these out of a scheme means that it is open to all, so code never decides them.
    SECTORS("sectors", true),
    PURPOSES("purposes", true),
    BUSINESS_STAGES("businessStages", true),
    LEGAL_STRUCTURES("legalStructures", true),
    SPEND_TYPES("spendTypes", true),
    ELIGIBILITY("eligibility", true);

    private final String apiName;
    private final boolean needsJudgement;

    DataItem(String apiName) {
        this(apiName, false);
    }

    DataItem(String apiName, boolean needsJudgement) {
        this.apiName = apiName;
        this.needsJudgement = needsJudgement;
    }

    /** The data item with this name in the funding data API, if the reading rules deal with it. */
    public static Optional<DataItem> named(String apiName) {
        return Arrays.stream(values())
                .filter(item -> item.apiName.equals(apiName))
                .findFirst();
    }

    public String apiName() {
        return apiName;
    }

    public boolean needsJudgement() {
        return needsJudgement;
    }
}
