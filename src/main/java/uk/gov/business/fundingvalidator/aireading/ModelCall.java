package uk.gov.business.fundingvalidator.aireading;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiOutcome;

/** What a call to a model costs, and how its reply is read. It is the same whoever supplies the model. */
final class ModelCall {

    /**
     * Room for a page that names many places, each with its sentence, and for the model's thinking, which counts as
     * well.
     */
    static final int LONGEST_REPLY = 8000;

    // Fewer characters to a token than English has, so that a cost that has to be guessed is not guessed too low.
    private static final int CHARACTERS_IN_TOKEN = 2;

    private ModelCall() {}

    /** US dollars for a million tokens, which is the same as millionths of a dollar for one token. */
    record Price(double request, double reply) {

        /** In millionths of a dollar, rounded up. */
        long cost(long requestTokens, long replyTokens) {
            return (long) Math.ceil(requestTokens * request + replyTokens * reply);
        }
    }

    /** The most a call could cost, for one that was not answered. */
    static long mostItCouldCost(AiRequest request, String message, Price price, JsonMapper jsonMapper) {
        int format = jsonMapper
                .writeValueAsString(AiInstructions.format(request.sectors()))
                .length();
        return price.cost(
                (AiInstructions.TEXT.length() + message.length() + format) / CHARACTERS_IN_TOKEN, LONGEST_REPLY);
    }

    /**
     * @param cost what the call cost, whether or not its reply can be used
     * @throws AiNotReadException if the reply is not in the set format
     */
    static AiReply reply(String json, long cost, JsonMapper jsonMapper) {
        try {
            // The database cannot keep this character, and no page has it. See PageCopy.
            if (!json.contains("\\u0000")) {
                AiReply reply = jsonMapper.readValue(json, AiReply.class);
                if (reply != null) {
                    return reply;
                }
            }
        } catch (JacksonException e) {
            // Why is not kept, as it could repeat words of the reply.
        }
        throw new AiNotReadException(AiOutcome.FAILED, "The model's reply is not in the set format", cost);
    }
}
