package uk.gov.business.fundingvalidator.draft;

import java.text.Normalizer;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.draft.DraftContent.Evidence;
import uk.gov.business.fundingvalidator.draft.DraftContent.FoundValue;
import uk.gov.business.fundingvalidator.draft.DraftContent.Item;
import uk.gov.business.fundingvalidator.draft.DraftContent.Part;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat.Property;
import uk.gov.business.fundingvalidator.reading.ItemReading;
import uk.gov.business.fundingvalidator.reading.PagePart;
import uk.gov.business.fundingvalidator.reading.SchemeReading;
import uk.gov.business.fundingvalidator.reading.Value;

/**
 * Builds a draft from what was read on each of its pages. It is built again from the start whenever a page is added or
 * the pages are read again, and keeps only what a person has answered.
 */
public final class DraftBuilder {

    /** What was read from one page of the draft. */
    public record Page(String address, SchemeReading reading) {}

    // Long enough for a provider and a name, and well within what the API takes.
    private static final int LONGEST_SUGGESTED_ID = 60;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK);
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private DraftBuilder() {}

    /**
     * @param pages in the order they were added to the draft
     * @param answers what a person has answered, under each data item's name in the API. A node that holds null leaves
     *     it blank on purpose
     */
    public static DraftContent build(FundingData data, List<Page> pages, Map<String, JsonNode> answers) {
        var items = new LinkedHashMap<String, Item>();
        for (Property property : data.format().properties().values()) {
            Optional<DataItem> item = DataItem.named(property.name());
            Item built;
            if (item.isEmpty()) {
                // No reading rule deals with it yet.
                built = new Item(Mark.FOR_PERSON_TO_DECIDE, List.of(), List.of());
            } else if (item.get().needsJudgement()) {
                built = new Item(Mark.FOR_PERSON_TO_DECIDE, siteWords(item.get(), pages), List.of());
            } else {
                built = weighUp(item.get(), property, data, pages);
            }
            JsonNode answer = answers.get(property.name());
            items.put(property.name(), answer == null ? built : built.answeredWith(answer));
        }
        checkDetailsAreForType(data, items);
        return new DraftContent(items, parts(data, pages), suggestedId(data, items), missing(data, items));
    }

    // Where the pages say the same, it is one value with all of its evidence. Where they differ, every value is kept.
    private static Item weighUp(DataItem item, Property property, FundingData data, List<Page> pages) {
        var groups = new LinkedHashMap<String, Matched>();
        boolean allClear = true;
        boolean forPerson = false;
        for (Page page : pages) {
            ItemReading reading = page.reading().item(item);
            forPerson |= reading.mark() == Mark.FOR_PERSON_TO_DECIDE;
            if (reading.found().isEmpty()) {
                continue;
            }
            allClear &= reading.mark() == Mark.CLEAR;
            for (ItemReading.Found found : reading.found()) {
                Matched matched = match(property, data, found.value());
                String key = matched.value() != null
                        ? "value:" + matched.value()
                        : "words:" + matched.asRead() + "|"
                                + evidence(found).getFirst().text();
                groups.merge(key, matched.with(evidence(found)), Matched::and);
            }
        }
        if (groups.isEmpty()) {
            return new Item(forPerson ? Mark.FOR_PERSON_TO_DECIDE : Mark.PAGE_DOES_NOT_SAY, List.of(), List.of());
        }
        var values = new ArrayList<FoundValue>();
        var problems = new ArrayList<String>();
        for (Matched matched : groups.values()) {
            values.add(new FoundValue(matched.value(), matched.asRead(), List.copyOf(matched.evidence())));
            matched.problems().stream()
                    .filter(problem -> !problems.contains(problem))
                    .forEach(problems::add);
        }
        // A page with a part about it for a person to read may say more than a short value on another.
        boolean clear = !forPerson
                && allClear
                && values.size() == 1
                && values.getFirst().value() != null
                && problems.isEmpty();
        return new Item(clear ? Mark.CLEAR : Mark.UNCLEAR, List.copyOf(values), List.copyOf(problems));
    }

    private record Matched(
            @Nullable JsonNode value, @Nullable String asRead, List<String> problems, List<Evidence> evidence) {

        Matched with(List<Evidence> more) {
            return new Matched(value, asRead, problems, more);
        }

        Matched and(Matched other) {
            var all = new ArrayList<>(evidence);
            other.evidence().stream().filter(one -> !all.contains(one)).forEach(all::add);
            return new Matched(value, asRead, problems, all);
        }
    }

    // The value in the API's format, if it is one the API allows.
    private static Matched match(Property property, FundingData data, @Nullable Value read) {
        if (read == null) {
            return new Matched(null, null, List.of(), List.of());
        }
        String asRead = words(read);
        if (!property.allowed().isEmpty()) {
            return read instanceof Value.Text text
                    ? property.allowed().stream()
                            .filter(code -> code.equalsIgnoreCase(text.text().strip()))
                            .findFirst()
                            .map(code -> new Matched(JSON.stringNode(code), asRead, List.of(), List.of()))
                            .orElseGet(() -> problem(
                                    asRead,
                                    "It is not one of the values the funding data API allows: "
                                            + String.join(", ", property.allowed())))
                    : problem(asRead, "It is not one of the values the funding data API allows");
        }
        return switch (property.kind()) {
            case TEXT ->
                read instanceof Value.Text text
                        ? new Matched(JSON.stringNode(text.text()), asRead, List.of(), List.of())
                        : problem(asRead, "It is not text");
            case ADDRESS ->
                read instanceof Value.Text text && text.text().startsWith("https://")
                        ? new Matched(JSON.stringNode(text.text()), asRead, List.of(), List.of())
                        : problem(asRead, "It must be a secure web address, which starts with https://");
            case DATE ->
                read instanceof Value.Day day
                        ? new Matched(JSON.stringNode(day.date().toString()), asRead, List.of(), List.of())
                        : problem(asRead, "It is not a date");
            case AMOUNT -> amount(read, asRead);
            case AREAS ->
                read instanceof Value.Text text
                        ? data.areas()
                                .match(text.text())
                                .map(areas -> new Matched(areas, asRead, List.<String>of(), List.<Evidence>of()))
                                .orElseGet(() -> problem(
                                        asRead, "Not every area here is on the funding data API's list of areas"))
                        : problem(asRead, "It is not a list of areas");
            case WHOLE_NUMBER, YES_OR_NO, LIST, OTHER -> problem(asRead, "Code cannot give a value of this kind");
        };
    }

    private static Matched amount(Value read, String asRead) {
        if (!(read instanceof Value.Amount amount)) {
            return problem(asRead, "It is not an amount");
        }
        if (amount.min() != null && amount.max() != null && amount.min() > amount.max()) {
            return problem(asRead, "The lowest amount is more than the highest");
        }
        ObjectNode value = JSON.objectNode();
        if (amount.min() != null) {
            value.put("min", amount.min());
        }
        if (amount.max() != null) {
            value.put("max", amount.max());
        }
        return new Matched(value, asRead, List.of(), List.of());
    }

    private static Matched problem(String asRead, String problem) {
        return new Matched(null, asRead, List.of(problem), List.of());
    }

    // A detail such as an interest rate cannot be published for a type of funding it is not for.
    private static void checkDetailsAreForType(FundingData data, Map<String, Item> items) {
        Item type = items.get("type");
        if (type == null || (!type.answered() && type.mark() != Mark.CLEAR)) {
            return;
        }
        // What a person says the type is comes before what was read.
        JsonNode value =
                type.answered() ? type.correction() : type.values().getFirst().value();
        String code = value == null ? "" : value.asString("");
        if (code.isEmpty()) {
            return;
        }
        for (Property property : data.format().properties().values()) {
            Item item = items.get(property.name());
            if (property.forType() != null
                    && !property.forType().equals(code)
                    && item != null
                    && !item.values().isEmpty()) {
                var problems = new ArrayList<>(item.problems());
                problems.add(
                        "It is only for a scheme of type %s, and this one is %s".formatted(property.forType(), code));
                Mark mark = item.mark() == Mark.CLEAR ? Mark.UNCLEAR : item.mark();
                items.put(
                        property.name(),
                        new Item(mark, item.values(), List.copyOf(problems), item.correction(), item.answered()));
            }
        }
    }

    // What a site says in its own words about a data item that needs judgement, from every page.
    private static List<FoundValue> siteWords(DataItem item, List<Page> pages) {
        var values = new ArrayList<FoundValue>();
        for (Page page : pages) {
            for (ItemReading.Found found : page.reading().item(item).found()) {
                values.add(new FoundValue(null, found.value() == null ? null : words(found.value()), evidence(found)));
            }
        }
        return List.copyOf(values);
    }

    private static List<Part> parts(FundingData data, List<Page> pages) {
        var parts = new ArrayList<Part>();
        for (Page page : pages) {
            for (PagePart part : page.reading().parts()) {
                List<String> mayAnswer = part.mayAnswer().stream()
                        .map(DataItem::apiName)
                        .filter(data.format().properties()::containsKey)
                        .sorted()
                        .toList();
                parts.add(new Part(part.heading(), mayAnswer, evidence(part.evidence())));
            }
        }
        return List.copyOf(parts);
    }

    private static List<String> missing(FundingData data, Map<String, Item> items) {
        return data.format().required().stream()
                .filter(name -> {
                    Item item = items.get(name);
                    return item == null
                            || (item.answered()
                                    ? item.correction() == null
                                    : item.values().stream().allMatch(value -> value.value() == null));
                })
                .toList();
    }

    // From the provider and the name, as the person would see them. Null if there is no name to make it from.
    private static @Nullable String suggestedId(FundingData data, Map<String, Item> items) {
        String name = text(items.get("name"));
        if (name == null) {
            return null;
        }
        String provider = text(items.get("provider"));
        String id = cut(slug(provider == null ? name : provider + " " + name));
        Property property = data.format().properties().get("id");
        if (id.isEmpty() || property == null || !fits(property.pattern(), id)) {
            return null;
        }
        return id;
    }

    private static @Nullable String text(@Nullable Item item) {
        if (item == null) {
            return null;
        }
        if (item.answered()) {
            JsonNode corrected = item.correction();
            return corrected != null && corrected.isString() ? corrected.asString() : null;
        }
        return item.values().stream()
                .map(FoundValue::value)
                .filter(value -> value != null && value.isString())
                .map(JsonNode::asString)
                .findFirst()
                .orElse(null);
    }

    private static String slug(String words) {
        String plain = Normalizer.normalize(words, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " and ");
        return plain.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    // At a hyphen, so that no word is cut in half.
    private static String cut(String id) {
        if (id.length() <= LONGEST_SUGGESTED_ID) {
            return id;
        }
        String cut = id.substring(0, LONGEST_SUGGESTED_ID + 1);
        int end = cut.lastIndexOf('-');
        return (end > 0 ? cut.substring(0, end) : id.substring(0, LONGEST_SUGGESTED_ID)).replaceAll("-+$", "");
    }

    private static boolean fits(@Nullable String pattern, String id) {
        if (pattern == null) {
            return true;
        }
        try {
            return Pattern.compile(pattern).matcher(id).matches();
        } catch (PatternSyntaxException e) {
            return false;
        }
    }

    private static List<Evidence> evidence(ItemReading.Found found) {
        return found.evidence().stream().map(DraftBuilder::evidence).toList();
    }

    private static Evidence evidence(uk.gov.business.fundingvalidator.reading.Evidence evidence) {
        return new Evidence(
                evidence.address(),
                evidence.text(),
                evidence.readBy().name().toLowerCase(Locale.ROOT),
                evidence.fetchedAt());
    }

    private static String words(Value value) {
        return switch (value) {
            case Value.Text text -> text.text();
            case Value.Day day -> day.date().format(DAY);
            case Value.Amount amount -> {
                NumberFormat pounds = NumberFormat.getIntegerInstance(Locale.UK);
                if (amount.min() != null && amount.max() != null) {
                    yield "£" + pounds.format(amount.min()) + " to £" + pounds.format(amount.max());
                }
                yield amount.min() != null
                        ? "From £" + pounds.format(amount.min())
                        : "Up to £" + pounds.format(amount.max());
            }
        };
    }
}
