package uk.gov.business.fundingvalidator.aireading;

/**
 * Reads the text of one page and says what it gives for a few data items, in a set format. There are three: one that
 * is switched off, a made-up one that calls nothing, and one that asks an AI model, which is not built yet.
 */
public interface AiReader {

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
     * @throws RuntimeException if the page could not be read. The draft is then built from what code read alone
     */
    AiAnswer read(AiRequest request);
}
