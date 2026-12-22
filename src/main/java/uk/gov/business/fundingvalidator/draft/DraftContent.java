package uk.gov.business.fundingvalidator.draft;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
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
 */
public record DraftContent(
        Map<String, Item> items, List<Part> parts, @Nullable String suggestedId, List<String> missing) {

    /**
     * One data item.
     *
     * @param values what the pages say. One value if the mark is clear, and one or more if it is unclear. For a data
     *     item that is for a person to decide, what a site says about it in its own words, if anything
     * @param problems why a value could not be published as it is, in words to show a person
     * @param correction what a person has given in its place. It is never replaced when the draft is built again
     */
    public record Item(
            Mark mark,
            List<FoundValue> values,
            List<String> problems,

            @Schema(types = {"object", "string", "number", "boolean", "array", "null"}) @Nullable JsonNode correction) {

        // Read back from the database, a null is a node that holds null. No correction is always null itself.
        public Item {
            correction = nullIfNullNode(correction);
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

    private static @Nullable JsonNode nullIfNullNode(@Nullable JsonNode node) {
        return node == null || node.isNull() ? null : node;
    }

    /**
     * @param address the page
     * @param text the words on the page. Null once the text from the draft's pages has been removed
     * @param readBy what read it: {@code code} for now
     * @param fetchedAt when the page was fetched
     */
    public record Evidence(String address, @Nullable String text, String readBy, Instant fetchedAt) {

        Evidence withoutText() {
            return new Evidence(address, null, readBy, fetchedAt);
        }
    }

    /**
     * The same, without the text from the pages: the site's words for each value, and the words of each piece of
     * evidence and of each part to read. The values in the API's format, the marks and the corrections are kept.
     */
    public DraftContent withoutText() {
        var kept = new java.util.LinkedHashMap<String, Item>();
        items.forEach((name, item) -> kept.put(
                name,
                new Item(
                        item.mark(),
                        item.values().stream()
                                .map(value -> new FoundValue(
                                        value.value(),
                                        null,
                                        value.evidence().stream()
                                                .map(Evidence::withoutText)
                                                .toList()))
                                .toList(),
                        item.problems(),
                        item.correction())));
        return new DraftContent(
                kept,
                parts.stream()
                        .map(part -> new Part(
                                part.heading(),
                                part.mayAnswer(),
                                part.evidence().withoutText()))
                        .toList(),
                suggestedId,
                missing);
    }

    /** @param mayAnswer the data items it may help to decide, under their names in the API */
    public record Part(String heading, List<String> mayAnswer, Evidence evidence) {}
}
