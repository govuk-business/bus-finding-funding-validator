package uk.gov.business.fundingvalidator.draft;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;
import uk.gov.business.fundingvalidator.constants.AiOutcome;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.constants.Mark;

/**
 * What a draft holds, as it is kept and as it is published. A new data item in the funding data API is one more entry,
 * so it needs no change to the database.
 *
 * @param items every data item the API has for a scheme, under its name in the API. The database keeps them in an
 *     order of its own, not the API's
 * @param parts parts of the pages for a person to read, as they help to decide data items that need judgement
 * @param suggestedId an identifier made from the provider and the name, in the pattern the API needs. Null if there is
 *     no name to make one from
 * @param missing the data items a scheme must have before it can be published, and that have no value yet
 * @param aiReadings what came of the AI reader reading each page, in the order the pages were added. Only the pages it
 *     was asked to read are here, so there are none while it is switched off, and then they are left out altogether
 */
public record DraftContent(
        Map<String, Item> items,
        List<Part> parts,
        @Nullable String suggestedId,
        List<String> missing,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AiReading> aiReadings) {

    // A draft kept from before there was an AI reader has none.
    public DraftContent {
        aiReadings = aiReadings == null ? List.of() : List.copyOf(aiReadings);
    }

    /**
     * One data item.
     *
     * @param values what the pages say. One value if the mark is clear, and one or more if it is unclear. For a data
     *     item that is for a person to decide, what a site says about it in its own words, if anything. What the AI
     *     reader suggests comes after what code read, with evidence that says it was read by AI. Each place and each
     *     sector it suggests is a value of its own, and a sector is a list of one code. It is never the value of a data
     *     item that is clear
     * @param problems why a value could not be published as it is, in words to show a person
     * @param correction what a person has given in its place. It is never replaced when the draft is built again. For
     *     an amount, an end that is null was left with no limit on purpose, and one that is not there has no answer yet
     * @param answered whether a person has answered it. Answered with no correction, it was left blank on purpose, such
     *     as a scheme with no deadline
     */
    public record Item(
            Mark mark,
            List<FoundValue> values,
            List<String> problems,

            @Schema(types = {"object", "string", "number", "boolean", "array", "null"}) @Nullable JsonNode correction,

            boolean answered) {

        // Read back from the database, a null is a node that holds null. No correction is always null itself.
        public Item {
            correction = nullIfNullNode(correction);
            // A correction is an answer, including one from before answers were recorded.
            answered = answered || correction != null;
        }

        /** What was read, with no answer from a person. */
        public Item(Mark mark, List<FoundValue> values, List<String> problems) {
            this(mark, values, problems, null, false);
        }

        /** The same data item with a person's answer. A node that holds null leaves it blank on purpose. */
        Item answeredWith(JsonNode answer) {
            return new Item(mark, values, problems, answer, true);
        }
    }

    /**
     * @param value the value in the API's format. Null if it could not be read with certainty, or is not one the API
     *     allows
     * @param asRead the value as the page gives it, in words. Null if the words could not be read: the evidence has them
     * @param evidence each place on a page that gives it
     */
    public record FoundValue(
            @Schema(types = {"object", "string", "number", "boolean", "array", "null"}) @Nullable JsonNode value,

            @Nullable String asRead,
            List<Evidence> evidence) {

        public FoundValue {
            value = nullIfNullNode(value);
        }
    }

    /**
     * What a person has answered so far, under each data item's name in the API. A node that holds null is a blank left
     * on purpose.
     */
    public Map<String, JsonNode> answers() {
        var answers = new LinkedHashMap<String, JsonNode>();
        items.forEach((name, item) -> {
            if (item.answered()) {
                answers.put(name, item.correction() == null ? NullNode.getInstance() : item.correction());
            }
        });
        return answers;
    }

    private static @Nullable JsonNode nullIfNullNode(@Nullable JsonNode node) {
        return node == null || node.isNull() ? null : node;
    }

    /**
     * @param address the page
     * @param text the words on the page
     * @param readBy what read it: {@code code}, or {@code ai} for what the AI reader suggests
     * @param fetchedAt when the page was fetched
     */
    public record Evidence(String address, String text, String readBy, Instant fetchedAt) {}

    /** @param mayAnswer the data items it may help to decide, under their names in the API */
    public record Part(String heading, List<String> mayAnswer, Evidence evidence) {}

    /**
     * What came of the AI reader reading one page. What it suggests is among the values of the data items. This says
     * the rest: what kind of page it is, and what the reader says of each data item it reads, once code has checked it.
     *
     * @param address the page
     * @param fetchedAt when the page was fetched
     * @param outcome {@code read}, or {@code failed} if the AI reading did not happen
     * @param readAt when the reader was asked
     * @param model what read the page. Null if it was not read
     * @param pageKind what the page is about. Only a page about one scheme gives suggestions. Null if it was not read
     * @param pageKindWords the words of the page that show it
     * @param amount what the reader says of the amount. Null if the page was not read
     * @param areas what it says of the areas
     * @param sectors what it says of the sectors
     * @param notOnPage how many times the reader gave words that are not on the page. A value with such words is left
     *     out. So are the words for the kind of page, though the kind is kept
     * @param notOnList how many sectors were left out because they are not on the funding data API's list
     */
    public record AiReading(
            String address,
            Instant fetchedAt,
            AiOutcome outcome,
            Instant readAt,
            @Nullable String model,
            @Nullable AiPageKind pageKind,
            @Nullable String pageKindWords,
            @Nullable AiItem amount,
            @Nullable AiItem areas,
            @Nullable AiItem sectors,
            int notOnPage,
            int notOnList) {}

    /**
     * What the AI reader says of one data item on a page.
     *
     * @param said {@code given}: its suggestions are among the data item's values. {@code no-limit}: the page says
     *     there is none, such as the whole of the UK or any sector. {@code not-said}: the page does not say, or what
     *     the reader said did not pass the checks. The last two are never the same
     * @param words where there is no limit, the sentence of the page that says so
     */
    public record AiItem(AiSaid said, @Nullable String words) {}
}
