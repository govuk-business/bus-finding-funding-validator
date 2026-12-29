package uk.gov.business.fundingvalidator.aireading;

/**
 * What the AI reader made of a page, with what is recorded about how it was read.
 *
 * @param reply what it said, not yet checked against the page
 * @param model what read the page
 * @param instructionsVersion which version of the instructions it was given
 * @param requestSize the size of what was sent, in tokens as the model counts them
 * @param replySize the size of what came back, counted the same way
 * @param costMicrodollars what it cost, in millionths of a US dollar, which is how suppliers price it
 */
public record AiAnswer(
        AiReply reply,
        String model,
        String instructionsVersion,
        int requestSize,
        int replySize,
        long costMicrodollars) {}
