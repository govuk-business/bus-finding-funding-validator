package uk.gov.business.fundingvalidator.aireading;

import uk.gov.business.fundingvalidator.constants.AiOutcome;

/**
 * The AI reader was asked to read a page and there is no reply to use. The draft is then built from what code read
 * alone. Its message is written to be logged, so it never has any words of the page or of a reply.
 */
public final class AiNotReadException extends RuntimeException {

    private final AiOutcome why;
    private final long costMicrodollars;

    /**
     * @param why any outcome but {@link AiOutcome#READ}
     * @param costMicrodollars what the call cost, or the most it could have if that is not known
     */
    public AiNotReadException(AiOutcome why, String message, long costMicrodollars) {
        super(message);
        this.why = why;
        this.costMicrodollars = costMicrodollars;
    }

    public AiOutcome why() {
        return why;
    }

    public long costMicrodollars() {
        return costMicrodollars;
    }
}
