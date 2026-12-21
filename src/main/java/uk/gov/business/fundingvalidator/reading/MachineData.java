package uk.gov.business.fundingvalidator.reading;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * Reads what a page says about funding in the data it marks up for machines, in the standard form that search engines
 * read (JSON-LD, with the names from schema.org).
 */
final class MachineData {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private static final Set<String> FUNDING = Set.of(
            "Grant",
            "MonetaryGrant",
            "LoanOrCredit",
            "FinancialProduct",
            "InvestmentOrDeposit",
            "InvestmentFund",
            "GovernmentService");

    private static final int MOST_DIGITS = 15;

    private final List<Candidate> found = new ArrayList<>();

    private MachineData() {}

    static List<Candidate> read(Document page) {
        var data = new MachineData();
        for (Element script : page.select("script")) {
            if (!script.attr("type").strip().toLowerCase(Locale.ROOT).startsWith("application/ld+json")) {
                continue;
            }
            try {
                data.look(JSON.readTree(script.data()));
            } catch (JacksonException | ArithmeticException | IllegalArgumentException e) {
                // It is not written as it should be. The words of the page can still be read.
            }
        }
        return data.found;
    }

    private void look(JsonNode node) {
        if (node.isObject() && isFunding(node.path("@type"))) {
            readFunding(node);
        }
        node.values().forEach(this::look);
    }

    private static boolean isFunding(JsonNode type) {
        if (type.isArray()) {
            return type.valueStream().anyMatch(MachineData::isFunding);
        }
        String name = type.asString("");
        return FUNDING.contains(name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf(':')) + 1));
    }

    private void readFunding(JsonNode funding) {
        addText(DataItem.NAME, true, funding.path("name"));
        addText(DataItem.SUMMARY, true, funding.path("description"));
        for (String key : List.of("provider", "serviceOperator")) {
            addNames(true, funding.path(key));
        }
        for (String key : List.of("funder", "sponsor")) {
            addNames(false, funding.path(key));
        }
        JsonNode amount = funding.path("amount");
        if (!amount.isMissingNode() && !amount.isNull()) {
            found.add(new Candidate(DataItem.AMOUNT, true, amount(amount), words(amount)));
        }
    }

    private void addNames(boolean sure, JsonNode organisation) {
        if (organisation.isArray()) {
            organisation.values().forEach(one -> addNames(sure, one));
        } else {
            addText(DataItem.PROVIDER, sure, organisation.isObject() ? organisation.path("name") : organisation);
        }
    }

    private void addText(DataItem item, boolean sure, JsonNode text) {
        if (text.isString()) {
            // Some sites put the tags of the page in it.
            String words =
                    PageLine.tidy(Jsoup.parseBodyFragment(text.asString()).text());
            if (!words.isEmpty()) {
                found.add(new Candidate(item, sure, SchemeReader.text(item, words), words));
            }
        }
    }

    // Only the values that are looked for, as an amount could have a great deal more inside it.
    private static String words(JsonNode amount) {
        var words = new StringBuilder("amount:");
        if (amount.isValueNode()) {
            words.append(' ').append(amount.asString(""));
        }
        for (String key : List.of("currency", "minValue", "maxValue", "value")) {
            if (amount.path(key).isValueNode()) {
                words.append(' ')
                        .append(key)
                        .append(' ')
                        .append(amount.path(key).asString(""));
            }
        }
        return words.toString();
    }

    /** The data, or null if it is not written as it should be. */
    static @Nullable JsonNode parse(String data) {
        try {
            return JSON.readTree(data);
        } catch (JacksonException | ArithmeticException | IllegalArgumentException e) {
            return null;
        }
    }

    private static Value.@Nullable Amount amount(JsonNode amount) {
        if (!amount.path("currency").asString("").equals("GBP")) {
            return null;
        }
        Long min = pounds(amount.path("minValue"));
        Long max = pounds(amount.path("maxValue"));
        // Some sites always give nought where nothing has been filled in.
        if (max != null && max == 0) {
            return null;
        }
        boolean unread =
                (min == null && amount.hasNonNull("minValue")) || (max == null && amount.hasNonNull("maxValue"));
        // A value by itself could be the most, the least or the only amount.
        return unread || (min == null && max == null) || (min != null && max != null && min > max)
                ? null
                : new Value.Amount(min, max);
    }

    static @Nullable Long pounds(JsonNode number) {
        try {
            String digits = number.isString() ? number.asString() : "";
            if (digits.length() > MOST_DIGITS || !(number.isString() || number.isNumber())) {
                return null;
            }
            BigDecimal pounds = number.isNumber() ? number.decimalValue() : new BigDecimal(digits);
            // A number such as 1e999999999 is short to write, and would take a very long time to work out.
            if ((long) pounds.precision() - pounds.scale() > MOST_DIGITS || pounds.signum() < 0) {
                return null;
            }
            return pounds.longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return null;
        }
    }
}
