package uk.gov.business.fundingvalidator.aireading;

/**
 * Reads the text of one page and says what it gives for a few data items, in a set format. There are four: one that
 * is switched off, a made-up one that calls nothing, and one each for asking a model from Anthropic and from Google.
 */
public interface AiReader {

    /**
     * What its readings are saved under: the model it asks, or a name of its own. A draft only ever uses what was read
     * under the name of the reader that is set, so one model's suggestions are never taken for another's.
     */
    String name();

    /**
     * False for the one that is switched off. No page is then sent, nothing is saved, and a draft is built from what
     * code read alone, whatever was saved before.
     */
    default boolean switchedOn() {
        return true;
    }

    /**
     * It can take as long as a call to a model takes, so it is never called while a person waits or in a transaction.
     *
     * @return what it made of the page. What it gives is not checked yet: see {@link AiReplyCheck}
     * @throws AiNotReadException if the page could not be read. The draft is then built from what code read alone
     */
    AiAnswer read(AiRequest request);
}
